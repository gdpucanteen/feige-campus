<template>
  <view :style="getWrapperStyle(p)">
    <view class="schedule-table">
      <view class="schedule-table__header">
        <text v-for="d in weekDays" :key="d" class="schedule-table__day-label">{{ d }}</text>
      </view>
      <view v-for="period in maxPeriods" :key="period" class="schedule-table__row">
        <text class="schedule-table__period">{{ period }}</text>
        <view
          v-for="(day, di) in 7"
          :key="di"
          class="schedule-table__cell"
          :class="{ 'schedule-table__cell--has-course': hasCourse(di + 1, period) }"
        >
          <text v-if="hasCourse(di + 1, period)" class="schedule-table__course">{{ getCourse(di + 1, period) }}</text>
          <text v-else-if="p.showEmpty" class="schedule-table__empty">-</text>
        </view>
      </view>
    </view>
    <view v-if="!schedule.length && loaded" class="schedule-empty">
      <text>暂无课程数据</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { operationApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { getWrapperStyle, toNumber } from './composables'

interface CourseItem {
  dayOfWeek?: number
  period?: number
  courseName?: string
  teacher?: string
  location?: string
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const schedule = ref<CourseItem[]>([])
const loaded = ref(false)
const auth = useAuthStore()

const weekDays = computed(() => {
  const start = toNumber(p.value.weekStart, 1)
  const names = start === 0 ? ['日', '一', '二', '三', '四', '五', '六'] : ['一', '二', '三', '四', '五', '六', '日']
  return names
})

const maxPeriods = computed(() => {
  const periods = schedule.value.map(c => c.period || 0)
  const max = Math.max(...periods, 0)
  return Array.from({ length: max }, (_, i) => i + 1)
})

const hasCourse = (day: number, period: number) => {
  const start = toNumber(p.value.weekStart, 1)
  const adjustedDay = start === 0 ? day : (day === 7 ? 0 : day)
  return schedule.value.some(c => c.dayOfWeek === adjustedDay && c.period === period)
}

const getCourse = (day: number, period: number): string => {
  const start = toNumber(p.value.weekStart, 1)
  const adjustedDay = start === 0 ? day : (day === 7 ? 0 : day)
  const course = schedule.value.find(c => c.dayOfWeek === adjustedDay && c.period === period)
  return course?.courseName || ''
}

onMounted(async () => {
  try {
    const res = await operationApi.courseList(auth.schoolId)
    schedule.value = ((res as CourseItem[]) || []).map((course) => ({
      ...course,
      dayOfWeek: course.dayOfWeek ?? (course as CourseItem & { weekDay?: number }).weekDay,
      period: course.period ?? (course as CourseItem & { sectionStart?: number }).sectionStart,
    }))
  } catch {
    schedule.value = []
  } finally {
    loaded.value = true
  }
})
</script>

<style scoped>
.schedule-table { overflow-x: auto; }
.schedule-table__header { display: grid; grid-template-columns: 60rpx repeat(7, 1fr); gap: 4rpx; margin-bottom: 8rpx; }
.schedule-table__day-label { text-align: center; font-size: var(--fs-22); color: var(--text-tertiary); padding: 8rpx 0; }
.schedule-table__row { display: grid; grid-template-columns: 60rpx repeat(7, 1fr); gap: 4rpx; margin-bottom: 4rpx; }
.schedule-table__period { text-align: center; font-size: var(--fs-22); color: var(--text-tertiary); line-height: 80rpx; }
.schedule-table__cell { min-height: 80rpx; background: var(--bg-primary); border-radius: 8rpx; display: flex; align-items: center; justify-content: center; padding: 4rpx; }
.schedule-table__cell--has-course { background: var(--accent-bg); }
.schedule-table__course { font-size: var(--fs-20); color: var(--accent); text-align: center; overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
.schedule-table__empty { font-size: var(--fs-22); color: var(--text-disabled); }
.schedule-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
