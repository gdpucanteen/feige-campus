/**
 * 新手引导（纯前端，无后端依赖）。
 *
 * <p>模型：
 * <ul>
 *   <li>{@code feige.v2.onboarding.done}：三步引导卡片是否已看完/跳过；</li>
 *   <li>{@code feige.v2.onboarding.publishBubble}：发布按钮一次性气泡是否已展示过；</li>
 *   <li>两个标记都是设备本地（Taro storage），仅控制 UI 展示，不构成任何权限/状态；</li>
 *   <li>存储不可用时退化为"本次会话生效"，不阻断页面（与 admin-mode / hidden-contents 同口径）。</li>
 * </ul>
 */
import Taro from '@tarojs/taro'
import { ref } from 'vue'

/** 存储键：带 v2 版本前缀，避免与其它页面的键冲突（与 admin-mode / hidden-contents 同口径）。 */
export const ONBOARDING_DONE_KEY = 'feige.v2.onboarding.done'
export const ONBOARDING_PUBLISH_BUBBLE_KEY = 'feige.v2.onboarding.publishBubble'

function readFlag(key: string): boolean {
  try {
    return Taro.getStorageSync(key) === true
  } catch {
    return false
  }
}

function writeFlag(key: string, value: boolean): void {
  try {
    Taro.setStorageSync(key, value)
  } catch {
    // 存储不可用：本次会话态仍生效，只是不跨刷新持久化。
  }
}

/** 三步引导卡片是否应展示（响应式，模板直接消费）。初值来自本地存储。 */
export const onboardingVisible = ref<boolean>(!readFlag(ONBOARDING_DONE_KEY))

/** 发布按钮一次性气泡是否应展示（响应式）。初值来自本地存储。 */
export const publishBubbleVisible = ref<boolean>(!readFlag(ONBOARDING_PUBLISH_BUBBLE_KEY))

/** 看完/跳过三步引导：写存储 + 关闭卡片。 */
export function dismissOnboarding(): void {
  onboardingVisible.value = false
  writeFlag(ONBOARDING_DONE_KEY, true)
}

/** 发布按钮气泡已展示（点过发布或展示数秒后调用）：写存储 + 关闭气泡。 */
export function dismissPublishBubble(): void {
  publishBubbleVisible.value = false
  writeFlag(ONBOARDING_PUBLISH_BUBBLE_KEY, true)
}

/** 测试/登出复位：清掉两个标记，下次进入重新展示。 */
export function resetOnboarding(): void {
  onboardingVisible.value = true
  publishBubbleVisible.value = true
  try {
    Taro.removeStorageSync(ONBOARDING_DONE_KEY)
    Taro.removeStorageSync(ONBOARDING_PUBLISH_BUBBLE_KEY)
  } catch {
    // ignore
  }
}
