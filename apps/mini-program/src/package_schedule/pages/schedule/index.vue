<template>
  <view class="schedule-page">
    <CustomNavBar :title="t('课程表')" show-back />
    <!-- 学期/周次切换 -->
    <view class="schedule-page__header">
      <view class="schedule-page__week-switch">
        <text class="schedule-page__week-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="changeWeek(-1)">‹</text>
        <text class="schedule-page__week-label">{{ t('第') }} {{ currentWeek }} {{ t('周') }}</text>
        <text class="schedule-page__week-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="changeWeek(1)">›</text>
      </view>
      <text class="schedule-page__today t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goToday">{{ t('回到本周') }}</text>
    </view>

    <!-- 课表网格 -->
    <view v-if="loading" class="schedule-page__loading">
      <Skeleton :loading="true" type="default" :count="6" />
    </view>
    <view v-else class="schedule-page__grid">
      <!-- 表头（P1-4: 今日列高亮） -->
      <view class="schedule-page__grid-header">
        <view class="schedule-page__grid-cell schedule-page__grid-cell--time"></view>
        <view
          v-for="d in 7"
          :key="d"
          :class="['schedule-page__grid-cell', 'schedule-page__grid-cell--day', { 'schedule-page__grid-cell--day-today': isTodayCol(d) }]"
        >
          <view class="schedule-page__day-wrap">
            <text class="schedule-page__day-name">{{ ['一','二','三','四','五','六','日'][d - 1] }}</text>
            <text v-if="isTodayCol(d)" class="schedule-page__day-today-mark">{{ t('今') }}</text>
          </view>
        </view>
      </view>
      <!-- 课程格子（P1-4: 今日列浅色底 + 当前节次时间格高亮） -->
      <scroll-view scroll-y class="schedule-page__grid-body">
        <view v-for="section in 12" :key="section" class="schedule-page__grid-row">
          <view
            :class="['schedule-page__grid-cell', 'schedule-page__grid-cell--time', { 'schedule-page__grid-cell--now': isCurrentPeriod(section) }]"
          >
            <text :class="['schedule-page__section-num', { 'schedule-page__section-num--now': isCurrentPeriod(section) }]">{{ section }}</text>
          </view>
          <view
            v-for="d in 7"
            :key="d"
            :class="['schedule-page__grid-cell', 'schedule-page__grid-cell--course', { 'schedule-page__grid-cell--today': isTodayCol(d) }]"
            class="t-press"
            hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goCourseDetail(d, section)" @longpress="onCourseActions(d, section)">
            <view v-if="getCourse(d, section)" class="schedule-page__course"
              :style="{ background: getCourse(d, section)?.color || '#4f46e5' }">
              <text class="schedule-page__course-name">{{ getCourse(d, section)?.courseName }}</text>
              <text class="schedule-page__course-room">{{ getCourse(d, section)?.location }}</text>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 添加课程 FAB -->
    <view class="schedule-page__fab t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goAddCourse">
      <view class="medal medal--xs"><view class="fi fi--md fi-plus" /></view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from 'vue'
