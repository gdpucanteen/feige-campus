<template>
  <view :style="getWrapperStyle(p)">
    <view class="clockin-header">
      <text class="clockin-title">{{ activityData?.activityName || '打卡活动' }}</text>
      <text v-if="checkedCount > 0" class="clockin-streak">已打卡{{ checkedCount }}天</text>
    </view>
    <view class="clockin-calendar">
      <view class="clockin-weekdays">
        <text v-for="day in weekdays" :key="day" class="clockin-weekday">{{ day }}</text>
      </view>
      <view class="clockin-days">
        <view v-for="(day, index) in calendarDays" :key="index" class="clockin-day" :class="{ 'clockin-day--checked': day.checked, 'clockin-day--today': day.isToday }">
          <text class="clockin-day__num">{{ day.label }}</text>
          <text v-if="day.checked" class="clockin-day__check">✓</text>
        </view>
      </view>
    </view>
    <view v-if="activityData?.state === 1 && activityData.id" class="clockin-action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="handleClockIn">
      <text class="clockin-action__btn">今日打卡</text>
    </view>
    <view v-if="!activityData && loaded" class="clockin-empty"><text>暂无打卡活动</text></view>
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { clockInApi, normalizeClockInRecords, type ClockInActivity, type ClockInRecord } from '@/services/api'
import { getWrapperStyle } from './composables'

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const activityData = ref<ClockInActivity | null>(null)
const records = ref<ClockInRecord[]>([])
const loaded = ref(false)
const weekdays = ['日', '一', '二', '三', '四', '五', '六']
const checkedCount = computed(() => records.value.filter(record => record.state === 1 || record.state === 2).length)

const calendarDays = computed(() => {
  const now = new Date()
  const year = now.getFullYear()
  const month = now.getMonth()
  const today = now.getDate()
  const daysInMonth = new Date(year, month + 1, 0).getDate()
  const firstDayOfWeek = new Date(year, month, 1).getDay()
  const checkedDates = new Set(records.value.map(record => record.clockDate?.slice(0, 10)).filter(Boolean))
  const days: Array<{ label: string | number; checked: boolean; isToday: boolean }> = []
  for (let i = 0; i < firstDayOfWeek; i += 1) days.push({ label: '', checked: false, isToday: false })
  for (let day = 1; day <= daysInMonth; day += 1) {
    const date = `${year}-${String(month + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`
    days.push({ label: day, checked: checkedDates.has(date), isToday: day === today })
  }
  return days
})

const loadData = async () => {
  const activityId = typeof p.value.activityId === 'string' ? p.value.activityId : ''
  if (!activityId) { loaded.value = true; return }
  try {
    activityData.value = await clockInApi.activityDetail(activityId)
    records.value = normalizeClockInRecords(await clockInApi.myRecords(activityId))
  } catch {
    activityData.value = null
    records.value = []
  } finally {
    loaded.value = true
  }
}

const handleClockIn = async () => {
  const activityId = activityData.value?.id
  if (!activityId) return
  try {
    await clockInApi.pay(activityId)
    Taro.showToast({ title: '打卡成功', icon: 'success' })
    await loadData()
  } catch {
    Taro.showToast({ title: '打卡失败', icon: 'none' })
  }
}

onMounted(loadData)
</script>

<style scoped>
.clockin-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 24rpx; }
.clockin-title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); }
.clockin-streak { font-size: var(--fs-24); color: var(--accent); }
.clockin-weekdays, .clockin-days { display: grid; grid-template-columns: repeat(7, 1fr); gap: 4rpx; }
.clockin-weekday { text-align: center; font-size: var(--fs-22); color: var(--text-tertiary); padding: 8rpx 0; }
.clockin-day { aspect-ratio: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; border-radius: 8rpx; background: var(--bg-primary); }
.clockin-day--checked { background: var(--accent-bg); }
.clockin-day--today { border: 2rpx solid var(--accent); }
.clockin-day__num { font-size: var(--fs-24); color: var(--text-secondary); }
.clockin-day__check { font-size: var(--fs-20); color: var(--accent); }
.clockin-action { margin-top: 24rpx; text-align: center; }
.clockin-action__btn { display: inline-block; padding: 16rpx 64rpx; background: var(--accent); color: #fff; font-size: var(--fs-28); border-radius: 40rpx; }
.clockin-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
