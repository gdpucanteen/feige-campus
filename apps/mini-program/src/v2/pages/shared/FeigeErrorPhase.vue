<template>
  <view class="feige-phase feige-phase--error">
    <view class="feige-phase__icon">
      <view class="feige-i" :class="isAuth ? 'feige-i-lock-gray' : 'feige-i-warn-red'" />
    </view>
    <text class="feige-phase__title">{{ isAuth ? t('mini.common.needLogin') : t('mini.common.loadFailedTitle') }}</text>
    <text class="feige-phase__copy">{{ text }}</text>
    <button
      v-if="isAuth"
      class="feige-button feige-error-phase__action"
      @tap="goLogin"
    >{{ signInActionText() }}</button>
    <button
      v-else
      class="feige-button feige-button--soft feige-error-phase__action"
      @tap="emit('retry')"
    >{{ t('mini.common.reload') }}</button>
  </view>
</template>

<script setup lang="ts">
/**
 * 统一错误相位：认证类错误给登录引导（`signInActionText()`），其余给"重新加载"。
 * 认证判定来自 page-utils 的 describePageError（401 / AUTH 家族 / TENANT_CONTEXT_MISSING）。
 * 动作键文案与提交类失败出口同源同清——R-12 第二批起唯一字面量在语言包，模板不再写死。
 */
import { computed } from 'vue'
import Taro from '@tarojs/taro'
import { signInActionText } from './page-utils'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

const props = defineProps<{ text?: string; kind?: string }>()
const emit = defineEmits<{ retry: [] }>()

const isAuth = computed(() => props.kind === 'auth')

function goLogin(): void {
  void Taro.navigateTo?.({ url: '/v2/pages/auth/index' })
}
</script>

<style lang="scss">
.feige-error-phase__action {
  margin-top: 12rpx;
  min-width: 260rpx;
  background: var(--feige-cta);
  color: var(--feige-accent-contrast);
}
.feige-error-phase__action.feige-button--soft {
  background: var(--feige-surface-muted);
  color: var(--feige-text-secondary);
}
</style>
