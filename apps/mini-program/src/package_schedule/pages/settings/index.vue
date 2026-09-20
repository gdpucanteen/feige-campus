<template>
  <view class="settings-page">
    <CustomNavBar :title="t('时间表设置')" show-back />

    <!-- 时间表名称 -->
    <view class="settings-page__section">
      <text class="settings-page__label">{{ t('时间表名称') }}</text>
      <input v-model="form.name" class="settings-page__input" :placeholder="t('请输入名称')" />
    </view>

    <!-- 快捷设置 -->
    <view class="settings-page__section-title">{{ t('快捷设置') }}</view>
    <view class="settings-page__section">
      <view class="settings-page__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="setLessonDuration">
        <text>{{ t('每节课上课时长') }}</text>
        <view class="settings-page__right">
          <text>{{ form.lessonDuration }}分钟</text>
          <text class="settings-page__arrow">›</text>
        </view>
      </view>
      <view class="settings-page__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="setBreakDuration">
        <text>{{ t('课间休息时长') }}</text>
        <view class="settings-page__right">
          <text>{{ form.breakDuration }}分钟</text>
          <text class="settings-page__arrow">›</text>
        </view>
      </view>
    </view>

    <!-- 学期起始（供课程表"回到本周"周次换算） -->
    <view class="settings-page__section">
      <picker mode="date" :value="semesterStartMonday" @change="(e: PickerEvent) => semesterStartMonday = e.detail.value">
        <view class="settings-page__item">
          <text>{{ t('学期开始日期（周一）') }}</text>
          <view class="settings-page__right">
            <text>{{ semesterStartMonday || t('请选择') }}</text>
            <text class="settings-page__arrow">›</text>
          </view>
        </view>
      </picker>
    </view>

    <!-- 各时段课程 -->
    <view v-for="slot in slots" :key="slot.key" class="settings-page__section">
      <view class="settings-page__slot-header">
        <text class="settings-page__slot-icon">{{ slot.icon }}</text>
        <text class="settings-page__slot-label">{{ slot.label }}课程节数</text>
        <view class="settings-page__counter">
          <view class="settings-page__counter-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="adjustCount(slot.key, -1)">－</view>
          <text class="settings-page__counter-num">{{ getPeriods(slot.key).length }}</text>
          <view class="settings-page__counter-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="adjustCount(slot.key, 1)">＋</view>
        </view>
      </view>
      <view v-for="(lesson, idx) in getPeriods(slot.key)" :key="lesson.period" class="settings-page__lesson t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="editLessonTime(slot.key, idx)">
        <text>第{{ lesson.period }}节课</text>
        <view class="settings-page__right">
          <text>{{ lesson.startTime }}-{{ lesson.endTime }}</text>
          <text class="settings-page__arrow">›</text>
        </view>
      </view>
    </view>

    <!-- 底部按钮 -->
    <view class="settings-page__bottom">
      <button class="settings-page__save-btn" @tap="handleSave">{{ t('保存并使用') }}</button>
    </view>

    <!-- 时间选择弹窗 -->
    <view v-if="timePickerVisible" class="settings-page__modal t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="timePickerVisible = false">
      <view class="settings-page__modal-content t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="settings-page__modal-title">{{ t('设置时间') }}</view>
        <view class="settings-page__modal-row">
          <text>{{ t('开始时间') }}</text>
          <picker mode="time" :value="editingLesson.startTime" @change="(e: PickerEvent) => editingLesson.startTime = e.detail.value">
            <view class="settings-page__time-picker">{{ editingLesson.startTime || t('选择时间') }}</view>
          </picker>
        </view>
        <view class="settings-page__modal-row">
          <text>{{ t('结束时间') }}</text>
          <picker mode="time" :value="editingLesson.endTime" @change="(e: PickerEvent) => editingLesson.endTime = e.detail.value">
            <view class="settings-page__time-picker">{{ editingLesson.endTime || t('选择时间') }}</view>
          </picker>
        </view>
        <view class="settings-page__modal-actions">
          <button @tap="timePickerVisible = false">{{ t('取消') }}</button>
          <button class="settings-page__modal-confirm" @tap="confirmTime">{{ t('确认') }}</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface PickerEvent {
  detail: { value: string }
}

const auth = useAuthStore()

const timePickerVisible = ref(false)
const editingKey = ref('')
const editingIndex = ref(-1)
const editingLesson = reactive({ startTime: '', endTime: '' })

const form = reactive({
  name: t('默认时间表'),
  lessonDuration: 45,
  breakDuration: 10,
})

const slots = [
  { key: 'morning', label: t('上午'), icon: '🌅' },
  { key: 'afternoon', label: t('下午'), icon: '☀️' },
  { key: 'evening', label: t('晚上'), icon: '🌙' },
]

