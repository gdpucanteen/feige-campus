<template>
  <view class="feige-empty" :class="{ 'feige-empty--compact': compact }">
    <view v-if="icon" class="feige-empty__icon">
      <view class="feige-i" :class="icon" />
    </view>
    <text class="feige-empty__title">{{ title }}</text>
    <text v-if="copy" class="feige-empty__copy">{{ copy }}</text>
    <slot />
  </view>
</template>

<script setup lang="ts">
/**
 * 统一空态：圆底图标 + 标题 + 可选说明 + 可选 CTA 插槽（feed 发现键、withdrawals 重申键等
 * 特殊内容用插槽承接）。全站手写的 `.feige-empty` 三行模板由此收口，基类样式在
 * design-tokens.scss（.feige-empty 及 compact 档），组件只放自身增量。
 */
defineProps<{
  /** feige-i 图标类名（如 feige-i-message-gray）；缺省无图标 */
  icon?: string
  title: string
  copy?: string
  /** 紧凑档：页内区块空态（间距/图标收一档） */
  compact?: boolean
}>()
</script>
