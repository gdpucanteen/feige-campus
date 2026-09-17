<template>
  <view class="task-page">
    <CustomNavBar :title="t('每日任务')" show-back />

    <!-- 头部说明 -->
    <view class="task-page__hero">
      <text class="task-page__hero-title">🎯 {{ t('做任务，赚积分') }}</text>
      <text class="task-page__hero-desc">{{ t('每天完成任务领积分，积分可在积分商城兑换好物') }}</text>
    </view>

    <!-- 任务列表 -->
    <view v-if="loading" class="task-page__loading">
      <Skeleton :loading="true" type="default" :count="4" />
    </view>
    <view v-else class="task-page__list">
      <view v-for="task in tasks" :key="task.code" class="task-page__item">
        <view class="task-page__item-icon"><text style="font-size: 40rpx">{{ taskIcon(task.code) }}</text></view>
        <view class="task-page__item-body">
          <text class="task-page__item-title">{{ taskTitle(task.code) }}</text>
          <view class="task-page__progress-bar">
            <view class="task-page__progress-fill" :style="{ width: progressPercent(task) + '%' }" />
          </view>
          <text class="task-page__item-progress">{{ task.progress }}/{{ task.target }}</text>
        </view>
        <view class="task-page__item-action">
          <text class="task-page__reward">+{{ task.reward }} {{ t('积分') }}</text>
          <view
            v-if="task.claimed"
            class="task-page__claim task-page__claim--done"
          >✓ {{ t('已领取') }}</view>
          <view
            v-else-if="task.progress >= task.target"
            class="task-page__claim task-page__claim--ready"
            @tap="handleClaim(task)"
          >{{ t('领取') }}</view>
          <view v-else class="task-page__claim task-page__claim--pending">{{ t('进行中') }}</view>
        </view>
      </view>
      <view v-if="tasks.length === 0" class="task-page__empty">
        <text style="font-size: 80rpx">🎯</text>
        <text class="task-page__empty-text">{{ t('暂无可领任务') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useDidShow, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { taskApi } from '@/services/api'
import type { DailyTask } from '@/services/api/task'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const tasks = ref<DailyTask[]>([])
const claiming = ref(false)

const taskIcon = (code: string): string => {
  const icons: Record<string, string> = {
    POST_DAILY: '📝',
    COMMENT_DAILY: '💬',
    LIKE_DAILY: '👍',
    SHARE_DAILY: '📤',
  }
  return icons[code] || '🎯'
}

const taskTitle = (code: string): string => {
  const titles: Record<string, string> = {
    POST_DAILY: t('发布 1 篇帖子'),
    COMMENT_DAILY: t('发表 3 条评论'),
    LIKE_DAILY: t('点赞 5 次'),
    SHARE_DAILY: t('分享 1 次帖子'),
  }
  return titles[code] || code
}

const progressPercent = (task: DailyTask): number => {
  if (!task.target) return 0
  return Math.min(100, Math.round((task.progress / task.target) * 100))
}

const loadData = async () => {
  if (!auth.isAuthenticated) {
    loading.value = false
    return
  }
  try {
    tasks.value = (await taskApi.daily()) || []
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
    Taro.stopPullDownRefresh()
  }
}

useDidShow(() => { loadData() })
usePullDownRefresh(() => { loadData() })

const handleClaim = async (task: DailyTask) => {
  if (claiming.value) return
  claiming.value = true
  try {
    const res = await taskApi.claim(task.code)
    task.claimed = true
    Taro.showToast({ title: `+${res?.reward ?? task.reward} ${t('积分')}`, icon: 'success' })
  } catch (e) {
    Taro.showToast({ title: (e as Error)?.message || t('领取失败'), icon: 'none' })
  } finally {
    claiming.value = false
  }
}
</script>

<style lang="scss">
.task-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 40rpx; }

.task-page__hero {
  margin: 16rpx; padding: 32rpx;
  background: linear-gradient(135deg, var(--accent), var(--secondary));
  border-radius: 20rpx;
  display: flex; flex-direction: column; gap: 10rpx;
}
.task-page__hero-title { font-size: 34rpx; font-weight: 700; color: #fff; }
.task-page__hero-desc { font-size: 24rpx; color: rgba(255,255,255,0.85); }

.task-page__loading { padding: 16rpx; }
.task-page__list { padding: 0 16rpx; }

.task-page__item {
  display: flex; align-items: center;
  background: #fff; border-radius: 16rpx;
  padding: 24rpx; margin-bottom: 12rpx;
}
.task-page__item-icon {
  width: 80rpx; height: 80rpx; border-radius: 50%;
  background: rgba(79, 70, 229, 0.08); display: flex; align-items: center; justify-content: center;
  flex-shrink: 0;
}
.task-page__item-body { flex: 1; margin: 0 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
.task-page__item-title { font-size: 28rpx; font-weight: 600; color: var(--text-primary); }
.task-page__progress-bar { height: 10rpx; background: var(--border-light); border-radius: 5rpx; overflow: hidden; }
.task-page__progress-fill { height: 100%; background: linear-gradient(90deg, var(--accent), var(--secondary)); border-radius: 5rpx; transition: width 0.3s ease; }
.task-page__item-progress { font-size: 20rpx; color: var(--text-tertiary); }
.task-page__item-action { display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
.task-page__reward { font-size: 22rpx; color: var(--warning); font-weight: 600; }

.task-page__claim {
  font-size: 24rpx; padding: 10rpx 28rpx; border-radius: 28rpx;
  &--ready { background: var(--accent); color: #fff; font-weight: 600; }
  &--pending { background: var(--border-light); color: var(--text-tertiary); }
  &--done { background: rgba(16, 185, 129, 0.10); color: var(--success); }
}

.task-page__empty {
  display: flex; flex-direction: column; align-items: center;
  padding: 120rpx 0;
}
.task-page__empty-text { font-size: 26rpx; color: var(--text-tertiary); margin-top: 16rpx; }

@media (prefers-color-scheme: dark) {
  .task-page { background: #121212; }
  .task-page__item { background: #1e1e1e; }
  .task-page__item-title { color: #ccc; }
  .task-page__item-icon { background: #312e81; }
  .task-page__progress-bar { background: #2a2a2a; }
  .task-page__claim--pending { background: #2a2a2a; color: #666; }
  .task-page__claim--done { background: #052e16; color: #059669; }
  .task-page__empty-text { color: #888; }
}
</style>
