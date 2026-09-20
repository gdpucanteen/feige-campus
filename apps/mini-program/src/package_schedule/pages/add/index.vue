<template>
  <view class="add-course-page">
    <CustomNavBar :title="editId ? t('编辑课程') : t('添加课程')" show-back />
    <view class="add-course-page__form">
      <!-- 课程信息 -->
      <view class="add-course-page__section">
        <view class="add-course-page__section-title">{{ t('课程信息') }}</view>
        <view class="add-course-page__item">
          <text class="add-course-page__label">{{ t('课程名称') }}<text class="add-course-page__req">*</text></text>
          <input v-model="form.courseName" class="add-course-page__input" :placeholder="t('请输入课程名称')" maxlength="50" />
        </view>
        <view class="add-course-page__item">
          <text class="add-course-page__label">{{ t('任课老师') }}</text>
          <input v-model="form.teacherName" class="add-course-page__input" :placeholder="t('请输入任课老师')" />
        </view>
        <view class="add-course-page__item">
          <text class="add-course-page__label">{{ t('上课地点') }}</text>
          <input v-model="form.classroom" class="add-course-page__input" :placeholder="t('请输入上课地点')" />
        </view>
        <view class="add-course-page__item">
          <text class="add-course-page__label">{{ t('课程颜色') }}</text>
          <view class="add-course-page__colors">
            <view v-for="c in courseColors" :key="c" class="add-course-page__color t-press" :class="{ selected: form.courseColor === c }" :style="{ background: c }" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="form.courseColor = c" />
          </view>
        </view>
      </view>

      <!-- 时间安排 -->
      <view class="add-course-page__section">
        <view class="add-course-page__section-title">
          <text>{{ t('时间安排') }}</text>
          <text class="add-course-page__add-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="addSchedule">+ 添加时间段</text>
        </view>
        <view v-if="schedules.length === 0" class="add-course-page__empty-schedule">{{ t('暂无时间安排，请点击上方按钮添加') }}</view>
        <view v-for="(s, i) in schedules" :key="i" class="add-course-page__schedule">
          <view class="add-course-page__schedule-header">
            <text class="add-course-page__schedule-title">时间段 {{ i + 1 }}</text>
            <text class="add-course-page__schedule-del t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="schedules.splice(i, 1)">{{ t('删除') }}</text>
          </view>
          <view class="add-course-page__schedule-row">
            <view class="add-course-page__schedule-col">
              <text class="add-course-page__label">{{ t('星期') }}<text class="add-course-page__req">*</text></text>
              <picker :value="s.dayIndex" :range="weekDays" @change="(e: PickerChangeDetail) => s.dayIndex = e.detail.value">
                <view class="add-course-page__picker">{{ weekDays[s.dayIndex] || t('请选择') }}</view>
              </picker>
            </view>
            <view class="add-course-page__schedule-col">
              <text class="add-course-page__label">{{ t('节次') }}</text>
              <view class="add-course-page__periods">
                <picker :value="(s.startPeriod || 1) - 1" :range="periodOptions" @change="(e: PickerChangeDetail) => s.startPeriod = e.detail.value + 1">
                  <view class="add-course-page__picker">第{{ s.startPeriod || 1 }}节</view>
                </picker>
                <text class="add-course-page__period-sep">~</text>
                <picker :value="(s.endPeriod || 1) - 1" :range="periodOptions" @change="(e: PickerChangeDetail) => s.endPeriod = e.detail.value + 1">
                  <view class="add-course-page__picker">第{{ s.endPeriod || 1 }}节</view>
                </picker>
              </view>
            </view>
          </view>
          <view class="add-course-page__schedule-row">
            <view class="add-course-page__schedule-col">
              <text class="add-course-page__label">{{ t('起止周') }}</text>
              <view class="add-course-page__periods">
                <input v-model="s.startWeek" class="add-course-page__input-mini" type="number" :placeholder="t('起')" />
                <text class="add-course-page__period-sep">~</text>
                <input v-model="s.endWeek" class="add-course-page__input-mini" type="number" :placeholder="t('止')" />
              </view>
            </view>
          </view>
        </view>
      </view>

      <button class="add-course-page__submit" :loading="submitting" @tap="handleSubmit">{{ editId ? t('保存') : t('添加') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { operationApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { describeConflict, findConflicts, type ExistingCourse } from './conflict'

const { t } = useI18n()
interface PickerChangeDetail {
  detail: { value: number }
}

const auth = useAuthStore()
const submitting = ref(false)
// P1-7: 编辑模式 — 通过 ?id= 进入，回填表单后走 PUT course/{id}（后端归属校验）。
// BUG-27 曾移除假编辑分支（复用 add 只会建重复课程）；现后端已有 PUT 端点，编辑为真更新。
const editId = ref('')
const courseColors = ['#6C5CE7', '#00B894', '#0984E3', '#E17055', '#D63031', '#FDCB6E', '#A29BFE', '#55EFC4']
const weekDays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const dayMap = [1, 2, 3, 4, 5, 6, 7]
const periodOptions = Array.from({ length: 12 }, (_, i) => `第${i + 1}节`)

const form = reactive({
  courseName: '',
  teacherName: '',
  classroom: '',
  courseColor: courseColors[0],
})

const schedules = reactive<Array<{
  dayIndex: number; startPeriod: number; endPeriod: number; startWeek: string; endWeek: string
}>>([])

const addSchedule = () => {
  schedules.push({ dayIndex: 0, startPeriod: 1, endPeriod: 2, startWeek: '1', endWeek: '16' })
}

// P1-7: 编辑回填 — 课程列表是数据源（与课表页同接口），按 id 定位后映射回表单结构
useLoad((options?: Record<string, unknown>) => {
  const id = typeof options?.id === 'string' ? options.id : ''
  if (!id) return
  editId.value = id
  ;(async () => {
    try {
      const list = (await operationApi.courseList(auth.schoolId)) as ExistingCourse[]
      const course = (list || []).find((c) => (c as { id?: string }).id === id)
      if (!course) {
        Taro.showToast({ title: t('课程不存在'), icon: 'none' })
        return
      }
      form.courseName = course.courseName || ''
      form.teacherName = course.teacherName || ''
      form.classroom = course.location || ''
      if (course.courseColor) form.courseColor = course.courseColor
      schedules.push({
        dayIndex: Math.max(0, (course.weekDay || 1) - 1),
        startPeriod: course.sectionStart || 1,
        endPeriod: course.sectionEnd || course.sectionStart || 1,
        startWeek: String(course.startWeek ?? 1),
        endWeek: String(course.endWeek ?? 16),
      })
    } catch {
      Taro.showToast({ title: t('加载失败'), icon: 'none' })
    }
  })()
})

/** 表单+时间段 → 后端契约字段（add/update 共用） */
const toCourseParams = (s: { dayIndex: number; startPeriod: number; endPeriod: number; startWeek: string; endWeek: string }) => ({
  courseName: form.courseName,
  // BUG-4修复: 后端 CourseTableCreateDTO 字段为 teacherName（原先发 teacher 被丢弃，教师名静默丢失）
  teacherName: form.teacherName,
  location: form.classroom,
  courseColor: form.courseColor,
  weekDay: dayMap[s.dayIndex],
  sectionStart: s.startPeriod,
  sectionEnd: s.endPeriod,
  startWeek: parseInt(s.startWeek) || 1,
  endWeek: parseInt(s.endWeek) || 16,
  schoolId: auth.schoolId,
})

const handleSubmit = async () => {
  if (!form.courseName) { Taro.showToast({ title: t('请输入课程名称'), icon: 'none' }); return }
  if (schedules.length === 0) { Taro.showToast({ title: t('请添加至少一个时间段'), icon: 'none' }); return }
  // V5-R2-F14修复: 提交前校验周次区间 — startWeek>endWeek 直接拒绝（与 conflict.ts 判定口径
  // 一致，不再让倒置区间脏数据入库；缺省/非法输入按默认周次处理不在此拦截）
  for (const s of schedules) {
    const sw = parseInt(s.startWeek)
    const ew = parseInt(s.endWeek)
    if (Number.isFinite(sw) && Number.isFinite(ew) && sw > ew) {
      Taro.showToast({ title: t('开始周不能晚于结束周'), icon: 'none' })
      return
    }
  }

  submitting.value = true
  try {
    // P1-6: 提交前冲突检测 — 同一天同节次（且周次重叠）已有课程时弹确认，允许强制保存；
    // 课程列表拉取失败时降级为跳过检测直接提交（不阻塞主流程）。
    // P1-7: 编辑模式排除自身（excludeCourseId），否则与自己的旧时间段必然"冲突"。
    try {
      const existing = (await operationApi.courseList(auth.schoolId)) as ExistingCourse[]
      const conflicts = findConflicts(existing || [], schedules, dayMap, editId.value || undefined)
      if (conflicts.length > 0) {
        const detail = conflicts.slice(0, 5).map(describeConflict).join('\n')
        const more = conflicts.length > 5 ? `\n${t('等共')} ${conflicts.length} ${t('处冲突')}` : ''
        const confirmed = await new Promise<boolean>((resolve) => {
          Taro.showModal({
            title: t('检测到时间冲突'),
            content: `${detail}${more}`,
            confirmText: t('仍要保存'),
            cancelText: t('取消'),
            success: (res) => resolve(!!res.confirm),
            fail: () => resolve(false),
          })
        })
        if (!confirmed) return
      }
    } catch { /* 冲突检测降级跳过 */ }

    // P1-7: 编辑模式 — 第一个时间段 PUT 更新本行；多余时间段与添加页同语义落为同课程新行
    if (editId.value) {
      const [first, ...rest] = schedules
      await operationApi.courseUpdate(editId.value, toCourseParams(first))
      for (const s of rest) {
        await operationApi.courseAdd(toCourseParams(s))
      }
    } else {
      for (const s of schedules) {
        await operationApi.courseAdd(toCourseParams(s))
      }
    }
    Taro.showToast({ title: editId.value ? t('已保存') : t('添加成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('保存失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.add-course-page { min-height: 100vh; background: var(--bg-primary); }
.add-course-page__form { padding: 16rpx; }
.add-course-page__section { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
.add-course-page__section-title { font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); margin-bottom: 20rpx; display: flex; justify-content: space-between; align-items: center; }
.add-course-page__add-btn { font-size: var(--fs-26); color: var(--accent); font-weight: 400; }
.add-course-page__item { margin-bottom: 20rpx; }
.add-course-page__label { font-size: var(--fs-26); color: var(--text-secondary); display: block; margin-bottom: 8rpx; }
.add-course-page__req { color: var(--danger); }
.add-course-page__input { width: 100%; height: 72rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); box-sizing: border-box; }
.add-course-page__colors { display: flex; flex-wrap: wrap; gap: 16rpx; }
.add-course-page__color { width: 64rpx; height: 64rpx; border-radius: 50%; border: 4rpx solid transparent; }
.add-course-page__color.selected { border-color: var(--text-primary); transform: scale(1.1); }
.add-course-page__empty-schedule { text-align: center; padding: 40rpx; color: var(--text-tertiary); font-size: var(--fs-26); }
.add-course-page__schedule { background: var(--bg-primary); border-radius: 12rpx; padding: 20rpx; margin-bottom: 16rpx; }
.add-course-page__schedule-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16rpx; }
.add-course-page__schedule-title { font-size: var(--fs-28); font-weight: 600; }
.add-course-page__schedule-del { font-size: var(--fs-24); color: var(--danger); }
.add-course-page__schedule-row { display: flex; gap: 24rpx; margin-bottom: 12rpx; }
.add-course-page__schedule-col { flex: 1; }
.add-course-page__picker { height: 64rpx; line-height: 64rpx; background: var(--bg-card); border-radius: 8rpx; padding: 0 16rpx; font-size: var(--fs-26); }
.add-course-page__periods { display: flex; align-items: center; gap: 12rpx; }
.add-course-page__period-sep { font-size: var(--fs-24); color: var(--text-tertiary); }
.add-course-page__input-mini { width: 80rpx; height: 64rpx; background: var(--bg-card); border-radius: 8rpx; text-align: center; font-size: var(--fs-26); }
.add-course-page__submit { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; margin-top: 16rpx; }
</style>
