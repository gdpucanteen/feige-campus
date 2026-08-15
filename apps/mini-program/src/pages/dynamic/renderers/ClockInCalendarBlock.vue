<template>
  <view :style="getWrapperStyle(p)">
    <view class="clockin-header">
      <text class="clockin-title">{{ activityData?.title || '打卡活动' }}</text>
      <text v-if="activityData?.continuousDays !== undefined" class="clockin-streak">连续{{ activityData.continuousDays }}天</text>
    </view>
    <view class="clockin-calendar">
      <view class="clockin-weekdays">
        <text v-for="d in weekdays" :key="d" class="clockin-weekday">{{ d }}</text>
      </view>
      <view class="clockin-days">
        <view
          v-for="(day, i) in calendarDays"
          :key="i"
          class="clockin-day"
          :class="{ 'clockin-day--checked': day.checked, 'clockin-day--today': day.isToday }"
        >
          <text class="clockin-day__num">{{ day.label }}</text>
          <text v-if="day.checked" class="clockin-day__check">✓</text>
        </view>
      </view>
    </view>
    <view v-if="activityData && activityData.state === 0" class="clockin-action" @tap="handleClockIn">
      <text class="clockin-action__btn">今日打卡</text>
    </view>
    <view v-if="!activityData && loaded" class="clockin-empty">
      <text>暂无打卡活动</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { clockInApi } from '@/services/api'
import { getWrapperStyle } from './composables'

interface ClockInActivityData {
  activityId?: string
  title?: string
  continuousDays?: number
  state?: number
}
interface ClockInRecord {
  clockDate?: string
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const activityData = ref<ClockInActivityData | null>(null)
const records = ref<ClockInRecord[]>([])
const loaded = ref(false)
const weekdays = ['日', '一', '二', '三', '四', '五', '六']

const calendarDays = computed(() => {
  const now = new Date()
  const year = now.getFullYear()
  const month = now.getMonth()
  const today = now.getDate()
  const daysInMonth = new Date(year, month + 1, 0).getDate()
  const firstDayOfWeek = new Date(year, month, 1).getDay()
  const checkedDates = new Set(records.value.map(r => r.clockDate?.slice(0, 10)).filter(Boolean))

  const days: { label: string | number; checked: boolean; isToday: boolean }[] = []
  for (let i = 0; i < firstDayOfWeek; i++) {
    days.push({ label: '', checked: false, isToday: false })
  }
  for (let d = 1; d <= daysInMonth; d++) {
    const dateStr = `${year}-${String(month + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`
    days.push({
      label: d,
      checked: checkedDates.has(dateStr),
      isToday: d === today,
    })
  }
  return days
})

const handleClockIn = async () => {
  const activityId = activityData.value?.activityId
  if (!activityId) return
  try {
    await clockInApi.pay(activityId)
    Taro.showToast({ title: '打卡成功', icon: 'success' })
    loadData()
  } catch {
    Taro.showToast({ title: '打卡失败', icon: 'none' })
  }
}

const loadData = async () => {
  const activityId = p.value.activityId as string
  if (!activityId) { loaded.value = true; return }
  try {
    const res = await clockInApi.activityDetail(activityId)
    activityData.value = res as ClockInActivityData
    if (activityData.value?.activityId) {
      const recRes = await clockInApi.myRecords(activityData.value.activityId)
      records.value = ((recRes as { list?: ClockInRecord[] })?.list) || []
    }
  } catch {
    activityData.value = null
  } finally {
    loaded.value = true
  }
}

onMounted(loadData)
</script>

<style scoped>
.clockin-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 24rpx; }
.clockin-title { font-size: 32rpx; font-weight: 700; color: #333; }
.clockin-streak { font-size: 24rpx; color: #4f46e5; background: #eef2ff; padding: 4rpx 16rpx; border-radius: 20rpx; }
.clockin-weekdays { display: grid; grid-template-columns: repeat(7, 1fr); margin-bottom: 8rpx; }
.clockin-weekday { text-align: center; font-size: 22rpx; color: #999; padding: 8rpx 0; }
.clockin-days { display: grid; grid-template-columns: repeat(7, 1fr); gap: 4rpx; }
.clockin-day { aspect-ratio: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; border-radius: 8rpx; background: #f9f9f9; }
.clockin-day--checked { background: #eef2ff; }
.clockin-day--today { border: 2rpx solid #4f46e5; }
.clockin-day__num { font-size: 24rpx; color: #666; }
.clockin-day--checked .clockin-day__num { color: #4f46e5; font-weight: 600; }
.clockin-day__check { font-size: 20rpx; color: #4f46e5; }
.clockin-action { margin-top: 24rpx; text-align: center; }
.clockin-action__btn { display: inline-block; padding: 16rpx 64rpx; background: #4f46e5; color: #fff; font-size: 28rpx; font-weight: 600; border-radius: 40rpx; }
.clockin-empty { text-align: center; padding: 40rpx; color: #ccc; font-size: 26rpx; }
</style>
