<template>
  <view :style="getWrapperStyle(p)">
    <view
      v-for="item in list"
      :key="item.activityId || item.id"
      class="activity-item t-press"
      hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.activityId || item.id)">
      <image v-if="item.image || item.coverUrl" class="activity-item__img" :src="item.image || item.coverUrl" mode="aspectFill" />
      <view v-else class="activity-item__placeholder">
        <view class="fi fi--md fi-party" />
      </view>
      <view class="activity-item__info">
        <text class="activity-item__title">{{ item.title || '活动' }}</text>
        <view class="activity-item__meta">
          <text v-if="item.startTime" class="activity-item__time">{{ item.startTime }}</text>
          <text v-if="p.showState" class="activity-item__state" :class="stateClass(item.state)">{{ stateText(item.state) }}</text>
        </view>
        <view v-if="p.showJoinBtn && item.state === 0" class="activity-item__action t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleSignUp(item)">
          <text class="activity-item__btn">立即报名</text>
        </view>
      </view>
    </view>
    <view v-if="!list.length" class="activity-empty">
      <text>暂无活动</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { activityApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { getWrapperStyle, toPositiveInt } from './composables'

interface ActivityItem {
  activityId?: string
  id?: string
  title?: string
  image?: string
  coverUrl?: string
  startTime?: string
  state?: number
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<ActivityItem[]>([])
const auth = useAuthStore()

const stateText = (s?: number) => ({ 0: '报名中', 1: '已结束', 2: '已取消' }[s ?? 0] || '未知')
const stateClass = (s?: number) => `activity-item__state--${s ?? 0}`

const goDetail = (id?: string) => {
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.navigateTo({ url: `/package_misc/pages/sign-up/index?activityId=${id}` })
  }
}

const handleSignUp = async (item: ActivityItem) => {
  const id = item.activityId || item.id
  if (!id) return
  try {
    // BUG-29修复: 此前读取不存在的 storage key 'userInfo'（auth store 持久化 key 是 feige-auth），
    // 报名姓名恒为"匿名"；改从 auth store 取当前用户昵称
    await activityApi.signUp(id, { name: auth.user?.nickname || '匿名', phone: '' })
    Taro.showToast({ title: '报名成功', icon: 'success' })
  } catch {
    Taro.showToast({ title: '报名失败', icon: 'none' })
  }
}

onMounted(async () => {
  try {
    const res = await activityApi.list({
      page: 1,
      pageSize: toPositiveInt(p.value.pageSize, 10, 100),
      state: 0,
      schoolId: auth.schoolId || undefined,
    })
    list.value = ((res as { list?: ActivityItem[] })?.list) || []
  } catch {
    list.value = []
    Taro.showToast({ title: '活动加载失败', icon: 'none' })
  }
})
</script>

<style scoped>
.activity-item { display: flex; gap: 16rpx; background: var(--bg-card); padding: 24rpx; border-bottom: 1rpx solid var(--separator); }
.activity-item__img { width: 160rpx; height: 160rpx; border-radius: 12rpx; flex-shrink: 0; }
.activity-item__placeholder { width: 160rpx; height: 160rpx; border-radius: 12rpx; background: var(--bg-primary); display: flex; align-items: center; justify-content: center; font-size: var(--fs-56); flex-shrink: 0; }
.activity-item__info { flex: 1; }
.activity-item__title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; }
.activity-item__meta { display: flex; gap: 16rpx; margin-top: 8rpx; }
.activity-item__time { font-size: var(--fs-24); color: var(--text-tertiary); }
.activity-item__state { font-size: var(--fs-22); padding: 2rpx 12rpx; border-radius: 16rpx; }
.activity-item__state--0 { background: var(--success-bg); color: var(--success); }
.activity-item__state--1 { background: var(--info-bg); color: var(--info); }
.activity-item__state--2 { background: var(--bg-primary); color: var(--text-tertiary); }
.activity-item__state--3 { background: var(--danger-bg); color: var(--danger); }
.activity-item__action { margin-top: 12rpx; }
.activity-item__btn { display: inline-block; padding: 8rpx 32rpx; background: var(--accent); color: #fff; font-size: var(--fs-24); border-radius: 24rpx; }
.activity-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
