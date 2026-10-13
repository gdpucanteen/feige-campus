<template>
  <view class="lowcode-topic-chip" :style="chipStyle" hover-class="lowcode-topic-chip--hover" @tap.stop="onTap">
    <text class="lowcode-topic-chip__name"># {{ name }}</text>
    <text v-if="count !== undefined" class="lowcode-topic-chip__count">{{ count }}</text>
  </view>
</template>

<script setup lang="ts">
/**
 * 话题标签：#话题名 + 可选内容数。
 * 背景色/文字颜色/圆角/内边距/字号均可由 props 覆盖。
 * 点击上抛 tap，由分发器按 node.events(tap) 供给 actionId。
 */
import { computed } from 'vue'

const props = defineProps<{
  name: string
  count?: number
  // 样式覆盖
  bgColor?: string
  textColor?: string
  radius?: number
  padding?: number
  fontSize?: number
}>()

const emit = defineEmits<{
  (e: 'tap'): void
}>()

const chipStyle = computed(() => ({
  backgroundColor: props.bgColor || 'var(--feige-surface-muted)',
  color: props.textColor || 'var(--feige-text)',
  borderRadius: props.radius !== undefined ? `${props.radius}rpx` : 'var(--feige-radius-full)',
  padding: props.padding !== undefined ? `${props.padding}rpx 24rpx` : '8rpx 24rpx',
  fontSize: `calc(${props.fontSize ?? 24}rpx * var(--feige-font-scale, 1))`,
}))

function onTap(): void { emit('tap') }
</script>

<style>
.lowcode-topic-chip {
  display: inline-flex;
  flex-direction: row;
  align-items: center;
  gap: 8rpx;
}
.lowcode-topic-chip--hover { opacity: 0.85; }
.lowcode-topic-chip__name {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  font-weight: 600;
}
.lowcode-topic-chip__count {
  font-size: calc(22rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
}
</style>
