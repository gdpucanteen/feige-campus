<template>
  <view class="feige-phase feige-phase--error">
    <view class="feige-phase__icon">
      <view class="feige-i" :class="iconClass" />
    </view>
    <text class="feige-phase__title">{{ titleText }}</text>
    <text class="feige-phase__copy">{{ text }}</text>
    <button
      v-if="isAuth"
      class="feige-button feige-error-phase__action"
      @tap="goLogin"
    >{{ signInActionText() }}</button>
    <!-- 学生认证 403 有出口：用户自己能解开，给认证引导动作（文案统一取 studentVerifyActionText） -->
    <button
      v-else-if="isVerify"
      class="feige-button feige-error-phase__action"
      @tap="goVerify"
    >{{ studentVerifyActionText() }}</button>
    <button v-else-if="schoolRecovery" class="feige-button feige-error-phase__action"
      @tap="Taro.navigateTo({url: schoolRecovery.url})">{{ schoolRecovery.label }}</button>
    <!-- gone（404/410 永久终态）不给重试键：点了必然再失败一次，等于把用户留在原地点空。
         返回出口由 FeigeTopbar 的返回键承担，这里只如实说"没有了"。
         missing（URL 缺必需参数）同理：重试还是同一个坏 URL，键留着只是骗人点。
         forbidden（403 跨校/无权限，契约统一 retryable:false）同理：权限不会因为再点一次而变。 -->
    <button
      v-else-if="!isGone && !isMissing && !isForbidden"
      class="feige-button feige-button--soft feige-error-phase__action"
      @tap="emit('retry')"
    >{{ retryLabel || t('mini.common.reload') }}</button>
  </view>
</template>

<script setup lang="ts">
/**
 * 统一错误相位，按 `describePageError` / 页面显式设置的 kind 分六档：
 * - `auth`      登录引导
 * - `verify`    学生认证引导（403 但用户自己能解）
 * - `forbidden` 403 跨校/无权限：只说"无权访问"，不给动作键
 * - `gone`      404/410 永久终态：只报"没有了"，不给动作键
 * - `missing`   URL 缺必需参数：不给动作键
 * - `error`     其余可重试失败：「重新加载」
 * 动作键文案与提交类失败出口同源同清——R-12 第二批起唯一字面量在语言包，模板不再写死。
 *
 * <p>`retryLabel` 是可选覆盖：个别页面的重试动词有自己的既有文案与单测口径
 * （如协议页 `mini.agreement.retry` =「重试」），不为了统一按钮就改掉既有文案。
 */
import { computed } from 'vue'
import Taro from '@tarojs/taro'
import { signInActionText, studentVerifyActionText, schoolActionRemedyFor } from './page-utils'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

const props = defineProps<{ text?: string; kind?: string; retryLabel?: string }>()
const emit = defineEmits<{ retry: [] }>()

const isAuth = computed(() => props.kind === 'auth')
const isGone = computed(() => props.kind === 'gone')
const isMissing = computed(() => props.kind === 'missing')
const isForbidden = computed(() => props.kind === 'forbidden')
const isVerify = computed(() => props.kind === 'verify')
const schoolRecovery = computed(() => props.kind === 'schoolHelp' || props.kind === 'verificationProgress' || props.kind === 'schoolSanctions'
  ? schoolActionRemedyFor('SCHOOL_ACTION_DENIED', props.kind === 'schoolHelp' ? 'SCHOOL_HELP'
    : props.kind === 'verificationProgress' ? 'VERIFICATION_PROGRESS' : 'SCHOOL_SANCTIONS') : null)
const iconClass = computed(() => {
  if (isAuth.value || isForbidden.value || isVerify.value) return 'feige-i-lock-gray'
  if (isGone.value || isMissing.value) return 'feige-i-message-gray'
  return 'feige-i-warn-red'
})
const titleText = computed(() => {
  if (isAuth.value) return t('mini.common.needLogin')
  if (isGone.value) return t('mini.shared.goneTitle')
  if (isMissing.value) return t('mini.shared.missingParamsTitle')
  if (isForbidden.value || schoolRecovery.value) return t('mini.shared.forbiddenTitle')
  if (isVerify.value) return t('mini.shared.verifyRequiredTitle')
  return t('mini.common.loadFailedTitle')
})

function goLogin(): void {
  void Taro.navigateTo?.({ url: '/v2/pages/auth/index' })
}

function goVerify(): void {
  void Taro.navigateTo?.({ url: '/v2/pages-trade/verification/index' })
}
</script>

<style lang="scss">
.feige-error-phase__action {
  margin-top: 12rpx;
  min-width: 260rpx;
  background: var(--feige-cta);
  color: var(--feige-on-cta);
}
.feige-error-phase__action.feige-button--soft {
  background: var(--feige-surface-muted);
  color: var(--feige-text-secondary);
}
</style>
