<template>
  <view class="lowcode-operation-slot" :style="rootStyle" hover-class="lowcode-operation-slot--hover" @tap.stop="onTap">
    <view class="lowcode-operation-slot__main">
      <text class="lowcode-operation-slot__title">{{ title }}</text>
      <text v-if="subtitle" class="lowcode-operation-slot__subtitle">{{ subtitle }}</text>
    </view>
    <text class="lowcode-operation-slot__arrow">›</text>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 运营位插槽：横向浅灰卡片，标题 + 副标题，右侧箭头指示可点击。
 * 点击上抛 tap，由分发器按 node.events(tap) 供给 actionId。
 */
import { computed } from 'vue'

const props = defineProps<{
  title: string
  subtitle?: string
  bgColor?: string
  link?: string
  radius?: number
}>()

const emit = defineEmits<{
  (e: 'tap'): void
}>()

const rootStyle = computed(() => ({
  backgroundColor: props.bgColor || 'var(--feige-surface-muted)',
  borderRadius: `${rpxLength(props.radius ?? 16)}`,
}))

function onTap(): void { emit('tap') }
</script>

<style>
.lowcode-operation-slot {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 16rpx;
  padding: 24rpx 28rpx;
}
.lowcode-operation-slot--hover { opacity: 0.85; }
.lowcode-operation-slot__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6rpx;
}
.lowcode-operation-slot__title {
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  font-weight: 600;
  color: var(--feige-text);
}
.lowcode-operation-slot__subtitle {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-secondary);
}
.lowcode-operation-slot__arrow {
  flex-shrink: 0;
  font-size: calc(36rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
}
</style>
