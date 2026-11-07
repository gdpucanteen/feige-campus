/**
 * 跨标签页刷新单飞协调（仅 H5 生效，weapp 单实例不引用）。
 *
 * 背景：双标签同时 401 时各自打 /auth/refresh，服务端刷新令牌轮换 + 盗用检测会让
 * 后到者作废并吊销整条会话族——表现为多标签一起被登出。这里用 localStorage 租约
 * 让同一时刻只有一个标签真正刷新，其余标签等新令牌写进存储后直接复用。
 *
 * 2026-10-13（P2-2）修正等待语义：原实现固定等 5 秒就返回 null（"放弃"），而租约 TTL
 * 是 10 秒——持租约的标签如果被杀/弱网挂住，等待方会在租约**还没过期**时就放弃，
 * 客户端把 null 当"刷新失败"→ 直接 reLaunch 登录页。结果是"另一个标签卡了一下，
 * 这个标签被登出"。现在改为三类明确结局，并只把"服务端/存储明确判定会话已死"当登出：
 *
 *   rotated    → 持有者写入了新令牌，直接复用；
 *   cleared    → 存储里的令牌被清空（会话真的没了）；
 *   lease-freed→ 租约空出（持有者释放或已过期）→ 调用方重新抢租约自己刷。
 *
 * 另外补了**心跳续期**：持有者真正刷新期间每 3 秒续一次 startedAt，避免一次慢请求
 * 被等待方误判成"持有者已死"从而引发并发刷新（正是本机制要防的事）。
 */

const REFRESH_LEASE_KEY = 'feige_refresh_lease'
const REFRESH_LEASE_TTL_MS = 10000
/** 心跳周期 = TTL/3：留两次容错，弱网下单次延迟不至于让心跳断掉。 */
const REFRESH_LEASE_HEARTBEAT_MS = 3000
/** 等待硬上限：持有者即使一直心跳也不能让请求无限期挂着。 */
const CROSS_TAB_WAIT_MAX_MS = 15000

export interface RefreshLeaseHooks {
  /** 当前 access 令牌（实时读存储）。 */
  getAccessToken: () => string | null
}

/** 等待跨标签刷新的结局。 */
export type CrossTabWaitOutcome =
  | { kind: 'rotated'; accessToken: string }
  | { kind: 'cleared' }
  | { kind: 'lease-freed' }
  | { kind: 'unavailable' }

export function isWebRuntime(): boolean {
  return typeof window !== 'undefined' && typeof localStorage !== 'undefined'
}

// 标签标识：非密钥用途（仅用于刷新租约的持有者标注），用高精度时间戳组合避免弱随机数告警
export function tabId(): string {
  if (!isWebRuntime()) return ''
  let id = sessionStorage.getItem('feige_tab_id')
  if (!id) {
    id = 'tab-' + Date.now().toString(36) + '-' + (typeof performance !== 'undefined' ? performance.now().toString(36) : '0')
    sessionStorage.setItem('feige_tab_id', id)
  }
  return id
}

interface RefreshLease {
  tab: string
  startedAt: number
}

function readRefreshLease(): RefreshLease | null {
  if (!isWebRuntime()) return null
  try {
    const raw = localStorage.getItem(REFRESH_LEASE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw)
    if (!parsed || typeof parsed.tab !== 'string' || typeof parsed.startedAt !== 'number') return null
    return parsed
  } catch {
    return null
  }
}

/** 诊断用（测试断言内部状态）：当前租约原文读取。 */
export function debugReadRefreshLease(): RefreshLease | null {
  return readRefreshLease()
}

function leaseIsFresh(lease: RefreshLease, now: number): boolean {
  return now - lease.startedAt < REFRESH_LEASE_TTL_MS
}

/** 读-判-写一步的 localStorage 租约逻辑（供原子封装调用）。 */
function tryAcquireLease(): boolean {
  const lease = readRefreshLease()
  const now = Date.now()
  const myTab = tabId()
  // 持有者是自己（同标签串行刷新）视为可复用；他人新租约则等待
  if (lease && leaseIsFresh(lease, now) && lease.tab !== myTab) return false
  localStorage.setItem(REFRESH_LEASE_KEY, JSON.stringify({ tab: myTab, startedAt: now }))
  return true
}

