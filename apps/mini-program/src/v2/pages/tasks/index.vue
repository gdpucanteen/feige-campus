<template>
  <view class="v2-tasks">
    <view class="v2-tasks__hero">
      <text class="v2-tasks__title">{{ t('mini.tasks.title') }}</text>
      <text class="v2-tasks__intro">{{ t('mini.tasks.intro') }}</text>
      <text v-if="today" class="v2-tasks__date">{{ today }}</text>
    </view>

    <view v-if="phase === 'loading'" class="v2-tasks__phase">{{ t('mini.common.loading') }}</view>
    <view v-else-if="phase === 'error'" class="v2-tasks__phase" @tap="load">
      {{ t('mini.tasks.loadFailed') }} · {{ t('mini.common.retry') }}
    </view>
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
import { onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useMiniI18n } from '../../i18n'
import {
  claimGrowthTaskReward,
  getTodayGrowthTasks,
  type GrowthTaskItem,
} from '../../services/api/growth'
import { errorTextOf } from '../../pages/shared/page-utils'

const { t } = useMiniI18n()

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
  return t(TASK_NAME_KEYS[code] ?? 'mini.tasks.name.TRADE')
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
    Taro.showToast({ title: t('mini.tasks.claimSuccess', { points: result.rewardPoints }), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.tasks.claimFailed')), icon: 'none' })
  } finally {
    busyCode.value = ''
  }
}

onMounted(() => { void load() })

defineExpose({ phase, today, tasks, busyCode, load, claim, taskName, progressWidth })
</script>

<style scoped>
.v2-tasks { min-height: 100vh; padding: 24rpx; background: var(--feige-bg); box-sizing: border-box; }
.v2-tasks__hero { padding: 8rpx 4rpx 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
.v2-tasks__title { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-tasks__intro { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
.v2-tasks__date { font-size: calc(20rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-tasks__phase { padding: 80rpx 0; text-align: center; color: var(--feige-text-tertiary); }
.v2-tasks__list { display: flex; flex-direction: column; gap: 16rpx; }
.v2-tasks__card { padding: 24rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface); display: flex; align-items: center; gap: 20rpx; }
.v2-tasks__main { flex: 1; display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
.v2-tasks__name { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-tasks__progress { font-size: calc(20rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-tasks__bar { height: 8rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); overflow: hidden; }
.v2-tasks__bar-fill { height: 100%; border-radius: var(--feige-radius-full); background: var(--feige-primary); }
.v2-tasks__side { display: flex; flex-direction: column; align-items: flex-end; gap: 8rpx; }
.v2-tasks__reward { font-size: calc(20rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
.v2-tasks__btn { font-size: calc(22rpx * var(--feige-font-scale, 1)); line-height: 56rpx; padding: 0 24rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
.v2-tasks__btn--primary { color: #fff; background: var(--feige-primary); }
.v2-tasks__btn--done { color: var(--feige-text-tertiary); background: var(--feige-surface-muted); }
.v2-tasks__note { display: block; margin-top: 24rpx; color: var(--feige-text-tertiary); font-size: calc(20rpx * var(--feige-font-scale, 1)); text-align: center; line-height: 1.5; }
</style>
