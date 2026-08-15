<template>
  <view :style="walletStyle">
    <view class="wallet-card__top">
      <text class="wallet-card__label">我的钱包</text>
      <view v-if="p.showWithdraw" class="wallet-card__withdraw" @tap="goRecharge">
        <text>提现</text>
      </view>
    </view>
    <view v-if="p.showBalance" class="wallet-card__balance">
      <text class="wallet-card__balance-num">{{ balance }}</text>
      <text class="wallet-card__balance-unit">元</text>
    </view>
    <view v-if="p.showIncome" class="wallet-card__income">
      <text class="wallet-card__income-label">累计收益</text>
      <text class="wallet-card__income-num">{{ totalIncome }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { walletApi } from '@/services/api'
import { getWrapperStyle } from './composables'

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const balance = ref('0.00')
const totalIncome = ref('0.00')

const walletStyle = computed(() => ({
  ...getWrapperStyle(p.value),
  background: `linear-gradient(135deg, ${p.value.accentColor || '#4f46e5'}, ${p.value.accentColor || '#4f46e5'}cc)`,
  borderRadius: ((p.value.borderRadius as number) || 12) * 2 + 'rpx',
  padding: ((p.value.paddingTop as number) || 20) * 2 + 'rpx 32rpx',
}))

const goRecharge = () => {
  Taro.navigateTo({ url: '/package_misc/pages/recharge/index' })
}

onMounted(async () => {
  try {
    const bal = await walletApi.balance()
    balance.value = String(bal ?? '0.00')
    const res = await walletApi.records(1, 1)
    const result = res as { total?: number; totalAmount?: number }
    totalIncome.value = String(result?.total ?? result?.totalAmount ?? '0.00')
  } catch {
    // 静默失败
  }
})
</script>

<style scoped>
.wallet-card__top { display: flex; justify-content: space-between; align-items: center; }
.wallet-card__label { font-size: 26rpx; color: rgba(255,255,255,0.8); }
.wallet-card__withdraw { padding: 8rpx 24rpx; background: rgba(255,255,255,0.2); border-radius: 24rpx; }
.wallet-card__withdraw text { font-size: 24rpx; color: #fff; }
.wallet-card__balance { display: flex; align-items: baseline; gap: 8rpx; margin-top: 24rpx; }
.wallet-card__balance-num { font-size: 56rpx; font-weight: 700; color: #fff; }
.wallet-card__balance-unit { font-size: 28rpx; color: rgba(255,255,255,0.8); }
.wallet-card__income { display: flex; align-items: baseline; gap: 12rpx; margin-top: 16rpx; }
.wallet-card__income-label { font-size: 24rpx; color: rgba(255,255,255,0.7); }
.wallet-card__income-num { font-size: 28rpx; color: #fff; font-weight: 600; }
</style>
