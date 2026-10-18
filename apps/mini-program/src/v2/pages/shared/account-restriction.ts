import Taro from '@tarojs/taro'
import { shallowRef } from 'vue'

/**
 * 账号受限态（被禁言 / 被拉黑）客户端骨架。
 *
 * <p>TODO(backend)：契约 /auth/me 尚未下发 muteUntil / banned 字段；后端上线后由
 * {@link applyRestrictionFromServer} 统一注入（profile / feed / detail 拉 me() 的调用点）。
 * 当前默认 NONE：所有 guard 调用直接放行、不弹任何窗——UI 骨架先行，不编造受限事实。
 *
 * <p>边界：
 * <ul>
 *   <li>禁言 = 不能发帖/评论，其余浏览正常；弹窗文案带剩余时间；</li>
 *   <li>拉黑（封号）= 账号整体受限，进任意页面弹窗"账号已被限制使用"，每会话只弹一次；</li>
 *   <li>真正的写拦截以服务端 403 为准，这里只是前端提前给出可读提示，不替代服务端裁决。</li>
 * </ul>
 */

export type AccountRestrictionKind = 'NONE' | 'MUTED' | 'BANNED'

export interface AccountRestriction {
  kind: AccountRestrictionKind
  /** 禁言到期时间（RFC3339）；MUTED 时出现；永久禁言为 null。 */
  muteExpiresAt: string | null
}

const NONE: AccountRestriction = { kind: 'NONE', muteExpiresAt: null }

/** 全局受限态（响应式）：profile 状态卡 / 各 guard 共用同一份事实。 */
export const accountRestriction = shallowRef<AccountRestriction>({ ...NONE })

/** 每会话只弹一次"账号已被限制使用"，避免每进一页叠一个弹窗。 */
let bannedAlertShownThisSession = false

/** 后端受限字段上线后注入；传入 null/undefined 即恢复正常态。 */
export function applyRestrictionFromServer(next: AccountRestriction | null): void {
  accountRestriction.value = next ?? { ...NONE }
}

/** 当前受限态（只读快照）。 */
export function getAccountRestriction(): AccountRestriction {
  return accountRestriction.value
}

/**
 * "剩余时间：XX天XX小时"（任务指定口径）。
 * 永久禁言（无到期时间）或已过期返回 null——调用方据此改文案为"永久"。
 */
export function formatMuteRemaining(expiresAt: string | null | undefined): string | null {
  if (!expiresAt) return null
  const end = Date.parse(expiresAt)
  if (!Number.isFinite(end)) return null
  const ms = end - Date.now()
  if (ms <= 0) return null
  const days = Math.floor(ms / 86_400_000)
  const hours = Math.floor((ms % 86_400_000) / 3_600_000)
  const minutes = Math.floor((ms % 3_600_000) / 60_000)
  if (days > 0) return `${days}天${hours}小时`
  if (hours > 0) return `${hours}小时${minutes}分钟`
  return `${Math.max(minutes, 1)}分钟`
}

/**
 * 写操作守卫（发帖 / 评论提交前调用）：
 * 被拉黑 → 弹窗"账号已被限制使用"并拒绝；
 * 被禁言 → 弹窗"您已被禁言，剩余时间：XX天XX小时"并拒绝；
 * 正常 → 放行。返回 true 表示允许继续。
 */
export async function assertWriteAllowed(): Promise<boolean> {
  const state = accountRestriction.value
  if (state.kind === 'BANNED') {
    await Taro.showModal({ title: '提示', content: '账号已被限制使用', showCancel: false })
    return false
  }
  if (state.kind === 'MUTED') {
    const remaining = formatMuteRemaining(state.muteExpiresAt) ?? '永久'
    await Taro.showModal({ title: '提示', content: `您已被禁言，剩余时间：${remaining}`, showCancel: false })
    return false
  }
  return true
}

/** 页面进入守卫：被拉黑用户进任意页面都弹窗（每会话一次，不叠窗）。 */
export function alertAccountRestrictionOnEnter(): void {
  if (accountRestriction.value.kind !== 'BANNED' || bannedAlertShownThisSession) return
  bannedAlertShownThisSession = true
  void Taro.showModal({ title: '提示', content: '账号已被限制使用', showCancel: false })
}
