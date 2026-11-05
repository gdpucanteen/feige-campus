/**
 * 微信小程序隐私授权链（V-21，2023-09 强制版）：`onNeedPrivacyAuthorization` 的
 * 注册中心与 pending resolve 的持有者。
 *
 * <p>为什么不能只用 `getPrivacySetting` + showModal（旧实现的错误，卡面判据）：
 * 普通 showModal 的"同意"不构成隐私授权 resolve——微信运行时仍会在下一次
 * getPhoneNumber/chooseMedia/getLocation 等隐私接口上拦截。正解是注册
 * `onNeedPrivacyAuthorization`：微信在隐私接口首次被触发时回调，由自有弹层
 * （含 `open-type="agreePrivacyAuthorization"` 的同意按钮）完成 resolve。
 *
 * <p>弹层用事件总线驱动（Taro.eventCenter），因为根组件必须是纯 options 对象
 * （Taro vue3 的页面渲染机制，见 app.ts 注释），无法承载全局 SFC 弹层；
 * 各页面按需挂一次 {@link ../pages/shared/PrivacyAuthorizationSheet.vue}。
 */
import Taro from '@tarojs/taro'

type PrivacyResolve = (data: { event: 'agree' | 'disagree'; buttonId?: string }) => void

export const PRIVACY_NEEDED_EVENT = 'privacy:needed'

let pendingResolve: PrivacyResolve | null = null

/** 当前是否有等待用户决定的授权回调（弹层据此决定显隐）。 */
export function isPrivacyPending(): boolean {
  return pendingResolve !== null
}

/** 仅供测试复位。 */
export function resetPrivacyState(): void {
  pendingResolve = null
}

/**
 * 注册微信隐私回调（weapp 启动期调用一次）。重复注册以最后一次为准——
 * 微信对重复 onNeedPrivacyAuthorization 的行为未承诺，显式覆盖比静默叠加可预期。
 */
export function registerPrivacyAuthorization(): void {
  const wxApi = (globalThis as {
    wx?: { onNeedPrivacyAuthorization?: (handler: (resolve: PrivacyResolve) => void) => void }
  }).wx
  if (!wxApi?.onNeedPrivacyAuthorization) {
    return
  }
  wxApi.onNeedPrivacyAuthorization((resolve) => {
    pendingResolve = resolve
    Taro.eventCenter.trigger(PRIVACY_NEEDED_EVENT, true)
  })
}

/** 用户点了 open-type="agreePrivacyAuthorization" 的同意按钮（微信已记录同意）。 */
export function agreePrivacy(buttonId?: string): void {
  const resolve = pendingResolve
  pendingResolve = null
  Taro.eventCenter.trigger(PRIVACY_NEEDED_EVENT, false)
  resolve?.({ event: 'agree', buttonId })
}

/** 用户明确拒绝：不 resolve 成授权，微信会继续拦截隐私接口（如实，不伪装同意）。 */
export function disagreePrivacy(): void {
  const resolve = pendingResolve
  pendingResolve = null
  Taro.eventCenter.trigger(PRIVACY_NEEDED_EVENT, false)
  resolve?.({ event: 'disagree' })
}
