<template>
  <view :style="cardStyle">
    <view class="vip-card__top">
      <text class="vip-card__level">VIP {{ toNumber(p.level, 1) }}</text>
      <text v-if="p.expireTime" class="vip-card__expire">{{ p.expireTime }}到期</text>
    </view>
    <view v-if="p.showBenefits" class="vip-card__benefits">
      <view class="vip-card__benefit-item u-inline-row"><view class="fi fi--xs fi-check" /><text>专属标识</text></view>
      <view class="vip-card__benefit-item u-inline-row"><view class="fi fi--xs fi-check" /><text>积分加速</text></view>
      <view class="vip-card__benefit-item u-inline-row"><view class="fi fi--xs fi-check" /><text>优先体验</text></view>
    </view>
    <view class="vip-card__action t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goVip">
      <text class="vip-card__btn">查看权益</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import Taro from '@tarojs/taro'
import { getWrapperStyle , toNumber } from './composables'

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})

const cardStyle = computed(() => ({
  ...getWrapperStyle(p.value),
  background: `linear-gradient(135deg, ${p.value.bgColor || '#1a1a2e'}, ${p.value.accentColor || '#f59e0b'}55)`,
  borderRadius: (toNumber(p.value.borderRadius, 12)) * 2 + 'rpx',
  padding: (toNumber(p.value.paddingTop, 20)) * 2 + 'rpx 32rpx',
}))

const goVip = () => {
  Taro.navigateTo({ url: '/package_misc/pages/recharge/index' })
}
</script>

<style scoped>
.vip-card__top { display: flex; justify-content: space-between; align-items: center; }
.vip-card__level { font-size: var(--fs-40); font-weight: 800; color: var(--warning); letter-spacing: 4rpx; }
.vip-card__expire { font-size: var(--fs-24); color: rgba(255,255,255,0.7); }
.vip-card__benefits { display: flex; flex-wrap: wrap; gap: 16rpx; margin-top: 20rpx; }
.vip-card__benefit-item { font-size: var(--fs-24); color: rgba(255,255,255,0.9); }
.vip-card__action { margin-top: 24rpx; text-align: center; }
.vip-card__btn { display: inline-block; padding: 12rpx 48rpx; background: rgba(245,158,11,0.3); border: 2rpx solid var(--warning); color: var(--warning); font-size: var(--fs-26); font-weight: 600; border-radius: 32rpx; }
</style>
