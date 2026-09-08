<template>
  <!-- 投票面板：帖子详情页投票互动（后端 bbs_vote 每选项一行） -->
  <view v-if="options.length" class="vote-panel">
    <view class="vote-panel__header">
      <text class="vote-panel__title">📊 {{ t('投票') }}</text>
      <text v-if="isMultiple" class="vote-panel__type">{{ t('多选') }}</text>
      <text v-if="isExpired" class="vote-panel__expired">{{ t('已截止') }}</text>
    </view>
    <view
      v-for="opt in options"
      :key="opt.voteId"
      :class="['vote-panel__option', { 'vote-panel__option--voted': isMyChoice(opt.voteId) }]"
      @tap="handleVote(opt)"
    >
      <view class="vote-panel__fill" :style="{ width: percentage(opt) + '%' }" />
      <view class="vote-panel__option-row">
        <text class="vote-panel__option-check">{{ isMyChoice(opt.voteId) ? '●' : '○' }}</text>
        <text class="vote-panel__option-text">{{ opt.optionText }}</text>
        <text v-if="revealResult" class="vote-panel__option-num">{{ opt.ticketNum }}票 · {{ percentage(opt) }}%</text>
      </view>
    </view>
    <view class="vote-panel__footer">
      <text>{{ totalTickets }} {{ t('人参与') }}</text>
      <text v-if="deadlineText && !isExpired">⏱ {{ t('截止') }} {{ deadlineText }}</text>
      <text v-if="isMultiple && !isExpired" class="vote-panel__hint">{{ t('可多选') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import Taro from '@tarojs/taro'
import { auxiliaryApi } from '@/services/api'
import type { VoteOption } from '@/services/api/auxiliary'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const props = defineProps<{ contentId: string }>()
const { t } = useI18n()
const auth = useAuthStore()

const options = ref<VoteOption[]>([])
const myVotes = ref<Set<string>>(new Set())
const loading = ref(false)
const submitting = ref(false)

const isMultiple = computed(() => options.value[0]?.isMultiple === 1)
const totalTickets = computed(() => options.value.reduce((sum, o) => sum + (o.ticketNum || 0), 0))
const deadline = computed(() => options.value[0]?.deadline || '')
// 截止前仅展示票数总量（防诱导），截止或参与后展开明细
const revealResult = computed(() => isExpired.value || myVotes.value.size > 0 || totalTickets.value === 0)
const isExpired = computed(() => {
  if (!deadline.value) return false
  try {
    // 复核备注修复: 后端 LocalDateTime 实际输出 ISO 带 T 格式（如 2026-01-01T10:00:00），
    // 此前 replace(/-/g, '/') 会把 ISO 串拼坏成 2026/01/01T10:00:00 → Invalid Date → 恒未截止；
    // 仅当字符串不含 T（纯日期格式）时才做 iOS 兼容的斜杠替换
    const normalized = deadline.value.includes('T') ? deadline.value : deadline.value.replace(/-/g, '/')
    return new Date(normalized).getTime() < Date.now()
  } catch { return false }
})
const deadlineText = computed(() => (deadline.value ? deadline.value.substring(0, 10) : ''))

const percentage = (opt: VoteOption) => {
  if (!opt.ticketNum || totalTickets.value === 0) return 0
  return Math.round((opt.ticketNum / totalTickets.value) * 100)
}
const isMyChoice = (voteId: string) => myVotes.value.has(voteId)

const load = async () => {
  if (loading.value || !props.contentId) return
  loading.value = true
  try {
    const votes = await auxiliaryApi.getVotes(props.contentId)
    options.value = Array.isArray(votes) ? votes : []
  } catch { /* 投票加载失败静默，不影响帖子正文 */ }
  try {
    if (auth.isAuthenticated) {
      const mine = await auxiliaryApi.getMyVotes(props.contentId)
      myVotes.value = new Set(Array.isArray(mine) ? mine : [])
    }
  } catch { /* ignore */ }
  loading.value = false
}
load()

const handleVote = async (opt: VoteOption) => {
  if (isExpired.value) { Taro.showToast({ title: t('投票已截止'), icon: 'none' }); return }
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  if (isMyChoice(opt.voteId)) { Taro.showToast({ title: t('已投过该选项'), icon: 'none', duration: 800 }); return }
  if (submitting.value) return
  submitting.value = true
  // 乐观更新，失败回滚
  opt.ticketNum++
  if (!isMultiple.value) {
    const prev = [...myVotes.value]
    prev.forEach(id => {
      const old = options.value.find(o => o.voteId === id)
      if (old) old.ticketNum = Math.max(0, old.ticketNum - 1)
    })
    myVotes.value = new Set([opt.voteId])
  } else {
    myVotes.value = new Set([...myVotes.value, opt.voteId])
  }
  try {
    await auxiliaryApi.vote(opt.voteId)
    Taro.vibrateShort({ type: 'light' })
    Taro.showToast({ title: t('投票成功'), icon: 'none', duration: 800 })
  } catch {
    opt.ticketNum = Math.max(0, opt.ticketNum - 1)
    try {
      // 回滚后从服务端恢复真实投票状态
      const mine = await auxiliaryApi.getMyVotes(props.contentId)
      myVotes.value = new Set(Array.isArray(mine) ? mine : [])
      const votes = await auxiliaryApi.getVotes(props.contentId)
      if (Array.isArray(votes)) options.value = votes
    } catch { /* ignore */ }
    Taro.showToast({ title: t('投票失败'), icon: 'none' })
  } finally { submitting.value = false }
}
</script>

<style lang="scss">
.vote-panel {
  margin: 16rpx 24rpx 8rpx;
  background: #f8f9ff;
  border: 1rpx solid #e0e4ff;
  border-radius: 16rpx;
  padding: 24rpx;

  &__header { display: flex; align-items: center; gap: 12rpx; margin-bottom: 16rpx; }
  &__title { font-size: 28rpx; font-weight: 600; color: #4f46e5; }
  &__type { font-size: 20rpx; color: #4f46e5; background: #e0e4ff; border-radius: 8rpx; padding: 2rpx 12rpx; }
  &__expired { font-size: 22rpx; color: #999; margin-left: auto; }

  &__option {
    position: relative;
    border: 2rpx solid #e0e0e0;
    border-radius: 12rpx;
    padding: 20rpx;
    margin-bottom: 16rpx;
    overflow: hidden;
    background: #fff;
    &--voted { border-color: #4f46e5; }
  }
  &__fill {
    position: absolute;
    left: 0; top: 0; bottom: 0;
    background: rgba(79, 70, 229, 0.12);
    transition: width 0.3s ease;
  }
  &__option-row { position: relative; display: flex; align-items: center; gap: 12rpx; }
  &__option-check { font-size: 24rpx; color: #4f46e5; }
  &__option-text { flex: 1; font-size: 28rpx; color: #333; }
  &__option-num { font-size: 22rpx; color: #4f46e5; font-weight: 600; }

  &__footer { display: flex; align-items: center; gap: 24rpx; margin-top: 8rpx; font-size: 22rpx; color: #999; }
  &__hint { color: #4f46e5; }
}

@media (prefers-color-scheme: dark) {
  .vote-panel {
    background: #1a1a2e;
    border-color: #312e81;
    &__title { color: #818cf8; }
    &__type { color: #818cf8; background: #312e81; }
    &__option { background: #12121f; border-color: #2a2a2a; &--voted { border-color: #818cf8; } }
    &__fill { background: rgba(129, 140, 248, 0.15); }
    &__option-text { color: #ccc; }
    &__option-check { color: #818cf8; }
    &__option-num { color: #818cf8; }
    &__footer { color: #888; }
    &__hint { color: #818cf8; }
  }
}
</style>