/** Web Locks 管理器探测（H5 现代浏览器可用；weapp/老浏览器为 null）。 */
function webLocks(): { request: (name: string, cb: () => Promise<boolean>) => Promise<boolean> } | null {
  const nav = (globalThis as { navigator?: { locks?: { request?: (name: string, cb: () => Promise<boolean>) => Promise<boolean> } } }).navigator
  return nav?.locks?.request ? { request: nav.locks.request.bind(nav.locks) } : null
}

/**
 * 抢刷新租约：返回 true=抢到（调用方负责刷新并在结束后 release）；false=他人持有，应等待复用。
 *
 * <p>P2-15 原子化：Web Locks 可用时"读-判-写"在锁内原子执行——双标签同瞬 401 的
 * check-then-act 竞态收口（旧行为两标签可以双双自认为持有者，各自拿同一旧 refresh token
 * 打 /auth/refresh，后到者触发 AUTH_REFRESH_REPLAY 吊销整条会话族）。不支持 Web Locks
 * 的环境退回 localStorage 两步（与旧行为一致，弱化为已知残余）。
 */
export function acquireRefreshLease(): Promise<boolean> {
  const locks = webLocks()
  if (locks) {
    return locks.request('feige-refresh-lease', async () => tryAcquireLease())
  }
  return Promise.resolve(tryAcquireLease())
}

/** 释放租约（仅持有者本人可释放，避免误删他人新租约）。 */
export function releaseRefreshLease(): void {
  const lease = readRefreshLease()
  if (lease && lease.tab === tabId()) localStorage.removeItem(REFRESH_LEASE_KEY)
}

/**
 * 持有者心跳：真正刷新期间周期性续 startedAt。返回停止函数（必须在 finally 里调用）。
 * 不续期的后果是——一次超过 TTL 的慢刷新会被等待方当成死租约抢走，两边同时刷新，
 * 恰好触发本机制要避免的会话族吊销。
 */
export function startRefreshLeaseHeartbeat(): () => void {
  if (!isWebRuntime()) return () => undefined
  const myTab = tabId()
  const timer = setInterval(() => {
    const lease = readRefreshLease()
    if (lease && lease.tab === myTab) {
      localStorage.setItem(REFRESH_LEASE_KEY, JSON.stringify({ tab: myTab, startedAt: Date.now() }))
    }
  }, REFRESH_LEASE_HEARTBEAT_MS)
  return () => clearInterval(timer)
}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

/**
 * 等持租约的标签把轮换结果写进存储。**不会**把"等不到"当成"会话已死"：
 * 只有令牌被清空才算 cleared；租约过期/释放算 lease-freed（调用方应接手自己刷）；
 * 超过硬上限而持有者仍在心跳算 unavailable（本轮刷不成，但会话未死，不该登出）。
 */
export async function waitForCrossTabRefresh(
  hooks: RefreshLeaseHooks,
  prevAccess: string | null,
): Promise<CrossTabWaitOutcome> {
  const myTab = tabId()
  const hardDeadline = Date.now() + CROSS_TAB_WAIT_MAX_MS
  while (Date.now() < hardDeadline) {
    await sleep(100)
    const next = hooks.getAccessToken()
    if (!next) return { kind: 'cleared' }
    if (next !== prevAccess) return { kind: 'rotated', accessToken: next }
    const lease = readRefreshLease()
    const now = Date.now()
    // 租约没了 / 归自己了 / 已过期 → 交给调用方接手。
    // 这里必须用与 acquireRefreshLease 完全一致的"过期"判据（严格 TTL，不留余量），
    // 否则会出现"等待方判空出、acquire 判仍被占"的互相踢皮球，最终一路超时成 unavailable。
    if (!lease || lease.tab === myTab || !leaseIsFresh(lease, now)) {
      return { kind: 'lease-freed' }
    }
  }
  return { kind: 'unavailable' }
}
