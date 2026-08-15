<template>
  <view :style="getWrapperStyle(p)">
    <view class="lottery-header">
      <text class="lottery-title">{{ lotteryData?.title || p.title || '幸运抽奖' }}</text>
      <view v-if="lotteryData" class="lottery-stats">
        <text class="lottery-stat">{{ lotteryData.currentParticipants || 0 }}人参与</text>
        <text v-if="lotteryData.state === 1" class="lottery-state lottery-state--done">已开奖</text>
        <text v-else-if="lotteryData.state === 2" class="lottery-state lottery-state--cancel">已取消</text>
        <text v-else class="lottery-state lottery-state--active">进行中</text>
      </view>
    </view>
    <view v-if="p.mode === 'grid' && prizes.length" class="lottery-grid">
      <view
        v-for="(prize, i) in prizes"
        :key="i"
        class="lottery-grid__item"
        :class="{ 'lottery-grid__item--highlight': highlightIndex === i }"
      >
        <text class="lottery-grid__name">{{ prize.prizeName || prize.name || '奖项' }}</text>
        <text v-if="prize.winnerName" class="lottery-grid__winner">{{ prize.winnerName }}</text>
      </view>
    </view>
    <view v-else-if="prizes.length" class="lottery-list">
      <view v-for="(prize, i) in prizes" :key="i" class="lottery-list__item">
        <text class="lottery-list__name">{{ prize.prizeName || prize.name }}</text>
        <text v-if="prize.winnerName" class="lottery-list__winner">{{ prize.winnerName }}</text>
      </view>
    </view>
    <view v-if="lotteryData && lotteryData.state === 0" class="lottery-action" @tap="handleParticipate">
      <text class="lottery-action__btn">立即参与</text>
    </view>
    <view v-if="!lotteryData && loaded" class="lottery-empty">
      <text>暂无抽奖活动</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { lotteryApi } from '@/services/api'
import { getWrapperStyle } from './composables'

interface LotteryData {
  lotteryId?: string
  title?: string
  currentParticipants?: number
  totalWinnerCount?: number
  state?: number
}
interface Prize {
  prizeName?: string
  name?: string
  winnerName?: string
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const lotteryData = ref<LotteryData | null>(null)
const prizes = ref<Prize[]>([])
const highlightIndex = ref(-1)
const loaded = ref(false)

const handleParticipate = async () => {
  if (!lotteryData.value?.lotteryId) return
  try {
    await lotteryApi.participate(lotteryData.value.lotteryId)
    Taro.showToast({ title: '参与成功', icon: 'success' })
    loadData()
  } catch {
    Taro.showToast({ title: '参与失败', icon: 'none' })
  }
}

const loadData = async () => {
  const contentId = p.value.contentId as string
  if (!contentId) { loaded.value = true; return }
  try {
    const res = await lotteryApi.detailByContent(contentId)
    lotteryData.value = res as LotteryData
    if (lotteryData.value?.lotteryId) {
      const prizeRes = await lotteryApi.prizes(lotteryData.value.lotteryId)
      prizes.value = (prizeRes as Prize[]) || []
    }
  } catch {
    lotteryData.value = null
  } finally {
    loaded.value = true
  }
}

onMounted(loadData)
</script>

<style scoped>
.lottery-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 24rpx; }
.lottery-title { font-size: 32rpx; font-weight: 700; color: #333; }
.lottery-stats { display: flex; align-items: center; gap: 12rpx; }
.lottery-stat { font-size: 24rpx; color: #999; }
.lottery-state { font-size: 22rpx; padding: 4rpx 16rpx; border-radius: 20rpx; }
.lottery-state--active { background: #fff7e6; color: #fa8c16; }
.lottery-state--done { background: #f6ffed; color: #52c41a; }
.lottery-state--cancel { background: #fff1f0; color: #ff4d4f; }
.lottery-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 12rpx; }
.lottery-grid__item { background: #fff; border: 2rpx solid #f0f0f0; border-radius: 12rpx; padding: 24rpx 12rpx; text-align: center; }
.lottery-grid__item--highlight { border-color: #fa8c16; background: #fff7e6; }
.lottery-grid__name { font-size: 26rpx; font-weight: 600; color: #333; display: block; }
.lottery-grid__winner { font-size: 22rpx; color: #fa8c16; display: block; margin-top: 8rpx; }
.lottery-list__item { display: flex; justify-content: space-between; padding: 16rpx 0; border-bottom: 1rpx solid #f5f5f5; }
.lottery-list__name { font-size: 26rpx; color: #333; }
.lottery-list__winner { font-size: 24rpx; color: #fa8c16; }
.lottery-action { margin-top: 24rpx; text-align: center; }
.lottery-action__btn { display: inline-block; padding: 16rpx 64rpx; background: linear-gradient(135deg, #fa8c16, #ffa940); color: #fff; font-size: 28rpx; font-weight: 600; border-radius: 40rpx; }
.lottery-empty { text-align: center; padding: 40rpx; color: #ccc; font-size: 26rpx; }
</style>
