<template>
  <view :style="getWrapperStyle(p)">
    <view class="rider-ranking__header">
      <text class="rider-ranking__title">{{ p.title || '骑手排行榜' }}</text>
    </view>
    <view class="rider-ranking__list">
      <view
        v-for="(item, i) in list"
        :key="item.userId || i"
        class="rider-ranking__item"
      >
        <text class="rider-ranking__rank" :class="rankClass(i)">{{ i + 1 }}</text>
        <view v-if="p.showAvatar" class="rider-ranking__avatar">
          <image v-if="item.avatarUrl" :src="item.avatarUrl" class="rider-ranking__avatar-img" mode="aspectFill" />
          <text v-else>🧑</text>
        </view>
        <text class="rider-ranking__name">{{ item.nickname || item.userName || '骑手' }}</text>
        <text v-if="p.showIncome" class="rider-ranking__income">¥{{ item.totalIncome || item.income || 0 }}</text>
      </view>
    </view>
    <view v-if="!list.length" class="rider-ranking__empty">
      <text>暂无排行数据</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { request } from '@/services/api'
import { getWrapperStyle, toPositiveInt } from './composables'

interface RiderItem {
  userId?: string
  nickname?: string
  userName?: string
  avatarUrl?: string
  totalIncome?: number
  income?: number
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<RiderItem[]>([])

const rankClass = (i: number) => ({
  0: 'rider-ranking__rank--gold',
  1: 'rider-ranking__rank--silver',
  2: 'rider-ranking__rank--bronze',
}[i] || '')

onMounted(async () => {
  try {
    const res = await request<{ list?: RiderItem[] }>({ url: '/v1/rider/ranking', params: { page: 1, pageSize: toPositiveInt(p.value.limit, 10, 100) } })
    list.value = res?.list || []
  } catch {
    list.value = []
  }
})
</script>

<style scoped>
.rider-ranking__header { margin-bottom: 16rpx; }
.rider-ranking__title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); }
.rider-ranking__item { display: flex; align-items: center; gap: 16rpx; padding: 16rpx 0; border-bottom: 1rpx solid var(--separator); }
.rider-ranking__rank { width: 40rpx; text-align: center; font-size: var(--fs-28); font-weight: 700; color: var(--text-tertiary); }
.rider-ranking__rank--gold { color: var(--warning); font-size: var(--fs-32); }
.rider-ranking__rank--silver { color: var(--text-tertiary); font-size: var(--fs-32); }
.rider-ranking__rank--bronze { color: var(--warning); font-size: var(--fs-32); }
.rider-ranking__avatar { width: 56rpx; height: 56rpx; border-radius: 50%; background: var(--bg-primary); display: flex; align-items: center; justify-content: center; font-size: var(--fs-28); overflow: hidden; }
.rider-ranking__avatar-img { width: 100%; height: 100%; }
.rider-ranking__name { flex: 1; font-size: var(--fs-26); color: var(--text-primary); }
.rider-ranking__income { font-size: var(--fs-28); font-weight: 700; color: var(--danger); }
.rider-ranking__empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