const periodsMap = reactive<Record<string, Array<{ slot: string; period: number; startTime: string; endTime: string }>>>({
  morning: [
    { slot: 'morning', period: 1, startTime: '08:20', endTime: '09:05' },
    { slot: 'morning', period: 2, startTime: '09:10', endTime: '09:55' },
    { slot: 'morning', period: 3, startTime: '10:15', endTime: '11:00' },
    { slot: 'morning', period: 4, startTime: '11:05', endTime: '11:50' },
  ],
  afternoon: [
    { slot: 'afternoon', period: 5, startTime: '13:30', endTime: '14:15' },
    { slot: 'afternoon', period: 6, startTime: '14:20', endTime: '15:05' },
  ],
  evening: [
    { slot: 'evening', period: 7, startTime: '18:30', endTime: '19:15' },
    { slot: 'evening', period: 8, startTime: '19:20', endTime: '20:05' },
  ],
})

const getPeriods = (key: string) => periodsMap[key] || []

const adjustCount = (key: string, delta: number) => {
  const arr = periodsMap[key]
  if (delta > 0) {
    const last = arr[arr.length - 1]
    const [sh, sm] = last.endTime.split(':').map(Number)
    const startMin = sh * 60 + sm + form.breakDuration
    const endMin = startMin + form.lessonDuration
    // D31修复: 校验结束时间不超过24:00
    if (endMin >= 24 * 60) {
      Taro.showToast({ title:t('已超出当天时间范围'), icon: 'none' })
      return
    }
    arr.push({
      slot: key,
      period: last.period + 1,
      startTime: `${String(Math.floor(startMin / 60)).padStart(2, '0')}:${String(startMin % 60).padStart(2, '0')}`,
      endTime: `${String(Math.floor(endMin / 60)).padStart(2, '0')}:${String(endMin % 60).padStart(2, '0')}`,
    })
  } else {
    if (arr.length > 1) arr.pop()
  }
}

const editLessonTime = (key: string, idx: number) => {
  editingKey.value = key
  editingIndex.value = idx
  const lesson = periodsMap[key][idx]
  editingLesson.startTime = lesson.startTime
  editingLesson.endTime = lesson.endTime
  timePickerVisible.value = true
}

// D31修复: 校验时间合法性
const confirmTime = () => {
  if (!editingLesson.startTime || !editingLesson.endTime) {
    Taro.showToast({ title: t('请选择起止时间'), icon: 'none' })
    return
  }
  // 校验结束时间 > 开始时间
  const [sh, sm] = editingLesson.startTime.split(':').map(Number)
  const [eh, em] = editingLesson.endTime.split(':').map(Number)
  if (eh * 60 + em <= sh * 60 + sm) {
    Taro.showToast({ title: t('结束时间必须晚于开始时间'), icon: 'none' })
    return
  }
  if (editingKey.value && editingIndex.value >= 0) {
    periodsMap[editingKey.value][editingIndex.value].startTime = editingLesson.startTime
    periodsMap[editingKey.value][editingIndex.value].endTime = editingLesson.endTime
  }
  timePickerVisible.value = false
}

const setLessonDuration = () => {
  Taro.showActionSheet({
    itemList: ['40分钟', '45分钟', '50分钟', '60分钟'],
    success: (res) => {
      form.lessonDuration = [40, 45, 50, 60][res.tapIndex]
    }
  })
}

const setBreakDuration = () => {
  Taro.showActionSheet({
    itemList: ['5分钟', '10分钟', '15分钟', '20分钟'],
    success: (res) => {
      form.breakDuration = [5, 10, 15, 20][res.tapIndex]
    }
  })
}

