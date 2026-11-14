import Taro from '@tarojs/taro'
import { ref, computed } from 'vue'
import { myPermissions } from '../../services/api/identity'

/**
 * 管理能力（能力驱动，不认角色）。
 *
 * <p>模型（2026-11-07 审查改造）：此前小程序用 `ActorRole` 白名单判断"是不是管理员"，
 * 与服务端细粒度 RBAC 完全错位——内容版主能看到订单入口却必 403、财务运营有 `trade.orders`
 * 却一个入口都没有、后台新建的自定义角色在小程序里 0 功能。现在统一改为读
 * `GET /api/v2/auth/permissions` 的有效权限键：
 *
 * <ul>
 *   <li>页面只问 {@link can}，不再问角色；{@link adminModeEnabled} 退化为"是否有任一管理能力"；</li>
 *   <li>**这只是展示层过滤**。真正的强制在服务端 `AdminPermissionInterceptor`，客户端放出来
 *       不等于服务端会放行；被拒时调用 {@link refreshAbilities} 拉一次最新权限并收 UI；</li>
 *   <li>缓存 60s（内存 + 本地存储）：冷启动先用缓存渲染，避免管理按钮晚一拍出现；
 *       登录/切校/角色变更/收到 403 时主动刷新。</li>
 * </ul>
 *
 * <p>权限键与服务端注册表逐条对齐（`AdminPermissionInterceptor` 的 Rule 表）：
 * `forum.contents` 内容处置、`forum.reports` 举报、`users.read` 用户档案、
 * `users.act` 用户处置、`trade.orders` 订单与审批、`secondhand.review` 二手商品审核、
 * `errand.orders` 跑腿订单、`errand.riders` 骑手档案。
 */

/** 管理能力键（只列小程序会消费的子集；服务端可能下发更多，未知键一律忽略但保留在集合里）。 */
export type Ability =
  | 'forum.contents'
  | 'forum.reports'
  | 'users.read'
  | 'users.act'
  | 'trade.orders'
  | 'secondhand.review'
  | 'errand.orders'
  | 'errand.riders'

/** 本地缓存键：带 v2 前缀，与其它页面存储隔离。 */
export const ABILITIES_STORAGE_KEY = 'feige.v2.admin.abilities'

/** 缓存有效期：60s。角色变更由后台操作，一分钟内的偏差可接受；403 会触发强制刷新。 */
export const ABILITIES_TTL_MS = 60_000

type StoredAbilities = { keys: string[]; at: number }

function readStored(): StoredAbilities | null {
  try {
    const raw = Taro.getStorageSync(ABILITIES_STORAGE_KEY)
    if (!raw || typeof raw !== 'object') return null
    const candidate = raw as Partial<StoredAbilities>
    if (!Array.isArray(candidate.keys) || typeof candidate.at !== 'number') return null
    return {
      keys: candidate.keys.filter((key): key is string => typeof key === 'string' && key.length > 0),
      at: candidate.at,
    }
  } catch {
    return null
  }
}

function writeStored(keys: string[]): void {
  try {
    Taro.setStorageSync(ABILITIES_STORAGE_KEY, { keys, at: Date.now() } satisfies StoredAbilities)
  } catch {
    // 存储不可用：本次会话仍生效，只是不跨刷新持久化（与 hidden-contents 同降级口径）。
  }
}

function freshStored(): StoredAbilities | null {
  const stored = readStored()
  if (!stored) return null
  return Date.now() - stored.at <= ABILITIES_TTL_MS ? stored : null
}

/** 当前有效权限键集合（响应式，整体替换而非原地增删，保证 Vue 能追踪）。 */
export const abilityKeys = ref<Set<string>>(new Set(freshStored()?.keys ?? []))

/** 是否有任一管理能力：模板里等价于"这个人是不是管理人员"。 */
export const adminModeEnabled = computed(() => abilityKeys.value.size > 0)

/** 是否持有某个能力。未知键也允许查询（服务端目录扩展时无需改客户端）。 */
export function can(key: Ability | string): boolean {
  return abilityKeys.value.has(key)
}

/** 内容处置（折叠/删除/置顶/精选/恢复、评论删除、批量）。 */
export function canModerateContent(): boolean {
  return can('forum.contents')
}

/** 用户处置（禁言/封禁/解禁/揭示匿名作者）。只读档案不算。 */
export function canActOnUsers(): boolean {
  return can('users.act')
}

/** 订单与审批（二手订单动作、跑腿订单动作、审批单）。 */
export function canOperateOrders(): boolean {
  return can('trade.orders')
}

/** 二手商品审核/下架。 */
export function canReviewListings(): boolean {
  return can('secondhand.review')
}

let inFlight: Promise<void> | null = null
let loadedAt = 0

function apply(keys: string[]): void {
  abilityKeys.value = new Set(keys)
  loadedAt = Date.now()
  writeStored(keys)
}

/**
 * 拉取并落地当前权限。
 *
 * @param force true 时忽略 TTL 与在途请求，强制重拉（403 降级、角色变更后使用）
 *
 * <p>失败一律静默退化为"无管理能力"而不是保留旧权限：宁可少显示管理按钮，
 * 也不能让被撤权的账号继续看见管理入口（点了必失败，体验更差）。
 */
export async function refreshAbilities(force = false): Promise<void> {
  if (!force) {
    if (inFlight) return inFlight
    if (loadedAt > 0 && Date.now() - loadedAt <= ABILITIES_TTL_MS) return
    const stored = freshStored()
    if (stored) {
      apply(stored.keys)
      return
    }
  }
  const task = (async () => {
    try {
      const view = await myPermissions({ skipCache: true })
      apply(Array.isArray(view.keys) ? view.keys : [])
    } catch {
      // 未登录/网络失败：按"无管理能力"处理，避免残留旧权限。
      apply([])
    } finally {
      inFlight = null
    }
  })()
  inFlight = task
  return task
}

/** 退出登录 / 换号：立即清空，避免下一个账号继承上一个账号的管理 UI。 */
export function resetAbilities(): void {
  inFlight = null
  loadedAt = 0
  abilityKeys.value = new Set()
  try {
    Taro.removeStorageSync(ABILITIES_STORAGE_KEY)
  } catch {
    // 存储不可用：内存已清空即可，最坏情况是下次冷启动读不到缓存。
  }
}

/** 仅给测试用：重置内部计时器（生产代码不应调用）。 */
export function __resetAbilitiesCacheForTest(): void {
  inFlight = null
  loadedAt = 0
}

/** 仅给测试用：直接注入能力集合（绕过网络）。生产代码不得调用。 */
export function __setAbilitiesForTest(keys: string[]): void {
  apply(keys)
}
