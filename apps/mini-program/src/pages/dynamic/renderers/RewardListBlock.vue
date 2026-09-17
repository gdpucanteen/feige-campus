<template>
  <view :style="getWrapperStyle(p)">
    <view
      v-for="item in list"
      :key="item.rewardId || item.id"
      class="reward-item"
      @tap="goDetail(item.contentId)"
    >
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
.reward-item { display: flex; justify-content: space-between; align-items: center; background: #fff; padding: 24rpx; border-bottom: 1rpx solid #f5f5f5; }
.reward-item__main { flex: 1; }
.reward-item__title { font-size: 28rpx; font-weight: 600; color: var(--text-primary); }
.reward-item__status { margin-top: 8rpx; }
.reward-status { font-size: 22rpx; padding: 4rpx 16rpx; border-radius: 20rpx; }
.reward-status--0 { background: rgba(245, 158, 11, 0.10); color: var(--warning); }
.reward-status--1 { background: rgba(59, 130, 246, 0.10); color: var(--info); }
.reward-status--2 { background: rgba(16, 185, 129, 0.10); color: var(--success); }
.reward-status--3 { background: rgba(239, 68, 68, 0.08); color: var(--danger); }
.reward-item__amount { font-size: 32rpx; font-weight: 700; color: var(--danger); margin-left: 16rpx; }
.reward-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: 26rpx; }
</style>
