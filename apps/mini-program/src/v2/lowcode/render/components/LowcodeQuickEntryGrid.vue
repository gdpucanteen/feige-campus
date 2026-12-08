<template>
  <view class="lowcode-quick-grid" :style="gridStyle">
    <view
      v-for="(entry, index) in entries"
      :key="index"
      class="lowcode-quick-grid__item"
      hover-class="lowcode-quick-grid__item--hover"
      @tap.stop="onTap(entry)"
    >
      <text class="lowcode-quick-grid__icon" :style="iconStyle">{{ entry.icon }}</text>
      <text class="lowcode-quick-grid__label">{{ entry.label }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 快捷入口网格：图标在上、文案在下，列数 3/4/5 均匀分布。
 * 点击上抛 tap，由分发器按 node.events(tap) 供给 actionId；
 * 图标为字形/emoji 直出，颜色随 --feige-text。
 */
import { computed } from 'vue'
import { safeMiniProgramLink } from '../../safe-link'

export interface QuickEntry {
  icon: string
  label: string
  link?: string
}

const props = defineProps<{
  entries?: QuickEntry[]
  columns?: number
  iconSize?: number
  bgColor?: string
}>()

const emit = defineEmits<{
  (e: 'tap'): void
  (e: 'entry-tap', entry: QuickEntry & { link: string }): void
}>()

const entries = props.entries ?? []

const gridStyle = computed(() => ({
  gridTemplateColumns: `repeat(${props.columns ?? 4}, minmax(0, 1fr))`,
  backgroundColor: props.bgColor || 'var(--feige-surface)',
}))
const iconStyle = computed(() => ({
  fontSize: `${rpxLength(props.iconSize ?? 48)}`,
}))

function onTap(entry: QuickEntry): void {
  // 每格配置了合法站内链接时独立跳转；非法/外链回落整块 tap 动作，入口不失效。
  const link = safeMiniProgramLink(entry.link)
  if (link) {
    emit('entry-tap', { ...entry, link })
    return
  }
  emit('tap')
}
</script>

<style>
.lowcode-quick-grid {
  display: grid;
  gap: 24rpx 0;
  padding: 24rpx 0;
}
.lowcode-quick-grid__item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12rpx;
  padding: 8rpx;
}
.lowcode-quick-grid__item--hover { opacity: 0.7; }
.lowcode-quick-grid__icon {
  line-height: 1;
}
.lowcode-quick-grid__label {
  max-width: 100%;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text);
}
</style>
