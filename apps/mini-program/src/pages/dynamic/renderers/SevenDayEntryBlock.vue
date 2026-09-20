<template>
  <view :style="entryStyle">
    <view class="sevenday__icon">💕</view>
    <view class="sevenday__content">
      <text class="sevenday__title">{{ p.title || '七日情侣' }}</text>
      <text class="sevenday__desc">{{ p.desc || '匹配你的专属缘分' }}</text>
    </view>
    <view class="sevenday__action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goSevenDay">
      <text class="sevenday__btn">{{ matchState === 1 ? '查看匹配' : '去报名' }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import Taro from '@tarojs/taro'
import { getWrapperStyle , toNumber } from './composables'

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const matchState = computed(() => toNumber(p.value.matchState, 0))

const entryStyle = computed(() => ({
  ...getWrapperStyle(p.value),
  background: (p.value.bgColor as string) || '#fdf2f8',
  borderRadius: (toNumber(p.value.borderRadius, 12)) * 2 + 'rpx',
  padding: (toNumber(p.value.paddingTop, 20)) * 2 + 'rpx 32rpx',
  display: 'flex',
  alignItems: 'center',
  gap: '24rpx',
}))

const goSevenDay = () => {
  const batchNum = typeof p.value.batchNum === 'string' ? p.value.batchNum.trim() : ''
  if (!batchNum) {
    Taro.showToast({ title: 'Please configure a batch first', icon: 'none' })
    return
  }
  Taro.navigateTo({ url: `/package_misc/pages/seven-day/index?batchNum=${encodeURIComponent(batchNum)}` })
}
</script>

<style scoped>
.sevenday__icon { font-size: var(--fs-56); }
.sevenday__content { flex: 1; }
.sevenday__title { font-size: var(--fs-32); font-weight: 700; color: #ec4899; display: block; }
.sevenday__desc { font-size: var(--fs-24); color: var(--text-tertiary); display: block; margin-top: 4rpx; }
.sevenday__action { padding: 12rpx 32rpx; background: #ec4899; border-radius: 32rpx; }
.sevenday__btn { font-size: var(--fs-26); color: #fff; }
</style>
