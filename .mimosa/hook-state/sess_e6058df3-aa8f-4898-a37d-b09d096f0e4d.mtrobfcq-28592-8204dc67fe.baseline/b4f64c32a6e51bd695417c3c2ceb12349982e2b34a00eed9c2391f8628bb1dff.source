/**
 * T5.7: 隐私弹层 composable
 *
 * 功能:
 *  - 首次启动弹层: 检查本地存储 privacyAgreed 标记，未同意则弹层
 *  - wx.onNeedPrivacyAuthorization 接入: 微信要求隐私授权时回调
 *  - 拒绝后功能降级矩阵: 不同功能按权限分级降级
 *  - 敏感授权按场景触发: 不在初始化时一揽子请求
 *
 * P2-T2.6 规格: 首启弹层、拒绝后功能降级矩阵、wx.onNeedPrivacyAuthorization 接入点
 */

import { ref, readonly } from 'vue'
import Taro from '@tarojs/taro'

/** 本地存储 key */
const PRIVACY_AGREED_KEY = 'privacy-agreed'
const PRIVACY_VERSION_KEY = 'privacy-version'

/** 当前隐私政策版本（P2 后端配置接口下发后可动态更新） */
const CURRENT_PRIVACY_VERSION = '1.0.0'

/** 隐私授权状态 */
const isPrivacyAgreed = ref(false)
const showPrivacyPopup = ref(false)

/** 弹层 resolve 回调（wx.onNeedPrivacyAuthorization 的 resolve，event 为字面量联合） */
let pendingResolve: ((result: { event: 'exposureAuthorization' | 'agree' | 'disagree'; buttonId?: string }) => void) | null = null

/** 初始化隐私模块 */
function initPrivacy() {
  // 从本地存储恢复同意状态
  try {
    const agreed = Taro.getStorageSync(PRIVACY_AGREED_KEY)
    const version = Taro.getStorageSync(PRIVACY_VERSION_KEY)
    // 已同意且版本匹配当前版本才视为有效同意
    isPrivacyAgreed.value = agreed === true && version === CURRENT_PRIVACY_VERSION
  } catch {
    isPrivacyAgreed.value = false
  }

  // 首次启动或版本更新: 弹出隐私弹层
  if (!isPrivacyAgreed.value) {
    showPrivacyPopup.value = true
  }

  // T5.7: 接入 wx.onNeedPrivacyAuthorization
  // 微信在需要隐私授权时调用此回调，我们在回调中弹出隐私弹层
  if (typeof Taro.onNeedPrivacyAuthorization === 'function') {
    Taro.onNeedPrivacyAuthorization((resolve) => {
      showPrivacyPopup.value = true
      pendingResolve = resolve
    })
  }
}

/** 同意隐私政策 */
function agreePrivacy() {
  isPrivacyAgreed.value = true
  showPrivacyPopup.value = false
  try {
    Taro.setStorageSync(PRIVACY_AGREED_KEY, true)
    Taro.setStorageSync(PRIVACY_VERSION_KEY, CURRENT_PRIVACY_VERSION)
  } catch {
    // 存储失败不阻塞
  }
  if (pendingResolve) {
    pendingResolve({ event: 'agree', buttonId: '' })
    pendingResolve = null
  }
}

/** 拒绝隐私政策 */
function refusePrivacy() {
  isPrivacyAgreed.value = false
  showPrivacyPopup.value = false
  try {
    Taro.setStorageSync(PRIVACY_AGREED_KEY, false)
  } catch {
    // 存储失败不阻塞
  }
  if (pendingResolve) {
    pendingResolve({ event: 'disagree' })
    pendingResolve = null
  }
}

/**
 * 功能降级矩阵: 检查某功能是否可用
 * 未同意隐私政策时，敏感功能降级
 */
export type SensitiveFeature =
  | 'location'
  | 'userInfo'
  | 'chooseAddress'
  | 'chooseLocation'
  | 'saveImageToAlbum'
  | 'camera'
  | 'clipboard'
  | 'payment'

/** 敏感功能列表: 未同意隐私政策时降级 */
const SENSITIVE_FEATURES: SensitiveFeature[] = [
  'location',
  'userInfo',
  'chooseAddress',
  'chooseLocation',
  'saveImageToAlbum',
  'camera',
  'payment', // MP-PRIVACY-02修复: payment 纳入敏感功能，未同意隐私政策时降级
]

/** 检查功能是否可用（降级矩阵） */
function isFeatureAvailable(feature: SensitiveFeature): boolean {
  if (!SENSITIVE_FEATURES.includes(feature)) return true
  return isPrivacyAgreed.value
}

/**
 * 按场景请求敏感授权
 * 不在初始化时一揽子请求，而是在具体功能需要时按场景触发
 */
async function requestScope(scope: string): Promise<boolean> {
  if (!isPrivacyAgreed.value) {
    showPrivacyPopup.value = true
    return false
  }
  try {
    const res = await Taro.getSetting()
    const scopeKey = `scope.${scope}` as keyof typeof res.authSetting
    if (res.authSetting[scopeKey]) {
      return true
    }
    const authRes = await Taro.authorize({ scope: `scope.${scope}` as 'scope.userInfo' })
    return !!authRes
  } catch {
    return false
  }
}

export function usePrivacy() {
  return {
    isPrivacyAgreed: readonly(isPrivacyAgreed),
    showPrivacyPopup: readonly(showPrivacyPopup),
    initPrivacy,
    agreePrivacy,
    refusePrivacy,
    isFeatureAvailable,
    requestScope,
  }
}
