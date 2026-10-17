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
const CROSS_TAB_POLL_MS = 100

export interface RefreshLeaseHooks {
  /** 当前 access 令牌（实时读存储）。 */
  getAccessToken: () => string | null
  /** 尝试抢租约（供等待方在持有者失效后接手）。缺省表示不接手，等满即判 unavailable。 */
  tryAcquireLease?: () => Promise<boolean>
}

/**
 * 等待结果四态——关键是把「这一轮刷不成」与「会话已死」分开：
 * - reused：持租约标签产出了新令牌 → 复用；
 * - dead：持租约标签清掉了令牌 → 会话确实已死，同步登出；
 * - takeover：租约过期/被释放（持有者已死）→ 由本标签接手刷新；
 * - unavailable：租约仍被别人占着且迟迟不产出令牌 → **不是登出**，浮出原 401 让用户重试。
 */
export type CrossTabOutcome =
  | { status: 'reused'; token: string }
  | { status: 'dead' }
  | { status: 'takeover' }
  | { status: 'unavailable' }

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

/** 等持租约的标签把轮换结果写进存储；等不到时若租约已失效则由本标签接手。
 *  返回四态见 CrossTabOutcome——调用方必须把 unavailable 与 dead 区别对待（前者不登出）。 */
export async function waitForCrossTabRefresh(
  hooks: RefreshLeaseHooks,
  prevAccess: string | null,
): Promise<CrossTabOutcome> {
  const deadline = Date.now() + CROSS_TAB_WAIT_MS
  while (Date.now() < deadline) {
    await new Promise((resolve) => setTimeout(resolve, CROSS_TAB_POLL_MS))
    const next = hooks.getAccessToken()
    if (!next) return { status: 'dead' }
    if (next !== prevAccess) return { status: 'reused', token: next }
    // 令牌没动：若租约已过期/被释放（持有者已死），本标签接手自己刷
    if (hooks.tryAcquireLease && (await hooks.tryAcquireLease())) return { status: 'takeover' }
  }
  // 租约仍被占着且一直没产出令牌：判 unavailable（保留令牌、不登出）
  return { status: 'unavailable' }
}
