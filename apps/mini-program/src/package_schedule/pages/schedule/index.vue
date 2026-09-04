<template>
  <view class="schedule-page">
    <CustomNavBar :title="t('课程表')" show-back />
    <!-- 学期/周次切换 -->
    <view class="schedule-page__header">
      <view class="schedule-page__week-switch">
        <text class="schedule-page__week-btn" @tap="changeWeek(-1)">‹</text>
        <text class="schedule-page__week-label">{{ t('第') }} {{ currentWeek }} {{ t('周') }}</text>
        <text class="schedule-page__week-btn" @tap="changeWeek(1)">›</text>
      </view>
      <text class="schedule-page__today" @tap="goToday">{{ t('回到本周') }}</text>
    </view>

    <!-- 课表网格 -->
    <view v-if="loading" class="schedule-page__loading">
      <Skeleton :loading="true" type="default" :count="6" />
    </view>
    <view v-else class="schedule-page__grid">
      <!-- 表头 -->
      <view class="schedule-page__grid-header">
        <view class="schedule-page__grid-cell schedule-page__grid-cell--time"></view>
        <view v-for="d in 7" :key="d" class="schedule-page__grid-cell schedule-page__grid-cell--day">
          <text class="schedule-page__day-name">{{ ['一','二','三','四','五','六','日'][d - 1] }}</text>
        </view>
      </view>
      <!-- 课程格子 -->
      <scroll-view scroll-y class="schedule-page__grid-body">
        <view v-for="section in 12" :key="section" class="schedule-page__grid-row">
          <view class="schedule-page__grid-cell schedule-page__grid-cell--time">
            <text class="schedule-page__section-num">{{ section }}</text>
          </view>
          <view v-for="d in 7" :key="d" class="schedule-page__grid-cell schedule-page__grid-cell--course"
            @tap="goCourseDetail(d, section)">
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
    <view class="schedule-page__fab" @tap="goAddCourse">
      <text style="font-size: 48rpx">➕</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useDidShow, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { operationApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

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

useDidShow(() => loadCourses())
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
const goToday = () => {
  // 计算当前是学期第几周（以9月1日为基准）
  const now = new Date()
  const sep1 = new Date(now.getFullYear(), 8, 1) // 9月1日
  const baseDate = now >= sep1 ? sep1 : new Date(now.getFullYear() - 1, 8, 1)
  const diffDays = Math.floor((now.getTime() - baseDate.getTime()) / 86400000)
  const week = Math.floor(diffDays / 7) + 1
  currentWeek.value = Math.max(1, Math.min(20, week))
}
const goCourseDetail = (day: number, section: number) => {
  const course = getCourse(day, section)
  if (course) {
    Taro.showModal({
      title: course.courseName,
      content: `教师: ${course.teacherName || t('未知')}\n教室: ${course.location || t('未知')}\n时间: 第${course.sectionStart}-${course.sectionEnd}节`,
      showCancel: true,
      cancelText: t('删除'),
      confirmText: t('关闭'),
      success: (res) => {
        if (!res.confirm && course.id) {
          Taro.showModal({
            title: t('确认删除'), content: `删除「${course.courseName}」？`,
            success: async (r) => {
              if (r.confirm) {
                try {
                  await operationApi.courseDelete(course.id)
                  Taro.showToast({ title: t('已删除'), icon: 'success' })
                  loadCourses()
                } catch { Taro.showToast({ title: t('删除失败'), icon: 'none' }) }
              }
            }
          })
        }
      }
    })
  }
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
  min-height: 100vh; background: #f5f5f5;
  &__header { display: flex; align-items: center; justify-content: space-between; padding: 16rpx 24rpx; background: #fff; }
  &__week-switch { display: flex; align-items: center; gap: 24rpx; }
  &__week-btn { font-size: 40rpx; color: #4f46e5; padding: 8rpx 16rpx; }
  &__week-label { font-size: 28rpx; font-weight: 600; color: #333; }
  &__today { font-size: 24rpx; color: #4f46e5; }
  &__loading { padding: 24rpx; }
  &__grid { background: #fff; margin: 16rpx; border-radius: 16rpx; overflow: hidden; }
  &__grid-header { display: flex; border-bottom: 1rpx solid #eee; }
  &__grid-row { display: flex; border-bottom: 1rpx solid #f9f9f9; }
  &__grid-cell { flex: 1; min-height: 100rpx; border-right: 1rpx solid #f5f5f5; display: flex; align-items: center; justify-content: center; }
  &__grid-cell--time { flex: 0 0 60rpx; min-height: 100rpx; }
  &__grid-cell--day { min-height: 70rpx; background: #fafafa; }
  &__day-name { font-size: 24rpx; color: #666; font-weight: 600; }
  &__section-num { font-size: 22rpx; color: #999; }
  &__grid-body { max-height: calc(100vh - 280rpx); }
  &__course { width: 100%; height: 100%; min-height: 100rpx; border-radius: 8rpx; display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 4rpx; box-sizing: border-box; }
  &__course-name { font-size: 20rpx; color: #fff; font-weight: 600; text-align: center; word-break: break-all; }
  &__course-room { font-size: 18rpx; color: rgba(255,255,255,0.8); margin-top: 4rpx; }
  &__fab { position: fixed; right: 32rpx; bottom: 64rpx; width: 100rpx; height: 100rpx; background: #4f46e5; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(79,70,229,0.4); z-index: 100; }
}
</style>
