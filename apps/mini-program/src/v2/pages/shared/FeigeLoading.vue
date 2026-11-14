<template>
  <view class="feige-phase">
    <view class="feige-spinner" />
    <text v-if="text !== ''" class="feige-phase__copy">{{ displayText }}</text>
    <slot />
  </view>
</template>

<script setup lang="ts">
/**
 * 统一加载相位：spinner + 可选文案（缺省走语言包 mini.common.loading；text='' 显式纯 spinner）。
 * 全站手写的 `<view class="feige-phase"><view class="feige-spinner" /><text>…` 三行模板由此收口。
 * 基类样式在 design-tokens.scss（.feige-phase/.feige-spinner），组件只放自身增量。
 */
import { computed } from 'vue'
import { useMiniI18n } from '../../i18n'

const props = defineProps<{ text?: string }>()
const { t } = useMiniI18n()
const displayText = computed(() => (props.text === undefined ? t('mini.common.loading') : props.text))
</script>