const handleSave = async () => {
  if (!form.name) { Taro.showToast({ title: t('请输入名称'), icon: 'none' }); return }
  // BUG-6修复: 后端 /v1/common/admin/config/time_schedule 为 ADMIN 专属且要求 JSON body，
  // 普通用户保存必 403；且原先编辑的各节课时间(periodsMap)根本不在保存内容里。
  // 改为用户级本地存储持久化完整配置（含 periods 与学期起始周一），并在进入页面时回读。
  try {
    Taro.setStorageSync(storageKey(), JSON.stringify({
      ...form,
      semesterStartMonday: semesterStartMonday.value,
      periods: JSON.parse(JSON.stringify(periodsMap)),
    }))
    Taro.showToast({ title: t('保存成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('保存失败'), icon: 'none' })
  }
}

// ============ 用户级本地持久化 ============
const STORAGE_PREFIX = 'feige-time-schedule'
const storageKey = () => `${STORAGE_PREFIX}:${auth.user?.id || auth.schoolId || 'anon'}`

const semesterStartMonday = ref('')

const formatYmd = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`

/** 给定日期所在周的周一 */
const mondayOf = (d: Date) => {
  const day = d.getDay() === 0 ? 7 : d.getDay()
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() - (day - 1))
}

/** 学期起始周一默认值: 秋季学期(8-12月)取9月1日所在周一，春季学期(1-7月)取3月1日所在周一 */
const defaultSemesterStartMonday = (): string => {
  const now = new Date()
  const anchor = now.getMonth() >= 7 ? new Date(now.getFullYear(), 8, 1) : new Date(now.getFullYear(), 2, 1)
  return formatYmd(mondayOf(anchor))
}

onMounted(() => {
  try {
    const raw = Taro.getStorageSync(storageKey())
    if (!raw) {
      semesterStartMonday.value = defaultSemesterStartMonday()
      return
    }
    const saved = typeof raw === 'string' ? JSON.parse(raw) : raw
    if (saved?.name) form.name = saved.name
    if (typeof saved?.lessonDuration === 'number') form.lessonDuration = saved.lessonDuration
    if (typeof saved?.breakDuration === 'number') form.breakDuration = saved.breakDuration
    if (typeof saved?.semesterStartMonday === 'string' && saved.semesterStartMonday) {
      semesterStartMonday.value = saved.semesterStartMonday
    } else {
      semesterStartMonday.value = defaultSemesterStartMonday()
    }
    if (saved?.periods && typeof saved.periods === 'object') {
      for (const key of Object.keys(periodsMap)) {
        const list = saved.periods[key]
        if (Array.isArray(list) && list.length > 0) {
          periodsMap[key] = list.map((p: { slot?: string; period?: number; startTime?: string; endTime?: string }, i: number) => ({
            slot: p?.slot || key,
            period: typeof p?.period === 'number' ? p.period : i + 1,
            startTime: p?.startTime || '08:00',
            endTime: p?.endTime || '08:45',
          }))
        }
      }
    }
  } catch (e) {
    console.warn('读取时间表设置失败', e)
    semesterStartMonday.value = defaultSemesterStartMonday()
  }
})
</script>

<style lang="scss">
.settings-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 160rpx; }
.settings-page__section { background: var(--bg-card); border-radius: 16rpx; padding: 0 24rpx; margin: 16rpx; }
.settings-page__section-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-secondary); padding: 16rpx 24rpx 0; }
.settings-page__label { font-size: var(--fs-28); color: var(--text-primary); display: block; padding: 24rpx 0 8rpx; }
.settings-page__input { width: 100%; height: 72rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); box-sizing: border-box; margin-bottom: 24rpx; }
.settings-page__item { display: flex; justify-content: space-between; align-items: center; padding: 28rpx 0; border-bottom: 1rpx solid var(--separator); font-size: var(--fs-28); color: var(--text-primary); }
.settings-page__item:last-child { border: none; }
.settings-page__right { display: flex; align-items: center; gap: 8rpx; color: var(--text-tertiary); font-size: var(--fs-26); }
.settings-page__arrow { font-size: var(--fs-32); }
.settings-page__slot-header { display: flex; align-items: center; padding: 24rpx 0; }
.settings-page__slot-icon { font-size: var(--fs-36); margin-right: 12rpx; }
.settings-page__slot-label { flex: 1; font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }
.settings-page__counter { display: flex; align-items: center; gap: 16rpx; }
.settings-page__counter-btn { width: 56rpx; height: 56rpx; border-radius: 50%; background: var(--bg-primary); text-align: center; line-height: 56rpx; font-size: var(--fs-32); color: var(--accent); }
.settings-page__counter-num { font-size: var(--fs-30); font-weight: 600; min-width: 40rpx; text-align: center; }
.settings-page__lesson { display: flex; justify-content: space-between; align-items: center; padding: 24rpx 0; border-bottom: 1rpx solid var(--separator); font-size: var(--fs-26); color: var(--text-secondary); }
.settings-page__lesson:last-child { border: none; }
.settings-page__bottom { position: fixed; bottom: 0; left: 0; right: 0; padding: 24rpx; background: var(--bg-card); box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.settings-page__save-btn { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; }
.settings-page__modal { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5); display: flex; align-items: center; justify-content: center; z-index: 999; }
.settings-page__modal-content { width: 80%; background: var(--bg-card); border-radius: 24rpx; padding: 32rpx; }
.settings-page__modal-title { font-size: var(--fs-32); font-weight: 700; text-align: center; margin-bottom: 24rpx; }
.settings-page__modal-row { display: flex; justify-content: space-between; align-items: center; padding: 20rpx 0; }
.settings-page__time-picker { background: var(--bg-primary); padding: 12rpx 24rpx; border-radius: 12rpx; font-size: var(--fs-28); }
.settings-page__modal-actions { display: flex; gap: 16rpx; margin-top: 24rpx; }
.settings-page__modal-actions button { flex: 1; height: 72rpx; border-radius: 36rpx; font-size: var(--fs-28); }
.settings-page__modal-confirm { background: var(--accent); color: #fff; }
</style>
