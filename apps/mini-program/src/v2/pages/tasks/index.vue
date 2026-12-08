<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-tasks">
    <!-- 公共页头（FeigeTopbar）：与钱包 / 我的帖子 / 骑手收益同一套 88rpx 高 + 32rpx 居中标题 -->
    <FeigeTopbar :title="t('mini.tasks.title')" />
    <view class="v2-tasks__hero">
      <text class="v2-tasks__intro">{{ t('mini.tasks.intro') }}</text>
      <text v-if="today" class="v2-tasks__date">{{ today }}</text>
    </view>

    <FeigeSkeleton v-if="phase === 'loading'" />
    <FeigeErrorPhase
      v-else-if="phase === 'error'"
      :text="t('mini.tasks.loadFailed')"
      @retry="load"
    />
    <FeigeEmpty
      v-else-if="tasks.length === 0"
      icon="feige-i-check-green"
      :title="t('mini.tasks.emptyTitle')"
      :copy="t('mini.tasks.emptyCopy')"
    />
    <view v-else class="v2-tasks__list">
      <view v-for="task in tasks" :key="task.code" class="v2-tasks__card">
        <view class="v2-tasks__main">
          <text class="v2-tasks__name">{{ taskName(task.code) }}</text>
          <text class="v2-tasks__progress">
            {{ t('mini.tasks.progress', { current: task.progress, target: task.target }) }}
          </text>
          <view class="v2-tasks__bar">
            <view class="v2-tasks__bar-fill" :style="{ width: progressWidth(task) }" />
          </view>
        </view>
        <view class="v2-tasks__side">
          <text class="v2-tasks__reward">{{ t('mini.tasks.reward', { points: task.rewardPoints }) }}</text>
          <button
            v-if="task.claimed"
            class="v2-tasks__btn v2-tasks__btn--done"
            disabled
          >{{ t('mini.tasks.claimed') }}</button>
          <button
            v-else
            class="v2-tasks__btn"
            :class="{ 'v2-tasks__btn--primary': task.completed }"
            :disabled="!task.completed || busyCode !== ''"
            @tap="claim(task)"
          >{{ task.completed ? t('mini.tasks.claim') : t('mini.tasks.incomplete') }}</button>
        </view>
      </view>
    </view>

    <text class="v2-tasks__note">{{ t('mini.tasks.note') }}</text>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { onMounted, ref } from 'vue'
import { feigeToast } from '../../shared/toast'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeSkeleton from '../shared/FeigeSkeleton.vue'
import FeigeTopbar from '../shared/FeigeTopbar.vue'
import {
  claimGrowthTaskReward,
  getTodayGrowthTasks,
  type GrowthTaskItem,
} from '../../services/api/growth'
import { errorTextOf } from '../../pages/shared/page-utils'

const { t } = useMiniI18n()
usePageTitle('mini.tasks.title')

const phase = ref<'loading' | 'success' | 'error'>('loading')
const today = ref('')
const tasks = ref<GrowthTaskItem[]>([])
const busyCode = ref('')

const TASK_NAME_KEYS: Record<string, string> = {
  POST: 'mini.tasks.name.POST',
  COMMENT: 'mini.tasks.name.COMMENT',
  LIKE: 'mini.tasks.name.LIKE',
  SIGN_IN: 'mini.tasks.name.SIGN_IN',
  INVITE: 'mini.tasks.name.INVITE',
  TRADE: 'mini.tasks.name.TRADE',
}

function taskName(code: string): string {
  const key = TASK_NAME_KEYS[code]
  // 未登记任务码原样展示，不兜底成"成交"等固定业务标签，避免未来扩枚举时误标
  return key ? t(key) : code
}

function progressWidth(task: GrowthTaskItem): string {
  const ratio = task.target <= 0 ? 0 : Math.min(1, task.progress / task.target)
  return `${Math.round(ratio * 100)}%`
}

async function load(): Promise<void> {
  phase.value = 'loading'
  try {
    const view = await getTodayGrowthTasks()
    today.value = view.date
    tasks.value = view.tasks
    phase.value = 'success'
  } catch {
    phase.value = 'error'
  }
}

async function claim(task: GrowthTaskItem): Promise<void> {
  if (busyCode.value !== '' || task.claimed || !task.completed) return
  busyCode.value = task.code
  try {
    const result = await claimGrowthTaskReward(task.code)
    tasks.value = tasks.value.map((item) => item.code === task.code
      ? { ...item, claimed: true } : item)
    feigeToast(t('mini.tasks.claimSuccess', { points: result.rewardPoints }))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.tasks.claimFailed')))
  } finally {
    busyCode.value = ''
  }
}

onMounted(() => { void load() })

defineExpose({ phase, today, tasks, busyCode, load, claim, taskName, progressWidth })
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
</script>

<style scoped>
.v2-tasks { min-height: 100vh; min-height: 100dvh; padding: 0 28rpx calc(48rpx + env(safe-area-inset-bottom)); background: var(--feige-bg); box-sizing: border-box; }
.v2-tasks__hero { padding: 8rpx 4rpx 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
.v2-tasks__intro { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
.v2-tasks__date { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-tasks__list { display: flex; flex-direction: column; gap: 16rpx; }
.v2-tasks__card { padding: var(--feige-card-pad); border-radius: var(--feige-radius-md); background: var(--feige-surface); border: 1PX solid var(--feige-border-strong); display: flex; align-items: center; gap: 20rpx; }
.v2-tasks__main { flex: 1; display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
.v2-tasks__name { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-tasks__progress { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-tasks__bar { height: 8rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); overflow: hidden; }
.v2-tasks__bar-fill { height: 100%; border-radius: var(--feige-radius-full); background: var(--feige-primary); }
.v2-tasks__side { display: flex; flex-direction: column; align-items: flex-end; gap: 8rpx; }
.v2-tasks__reward { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
.v2-tasks__btn { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 76rpx; padding: 0 32rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); color: var(--feige-text-tertiary); text-align: center; }
/* 小程序原生 button 自带 ::after 半像素描边（rgba(0,0,0,.2) + scale(.5)），自定义圆角/底色上会多一圈灰环 */
.v2-tasks__btn::after { border: 0; }
.v2-tasks__btn--primary { color: var(--feige-primary-contrast); background: var(--feige-primary); }
.v2-tasks__btn--done { color: var(--feige-text-tertiary); background: var(--feige-surface-muted); }
.v2-tasks__note { display: block; margin-top: 24rpx; color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); text-align: center; line-height: 1.5; }
</style>