import Taro, { useDidShow, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { operationApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { findCurrentPeriod, nowMinutesOf, parsePeriods, todayWeekDay, type PeriodTime } from './today-info'

const { t } = useI18n()
/** 课程数据（对齐后端 CourseTable 实体字段） */
interface Course {
  id: string
  courseName: string
  courseCode?: string
  teacherName?: string
  credits?: number
  courseType?: string
  courseColor?: string
  remark?: string
  weekDay: number
  sectionStart: number
  sectionEnd: number
  startWeek?: number
  endWeek?: number
  location?: string
  color?: string
}

const auth = useAuthStore()
const loading = ref(true)
const courses = ref<Course[]>([])
const currentWeek = ref(1)

const colors = ['#4f46e5', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#06b6d4', '#ec4899']
const colorMap = new Map<string, string>()
let colorIdx = 0

const loadCourses = async () => {
  loading.value = true
  try {
    const res = (await operationApi.courseList(auth.schoolId)) as Course[]
    courses.value = (res || []).map((c) => {
      if (!colorMap.has(c.courseName)) {
        colorMap.set(c.courseName, colors[colorIdx % colors.length])
        colorIdx++
      }
      // 优先使用后端分配的颜色(courseColor)，其次本地分配
      return { ...c, color: c.courseColor || colorMap.get(c.courseName) }
    })
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
    Taro.stopPullDownRefresh()
  }
}

usePullDownRefresh(() => loadCourses())

const getCourse = (day: number, section: number) => {
  return courses.value.find(c =>
    c.weekDay === day &&
    c.sectionStart <= section &&
    c.sectionEnd >= section &&
    (c.startWeek === null || c.startWeek === undefined || c.startWeek <= currentWeek.value) &&
    (c.endWeek === null || c.endWeek === undefined || c.endWeek >= currentWeek.value)
  )
}

const changeWeek = (delta: number) => {
  const w = currentWeek.value + delta
  if (w >= 1 && w <= 20) currentWeek.value = w
}

// ============ BUG-26修复: 周次锚点 ============
// 原实现以 9/1 为基准 floor(diffDays/7)+1：周界锚定在 9/1 的星期几导致偏移，
// 春季学期还会用上一年 9/1 推算出 39+ 周被钳到 20；且打开页面不定位当前周。
// 现按"设置页保存的学期起始周一"计算: week = floor((本周一 - 学期起始周一)/7) + 1
const mondayOf = (d: Date) => {
  const day = d.getDay() === 0 ? 7 : d.getDay()
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() - (day - 1))
}
const defaultSemesterStartMonday = (): Date => {
  const now = new Date()
  // 秋季学期(8-12月)取9月1日所在周一，春季学期(1-7月)取3月1日所在周一
  const anchor = now.getMonth() >= 7 ? new Date(now.getFullYear(), 8, 1) : new Date(now.getFullYear(), 2, 1)
  return mondayOf(anchor)
}
const semesterStartMonday = (): Date => {
  try {
    const raw = Taro.getStorageSync(`feige-time-schedule:${auth.user?.id || auth.schoolId || 'anon'}`)
    if (raw) {
      const saved = typeof raw === 'string' ? JSON.parse(raw) : raw
      if (typeof saved?.semesterStartMonday === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(saved.semesterStartMonday)) {
        const [y, m, d] = saved.semesterStartMonday.split('-').map(Number)
        return mondayOf(new Date(y, m - 1, d))
      }
    }
  } catch { /* 读取失败走默认 */ }
  return defaultSemesterStartMonday()
}
const computeCurrentWeek = (): number => {
  const now = new Date()
  const start = semesterStartMonday()
  const diffDays = Math.floor(
    (mondayOf(now).getTime() - start.getTime()) / 86400000
  )
  // 学期开始前按第 1 周；超出一学期(20周)钳到 20
  return Math.max(1, Math.min(20, Math.floor(diffDays / 7) + 1))
}
const goToday = () => {
  currentWeek.value = computeCurrentWeek()
}

// ============ P1-4: 今日列 + 当前节次高亮 ============
// 节次时间读设置页（settings）保存的 periods（feige-time-schedule:<uid>，与上方
// semesterStartMonday 同一存储）；无配置回退默认 8 节。仅当浏览的是本周时高亮。
const todayWeekDayNum = ref(todayWeekDay())
const periods = ref<PeriodTime[]>([])
const currentPeriod = ref<number | null>(null)
const isCurrentWeekView = computed(() => currentWeek.value === computeCurrentWeek())

const loadPeriodsFromStorage = () => {
  try {
    const raw = Taro.getStorageSync(`feige-time-schedule:${auth.user?.id || auth.schoolId || 'anon'}`)
    periods.value = parsePeriods(raw)
  } catch {
    periods.value = parsePeriods(null)
  }
}
const refreshTodayInfo = () => {
  todayWeekDayNum.value = todayWeekDay()
  currentPeriod.value = findCurrentPeriod(periods.value, nowMinutesOf())
}
const isTodayCol = (d: number) => isCurrentWeekView.value && d === todayWeekDayNum.value
const isCurrentPeriod = (section: number) =>
  isCurrentWeekView.value && currentPeriod.value !== null && currentPeriod.value === section

let todayTimer: ReturnType<typeof setInterval> | null = null
onMounted(() => {
  loadPeriodsFromStorage()
  refreshTodayInfo()
  // 跨节次边界自动刷新高亮
  todayTimer = setInterval(refreshTodayInfo, 60000)
})
onUnmounted(() => {
  if (todayTimer) clearInterval(todayTimer)
})

useDidShow(() => {
  // BUG-26修复: 每次进入页面定位到当前周（原实现 currentWeek 恒为 1）
  currentWeek.value = computeCurrentWeek()
  // P1-4: 回到页面时重读设置（可能刚改过节次时间/学期起始）并刷新今日信息
  loadPeriodsFromStorage()
  refreshTodayInfo()
  loadCourses()
})
usePullDownRefresh(() => loadCourses())
// ============ P1-7: 课程块点击/长按操作 ============
// 原实现把"删除"藏在 showModal 的 cancel 按钮（cancelText=删除），交互反直觉且无编辑入口。
// 现在: 点击 → 详情（confirm=编辑）；长按 → ActionSheet 编辑/删除（删除需二次确认）。
const goCourseDetail = (day: number, section: number) => {
  const course = getCourse(day, section)
  if (!course) return
  Taro.showModal({
    title: course.courseName,
    content: `教师: ${course.teacherName || t('未知')}\n教室: ${course.location || t('未知')}\n时间: 第${course.sectionStart}-${course.sectionEnd}节`,
    showCancel: true,
    cancelText: t('关闭'),
    confirmText: t('编辑'),
    success: (res) => {
      if (res.confirm && course.id) goEditCourse(course.id)
    },
  })
}

const goEditCourse = (courseId: string) => {
  Taro.navigateTo({ url: `/package_schedule/pages/add/index?id=${courseId}` })
}

const deleteCourse = (course: Course) => {
  Taro.showModal({
    title: t('确认删除'),
    content: `删除「${course.courseName}」？`,
    success: async (r) => {
      if (r.confirm && course.id) {
        try {
          await operationApi.courseDelete(course.id)
          Taro.showToast({ title: t('已删除'), icon: 'success' })
          loadCourses()
        } catch { Taro.showToast({ title: t('删除失败'), icon: 'none' }) }
      }
    },
  })
}

const onCourseActions = (day: number, section: number) => {
  const course = getCourse(day, section)
  if (!course) return
  Taro.showActionSheet({
    itemList: [t('编辑课程'), t('删除课程')],
    success: (res) => {
      if (res.tapIndex === 0 && course.id) goEditCourse(course.id)
      else if (res.tapIndex === 1) deleteCourse(course)
    },
  })
}
const goAddCourse = () => {
  Taro.showActionSheet({
    itemList: ['教务系统导入', '手动添加课程'],
    success: (res) => {
      if (res.tapIndex === 0) {
        Taro.navigateTo({ url: '/package_schedule/pages/edu-system/index' })
      } else if (res.tapIndex === 1) {
        Taro.navigateTo({ url: '/package_schedule/pages/add/index' })
      }
    }
  })
}
</script>

<style lang="scss">
.schedule-page {
  min-height: 100vh; background: var(--bg-primary);
  &__header { display: flex; align-items: center; justify-content: space-between; padding: 16rpx 24rpx; background: var(--bg-card); }
  &__week-switch { display: flex; align-items: center; gap: 24rpx; }
  &__week-btn { font-size: var(--fs-40); color: var(--accent); padding: 8rpx 16rpx; }
  &__week-label { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }
  &__today { font-size: var(--fs-24); color: var(--accent); }
  &__loading { padding: 24rpx; }
  &__grid { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; overflow: hidden; }
  &__grid-header { display: flex; border-bottom: 1rpx solid var(--separator); }
  &__grid-row { display: flex; border-bottom: 1rpx solid #f9f9f9; }
  &__grid-cell { flex: 1; min-height: 100rpx; border-right: 1rpx solid var(--separator); display: flex; align-items: center; justify-content: center; }
  &__grid-cell--time { flex: 0 0 60rpx; min-height: 100rpx; }
  &__grid-cell--day { min-height: 70rpx; background: var(--bg-primary); }
  &__grid-cell--day-today { background: var(--accent-bg); }
  &__day-wrap { display: flex; flex-direction: column; align-items: center; padding: 8rpx 0; }
  &__day-today-mark { margin-top: 4rpx; width: 30rpx; height: 30rpx; line-height: 30rpx; text-align: center; font-size: var(--fs-18); color: #fff; background: var(--accent); border-radius: 50%; }
  &__grid-cell--today { background: var(--bg-primary); }
  &__grid-cell--now { background: var(--accent-bg); }
  &__section-num--now { color: var(--accent); font-weight: 700; }
  &__day-name { font-size: var(--fs-24); color: var(--text-secondary); font-weight: 600; }
  &__section-num { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__grid-body { max-height: calc(100vh - 280rpx); }
  &__course { width: 100%; height: 100%; min-height: 100rpx; border-radius: 8rpx; display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 4rpx; box-sizing: border-box; }
  &__course-name { font-size: var(--fs-20); color: #fff; font-weight: 600; text-align: center; word-break: break-all; }
  &__course-room { font-size: var(--fs-18); color: rgba(255,255,255,0.8); margin-top: 4rpx; }
  &__fab { position: fixed; right: 32rpx; bottom: 64rpx; width: 100rpx; height: 100rpx; background: var(--accent); border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: var(--shadow-fab); z-index: 100; }
}
</style>
