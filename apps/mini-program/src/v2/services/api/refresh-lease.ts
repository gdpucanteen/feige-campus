/**
 * 跨标签页刷新单飞协调（仅 H5 生效，weapp 单实例不引用）。
 *
 * 背景：双标签同时 401 时各自打 /auth/refresh，服务端刷新令牌轮换 + 盗用检测会让
 * 后到者作废并吊销整条会话族——表现为多标签一起被登出。这里用 localStorage 租约
 * 让同一时刻只有一个标签真正刷新，其余标签等新令牌写进存储后直接复用。
 */

const REFRESH_LEASE_KEY = 'feige_refresh_lease'
const REFRESH_LEASE_TTL_MS = 10000
const CROSS_TAB_WAIT_MS = 5000

export interface RefreshLeaseHooks {
  /** 当前 access 令牌（实时读存储）。 */
  getAccessToken: () => string | null
}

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

/** 抢刷新租约：返回 true=抢到（调用方负责刷新并在结束后 release）；false=他人持有，应等待复用。 */
export function acquireRefreshLease(): Promise<boolean> {
  const lease = readRefreshLease()
  const now = Date.now()
  const myTab = tabId()
  // 持有者是自己（同标签串行刷新）视为可复用；他人新租约则等待
  if (lease && now - lease.startedAt < REFRESH_LEASE_TTL_MS && lease.tab !== myTab) return Promise.resolve(false)
  localStorage.setItem(REFRESH_LEASE_KEY, JSON.stringify({ tab: myTab, startedAt: now }))
  return Promise.resolve(true)
}

/** 释放租约（仅持有者本人可释放，避免误删他人新租约）。 */
export function releaseRefreshLease(): void {
  const lease = readRefreshLease()
  if (lease && lease.tab === tabId()) localStorage.removeItem(REFRESH_LEASE_KEY)
}

/**
 * 等待跨标签刷新的结果。
 *
 * <p>{@code token}：持租约的标签写出了新令牌，直接复用；{@code takeover}：持有者的租约**已过期**
 * （标签很可能已死），等待方接管自己刷；{@code unavailable}：租约仍被别人有效持有、对方这一轮
 * 又没写新令牌——只说明"这一轮刷不成"，**不代表会话已死**，上层必须抛原始 401 而不是登出。
 */
export type CrossTabWaitOutcome =
  | { kind: 'token'; token: string }
  | { kind: 'takeover' }
  | { kind: 'unavailable' }

/**
 * 等持租约的标签把轮换结果写进存储。
 *
 * <p>三态：拿到新令牌 → {@code token} 复用；令牌被清 → {@code unavailable}（冻结态，上层抛原 401）；
 * 租约**过期**（持有标签已死，不再心跳）→ {@code takeover}，由等待方补位自己刷——否则一个崩溃的
 * 标签会让其余所有标签等到超时被判"刷不成"，把可恢复的会话误升级成登出。
 * 只有"租约被别人持续续期、且始终不写令牌"这一种才退化成 {@code unavailable}。
 */
export async function waitForCrossTabRefresh(hooks: RefreshLeaseHooks, prevAccess: string | null): Promise<CrossTabWaitOutcome> {
  const deadline = Date.now() + CROSS_TAB_WAIT_MS
  while (Date.now() < deadline) {
    await new Promise((resolve) => setTimeout(resolve, 100))
    const next = hooks.getAccessToken()
    if (!next) return { kind: 'unavailable' }
    if (next !== prevAccess) return { kind: 'token', token: next }
    // 没有新令牌时看租约：**存在且已过期**说明持有者已死（不再心跳），等待方补位接管；
    // 无租约说明持有者已释放（通常伴随刚写入的令牌，下一轮即可读到），继续等，
    // 不能拿"此刻没有租约"当"可以接管"——那会和刚写完令牌正要释放的持有者抢。
    const lease = readRefreshLease()
    if (lease && Date.now() - lease.startedAt >= REFRESH_LEASE_TTL_MS) return { kind: 'takeover' }
  }
  return { kind: 'unavailable' }
}
