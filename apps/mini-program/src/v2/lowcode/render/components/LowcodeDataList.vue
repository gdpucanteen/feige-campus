<template>
  <view v-if="items.length > 0" class="lowcode-data-list">
    <view
      v-for="(item, index) in items"
      :key="String(item.id ?? index)"
      class="lowcode-data-list__item"
      :class="{ 'lowcode-data-list__item--card': itemLayout === 'card', 'lowcode-data-list__item--divider': showDivider && index < items.length - 1 }"
    >
      <text class="lowcode-data-list__title">{{ textOf(item, 'title') || textOf(item, 'name') || t('mini.lowcode.projectFallback', { index: index + 1 }) }}</text>
      <text v-if="textOf(item, 'description') || textOf(item, 'content')" class="lowcode-data-list__description">{{ textOf(item, 'description') || textOf(item, 'content') }}</text>
      <text v-if="textOf(item, 'status')" class="lowcode-data-list__status">{{ textOf(item, 'status') }}</text>
    </view>
  </view>
  <view v-else class="lowcode-data-list__empty"><text>{{ t('mini.lowcode.emptyData') }}</text></view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()
type Item = Record<string, unknown>
withDefaults(defineProps<{ itemLayout?: 'plain' | 'card'; showDivider?: boolean; items?: Item[] }>(), { itemLayout: 'plain', showDivider: false, items: () => [] })
function textOf(item: Item, key: string): string { const value = item[key]; return typeof value === 'string' || typeof value === 'number' ? String(value) : '' }
</script>

<style>
.lowcode-data-list { display: flex; flex-direction: column; gap: 16rpx; }
.lowcode-data-list__item { display: flex; flex-direction: column; gap: 6rpx; padding: 12rpx 0; }
.lowcode-data-list__item--card { padding: 24rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface); box-shadow: var(--feige-shadow-soft); }
.lowcode-data-list__item--divider { border-bottom: 1rpx solid var(--feige-border); }
.lowcode-data-list__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-data-list__description { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.lowcode-data-list__status { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-cta); }
.lowcode-data-list__empty { padding: 32rpx; text-align: center; color: var(--feige-text-tertiary); }
</style>