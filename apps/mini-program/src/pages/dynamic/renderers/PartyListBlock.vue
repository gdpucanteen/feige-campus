<template>
  <view :style="getWrapperStyle(p)">
    <view
      v-for="item in list"
      :key="item.id || item.partyId"
      class="party-item"
      @tap="goDetail(item.id || item.partyId)"
    >
      <view class="party-item__main">
        <text class="party-item__title">{{ item.title || '组局活动' }}</text>
        <view v-if="p.showPublisher" class="party-item__meta">
          <text class="party-item__publisher">{{ item.userName || item.publisherName || '匿名' }}</text>
          <text v-if="p.showJoinNum" class="party-item__join-num">{{ item.currentJoin || item.joinCount || 0 }}人参与</text>
        </view>
      </view>
      <text class="party-item__state" :class="stateClass(item.state)">{{ stateText(item.state) }}</text>
    </view>
    <view v-if="!list.length" class="party-empty">
      <text>暂无组局活动</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { partyApi } from '@/services/api'
import { getWrapperStyle, toPositiveInt } from './composables'

interface PartyItem {
  id?: string
  partyId?: string
  title?: string
  userName?: string
  publisherName?: string
  currentJoin?: number
  joinCount?: number
  state?: number
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<PartyItem[]>([])

const stateText = (s?: number) => ({ 0: '进行中', 1: '已结束', 2: '已取消' }[s ?? 0] || '未知')
const stateClass = (s?: number) => `party-item__state--${s ?? 0}`

const goDetail = (id?: string) => {
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.navigateTo({ url: `/package_trade/pages/party-detail/index?id=${id}` })
  }
}

onMounted(async () => {
  try {
    const res = await partyApi.list({ page: 1, pageSize: toPositiveInt(p.value.pageSize, 10, 100) })
    list.value = ((res as { list?: PartyItem[] })?.list) || []
  } catch {
    list.value = []
  }
})
</script>

<style scoped>
.party-item { display: flex; justify-content: space-between; align-items: center; background: #fff; padding: 24rpx; border-bottom: 1rpx solid #f5f5f5; }
.party-item__main { flex: 1; }
.party-item__title { font-size: 28rpx; font-weight: 600; color: #333; }
.party-item__meta { display: flex; gap: 16rpx; margin-top: 8rpx; }
.party-item__publisher { font-size: 24rpx; color: #999; }
.party-item__join-num { font-size: 24rpx; color: #4f46e5; }
.party-item__state { font-size: 22rpx; padding: 4rpx 16rpx; border-radius: 20rpx; }
.party-item__state--0 { background: #f6ffed; color: #52c41a; }
.party-item__state--1 { background: #f5f5f5; color: #999; }
.party-item__state--2 { background: #fff1f0; color: #ff4d4f; }
.party-empty { text-align: center; padding: 40rpx; color: #ccc; font-size: 26rpx; }
</style>
