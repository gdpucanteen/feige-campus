import Taro from '@tarojs/taro'
import { shallowRef } from 'vue'
import { t } from '../../i18n'

/**
 * 账号受限态（被禁言 / 被拉黑）客户端骨架。
 *
 * <p>2026-10-30：契约 {@code /auth/me} 已下发 {@code mutedUntil}；登录页与所有 {@code me()} 消费点
 * （profile / feed / detail / chat / publish / 切校 / 用户主页）经 {@link applyRestrictionFromProfile}
 * 统一回填。封禁账号在服务端 {@code /me} 前置即拒绝，客户端拿不到 BANNED 资料；
 * 这里的 BANNED 分支保留给服务端未来下发（不编造）。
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

/**
 * 每个拉 {@code me()} 的页面统一回填受限态（profile / feed / detail / chat / publish / 切校）。
 * 只靠登录页回填会在"带令牌直接进业务页"时漏掉——受限卡与写守卫都会停在 NONE。
 */
export function applyRestrictionFromProfile(profile: { mutedUntil?: string | null } | null | undefined): void {
  applyRestrictionFromServer(profile ? restrictionFromProfile(profile) : null)
}

/**
 * `/auth/me` → 客户端受限态：mutedUntil 在未来 = 禁言生效；缺席/已过期 = 正常。
 * 封禁账号在服务端 `/me` 前置校验就被拒绝，客户端不会拿到 BANNED 资料。
 */
export function restrictionFromProfile(profile: { mutedUntil?: string | null }): AccountRestriction {
  const raw = profile.mutedUntil
  if (!raw) return { ...NONE }
  const expires = Date.parse(raw)
  if (!Number.isFinite(expires) || expires <= Date.now()) return { ...NONE }
  return { kind: 'MUTED', muteExpiresAt: raw }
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
  if (days > 0) return t('mini.enums.duration.daysHours', { days, hours })
  if (hours > 0) return t('mini.enums.duration.hoursMinutes', { hours, minutes })
  return t('mini.enums.duration.minutes', { minutes: Math.max(minutes, 1) })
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
    await Taro.showModal({ title: t('mini.misc.notice'), content: t('mini.misc.accountRestricted'), showCancel: false })
    return false
  }
  if (state.kind === 'MUTED') {
    const remaining = formatMuteRemaining(state.muteExpiresAt) ?? t('mini.enums.duration.permanent')
    await Taro.showModal({
      title: t('mini.misc.notice'),
      content: t('mini.misc.mutedRemaining', { time: remaining }),
      showCancel: false,
    })
    return false
  }
  return true
}

/** 页面进入守卫：被拉黑用户进任意页面都弹窗（每会话一次，不叠窗）。 */
export function alertAccountRestrictionOnEnter(): void {
  if (accountRestriction.value.kind !== 'BANNED' || bannedAlertShownThisSession) return
  bannedAlertShownThisSession = true
  void Taro.showModal({ title: t('mini.misc.notice'), content: t('mini.misc.accountRestricted'), showCancel: false })
}
