<template>
  <view :style="{ background: blockProps.bgColor || '#fff', borderRadius: (blockProps.borderRadius || 12) * 2 + 'rpx' }">
    <view style="padding: 24rpx 32rpx; font-size: 32rpx; font-weight: 600; border-bottom: 1rpx solid #f5f5f5">{{ blockProps.title }}</view>
    <view v-for="(item, i) in rankingList" :key="i" style="display: flex; align-items: center; gap: 24rpx; padding: 20rpx 32rpx">
      <text :style="{ width: '48rpx', textAlign: 'center', fontSize: '32rpx', fontWeight: 'bold', color: i < 3 ? ['#ff4d4f','#fa8c16','#faad14'][i] : '#ccc' }">{{ i + 1 }}</text>
      <view v-if="blockProps.showAvatar" style="width: 64rpx; height: 64rpx; border-radius: 50%; background: #4f46e5; display: flex; align-items: center; justify-content: center; color: #fff; font-size: 26rpx">{{ item.name?.[0] || 'U' }}</view>
      <text style="flex: 1; font-size: 28rpx">{{ item.name || ('用户' + (i+1)) }}</text>
      <text v-if="blockProps.showScore" style="font-size: 26rpx; color: #4f46e5; font-weight: 600">{{ item.score || (1000 - i * 50) }}分</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
const { t } = useI18n()
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
// 解构 props.props 为 blockProps 以避免双重 props 引用
const blockProps = computed(() => props.props)
const rankingList = computed(() => {
  const limit = Math.min(blockProps.value.limit || 5, 5)
  return Array.from({ length: limit }, (_, i) => ({
    name: t('用户') + (i + 1),
    score: 1000 - i * 50,
  }))
})
</script>
