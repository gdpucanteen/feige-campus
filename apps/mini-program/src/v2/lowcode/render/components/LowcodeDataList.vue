<template>
  <view v-if="items.length > 0" class="lowcode-data-list">
    <view
      v-for="(item, index) in items"
      :key="String(item.id ?? index)"
      class="lowcode-data-list__item"
      :class="{ 'lowcode-data-list__item--card': itemLayout === 'card', 'lowcode-data-list__item--divider': showDivider && index < items.length - 1 }"
    >
      <text class="lowcode-data-list__title">{{ textOf(item, 'title') || textOf(item, 'name') || `项目 ${index + 1}` }}</text>
      <text v-if="textOf(item, 'description') || textOf(item, 'content')" class="lowcode-data-list__description">{{ textOf(item, 'description') || textOf(item, 'content') }}</text>
      <text v-if="textOf(item, 'status')" class="lowcode-data-list__status">{{ textOf(item, 'status') }}</text>
    </view>
  </view>
  <view v-else class="lowcode-data-list__empty"><text>暂无数据</text></view>
</template>

<script setup lang="ts">
type Item = Record<string, unknown>
withDefaults(defineProps<{ itemLayout?: 'plain' | 'card'; showDivider?: boolean; items?: Item[] }>(), { itemLayout: 'plain', showDivider: false, items: () => [] })
function textOf(item: Item, key: string): string { const value = item[key]; return typeof value === 'string' || typeof value === 'number' ? String(value) : '' }
</script>

<style>
.lowcode-data-list { display: flex; flex-direction: column; gap: 12rpx; }
.lowcode-data-list__item { display: flex; flex-direction: column; gap: 6rpx; padding: 12rpx 0; }
.lowcode-data-list__item--card { padding: 20rpx; border-radius: 16rpx; background: #fff; box-shadow: 0 4rpx 18rpx rgba(0,0,0,.05); }
.lowcode-data-list__item--divider { border-bottom: 1rpx solid #ebeef5; }
.lowcode-data-list__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600; color: #303133; }
.lowcode-data-list__description { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: #606266; }
.lowcode-data-list__status { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: #1677ff; }
.lowcode-data-list__empty { padding: 32rpx; text-align: center; color: #909399; }
</style>