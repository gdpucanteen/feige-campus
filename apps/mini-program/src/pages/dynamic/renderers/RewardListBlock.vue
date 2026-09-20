<template>
  <view :style="getWrapperStyle(p)">
    <view
      v-for="item in list"
      :key="item.rewardId || item.id"
      class="reward-item t-press"
      hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.contentId)">
      <view class="reward-item__main">
        <text class="reward-item__title">{{ item.title || '悬赏任务' }}</text>
        <view v-if="p.showStatus" class="reward-item__status">
          <text :class="statusClass(item.state)">{{ statusText(item.state) }}</text>
        </view>
      </view>
      <text v-if="p.showAmount" class="reward-item__amount">¥{{ item.amount || item.rewardAmount || 0 }}</text>
    </view>
    <view v-if="!list.length" class="reward-empty">
      <text>暂无悬赏任务</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { rewardApi } from '@/services/api'
import { getWrapperStyle } from './composables'

interface RewardItem {
  rewardId?: string
  id?: string
  contentId?: string
  title?: string
  amount?: number
  rewardAmount?: number
  state?: number
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<RewardItem[]>([])

const statusText = (s?: number) => ({ 0: '进行中', 1: '已认领', 2: '已完成', 3: '已取消' }[s ?? 0] || '未知')
const statusClass = (s?: number) => `reward-status reward-status--${s ?? 0}`

const goDetail = (contentId?: string) => {
  if (contentId && /^[a-zA-Z0-9\-_]+$/.test(contentId)) {
    Taro.navigateTo({ url: `/pages/content-detail/index?id=${contentId}` })
  }
}

onMounted(async () => {
  const contentId = typeof p.value.contentId === 'string' ? p.value.contentId : ''
  if (!contentId) return
  try {
    const reward = await rewardApi.getByContent(contentId)
    list.value = reward && typeof reward === 'object' ? [reward as RewardItem] : []
  } catch {
    list.value = []
  }
})
</script>

<style scoped>
.reward-item { display: flex; justify-content: space-between; align-items: center; background: var(--bg-card); padding: 24rpx; border-bottom: 1rpx solid var(--separator); }
.reward-item__main { flex: 1; }
.reward-item__title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }
.reward-item__status { margin-top: 8rpx; }
.reward-status { font-size: var(--fs-22); padding: 4rpx 16rpx; border-radius: 20rpx; }
.reward-status--0 { background: var(--warning-bg); color: var(--warning); }
.reward-status--1 { background: var(--info-bg); color: var(--info); }
.reward-status--2 { background: var(--success-bg); color: var(--success); }
.reward-status--3 { background: var(--danger-bg); color: var(--danger); }
.reward-item__amount { font-size: var(--fs-32); font-weight: 700; color: var(--danger); margin-left: 16rpx; }
.reward-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
