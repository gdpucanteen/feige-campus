<template>
  <view class="add-course-page">
    <CustomNavBar :title="t('添加课程')" show-back />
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
            <view v-for="c in courseColors" :key="c" class="add-course-page__color" :class="{ selected: form.courseColor === c }" :style="{ background: c }" @tap="form.courseColor = c" />
          </view>
        </view>
      </view>

      <!-- 时间安排 -->
      <view class="add-course-page__section">
        <view class="add-course-page__section-title">
          <text>{{ t('时间安排') }}</text>
          <text class="add-course-page__add-btn" @tap="addSchedule">+ 添加时间段</text>
        </view>
        <view v-if="schedules.length === 0" class="add-course-page__empty-schedule">{{ t('暂无时间安排，请点击上方按钮添加') }}</view>
        <view v-for="(s, i) in schedules" :key="i" class="add-course-page__schedule">
          <view class="add-course-page__schedule-header">
            <text class="add-course-page__schedule-title">时间段 {{ i + 1 }}</text>
            <text class="add-course-page__schedule-del" @tap="schedules.splice(i, 1)">{{ t('删除') }}</text>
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

      <button class="add-course-page__submit" :loading="submitting" @tap="handleSubmit">{{ t('添加') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro from '@tarojs/taro'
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
// BUG-27修复: 移除"编辑模式"分支 — 后端无 course/update 端点，原编辑分支复用 courseAdd
// 只会新建重复课程；且仓库内无任何入口传 id 进入编辑态，属潜伏缺陷，直接移除。
const courseColors = ['#6C5CE7', '#00B894', '#0984E3', '#E17055', '#D63031', '#FDCB6E', '#A29BFE', '#55EFC4']
const weekDays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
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
    // P1-6: 提交前冲突检测 — 同一天同节次（且周次重叠）已有课程时弹确认，允许强制添加；
    // 课程列表拉取失败时降级为跳过检测直接提交（不阻塞添加主流程）。
    try {
      const existing = (await operationApi.courseList(auth.schoolId)) as ExistingCourse[]
      const conflicts = findConflicts(existing || [], schedules)
      if (conflicts.length > 0) {
        const detail = conflicts.slice(0, 5).map(describeConflict).join('\n')
        const more = conflicts.length > 5 ? `\n${t('等共')} ${conflicts.length} ${t('处冲突')}` : ''
        const confirmed = await new Promise<boolean>((resolve) => {
          Taro.showModal({
            title: t('检测到时间冲突'),
            content: `${detail}${more}`,
            confirmText: t('仍要添加'),
            cancelText: t('取消'),
            success: (res) => resolve(!!res.confirm),
            fail: () => resolve(false),
          })
        })
        if (!confirmed) return
      }
    } catch { /* 冲突检测降级跳过 */ }

    const dayMap = [1, 2, 3, 4, 5, 6, 7]
    for (const s of schedules) {
      await operationApi.courseAdd({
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
    }
    Taro.showToast({ title: t('添加成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('添加失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.add-course-page { min-height: 100vh; background: #f5f5f5; }
.add-course-page__form { padding: 16rpx; }
.add-course-page__section { background: #fff; border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
.add-course-page__section-title { font-size: 30rpx; font-weight: 700; color: #333; margin-bottom: 20rpx; display: flex; justify-content: space-between; align-items: center; }
.add-course-page__add-btn { font-size: 26rpx; color: #4f46e5; font-weight: 400; }
.add-course-page__item { margin-bottom: 20rpx; }
.add-course-page__label { font-size: 26rpx; color: #666; display: block; margin-bottom: 8rpx; }
.add-course-page__req { color: #ff4d4f; }
.add-course-page__input { width: 100%; height: 72rpx; background: #f5f5f5; border-radius: 12rpx; padding: 0 24rpx; font-size: 28rpx; box-sizing: border-box; }
.add-course-page__colors { display: flex; flex-wrap: wrap; gap: 16rpx; }
.add-course-page__color { width: 64rpx; height: 64rpx; border-radius: 50%; border: 4rpx solid transparent; }
.add-course-page__color.selected { border-color: #333; transform: scale(1.1); }
.add-course-page__empty-schedule { text-align: center; padding: 40rpx; color: #999; font-size: 26rpx; }
.add-course-page__schedule { background: #f9f9f9; border-radius: 12rpx; padding: 20rpx; margin-bottom: 16rpx; }
.add-course-page__schedule-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16rpx; }
.add-course-page__schedule-title { font-size: 28rpx; font-weight: 600; }
.add-course-page__schedule-del { font-size: 24rpx; color: #ff4d4f; }
.add-course-page__schedule-row { display: flex; gap: 24rpx; margin-bottom: 12rpx; }
.add-course-page__schedule-col { flex: 1; }
.add-course-page__picker { height: 64rpx; line-height: 64rpx; background: #fff; border-radius: 8rpx; padding: 0 16rpx; font-size: 26rpx; }
.add-course-page__periods { display: flex; align-items: center; gap: 12rpx; }
.add-course-page__period-sep { font-size: 24rpx; color: #999; }
.add-course-page__input-mini { width: 80rpx; height: 64rpx; background: #fff; border-radius: 8rpx; text-align: center; font-size: 26rpx; }
.add-course-page__submit { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; margin-top: 16rpx; }
</style>
