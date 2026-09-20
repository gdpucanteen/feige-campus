<template>
  <!-- 投票面板：帖子详情页投票互动（后端 bbs_vote 每选项一行） -->
  <view v-if="options.length" class="vote-panel">
    <view class="vote-panel__header">
      <view class="fi fi--sm fi-chart vote-panel__title-icon" />
      <text class="vote-panel__title">{{ t('投票') }}</text>
      <text v-if="isMultiple" class="vote-panel__type">{{ t('多选') }}</text>
      <text v-if="isExpired" class="vote-panel__expired">{{ t('已截止') }}</text>
    </view>
    <view
      v-for="opt in options"
      :key="opt.voteId"
      :class="['vote-panel__option', 't-press', { 'vote-panel__option--voted': isMyChoice(opt.voteId) }]"
      hover-class="h-solid" :hover-start-time="0" :hover-stay-time="80"
      @tap="handleVote(opt)"
    >
      <view class="vote-panel__fill" :style="{ width: percentage(opt) + '%' }" />
      <view class="vote-panel__option-row">
        <view :class="['vote-panel__check', { 'vote-panel__check--on': isMyChoice(opt.voteId) }]">
          <view class="fi fi--xs fi-check" />
        </view>
        <text class="vote-panel__option-text">{{ opt.optionText }}</text>
        <text v-if="revealResult" class="vote-panel__option-num"><text class="num">{{ opt.ticketNum }}</text>{{ t('票') }} · <text class="num">{{ percentage(opt) }}</text>%</text>
      </view>
    </view>
    <view class="vote-panel__footer">
      <text><text class="num">{{ totalTickets }}</text> {{ t('人参与') }}</text>
      <view v-if="deadlineText && !isExpired" class="vote-panel__deadline">
        <view class="fi fi--xs fi-clock" /><text>{{ t('截止') }} {{ deadlineText }}</text>
      </view>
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
/* UI 升级 2026-09: 全量 token 化 — 暗色由变量通道自动适配，移除独立 media 块 */
.vote-panel {
  margin: 16rpx 24rpx 8rpx;
  background: var(--accent-bg);
  border: 1rpx solid rgba(var(--accent-rgb), 0.18);
  border-radius: var(--radius-lg);
  padding: 24rpx;

  &__header { display: flex; align-items: center; gap: 10rpx; margin-bottom: 18rpx; }
  &__title-icon { color: var(--accent); }
  &__title { font-size: var(--font-md); font-weight: 700; letter-spacing: -0.3rpx; color: var(--accent); }
  &__type { font-size: var(--font-2xs); color: var(--accent); background: rgba(var(--accent-rgb), 0.16); border-radius: var(--radius-full); padding: 2rpx 14rpx; font-weight: 600; }
  &__expired { font-size: var(--font-sm); color: var(--text-tertiary); margin-left: auto; }

  &__option {
    position: relative;
    border: 2rpx solid var(--border-color);
    border-radius: var(--radius-lg);
    padding: 22rpx;
    margin-bottom: 14rpx;
    overflow: hidden;
    background: var(--bg-card);
    transition: transform var(--dur-press) var(--ease-out-quint),
                border-color var(--dur-fast) var(--ease-default);
    &--voted { border-color: var(--accent); }
  }
  /* 结果条: 0.3s 的宽度动画已经够用，但它必须压在文字下面，所以文字行抬层 */
  &__fill {
    position: absolute;
    left: 0; top: 0; bottom: 0;
    background: var(--bg-accent-soft);
    transition: width 420ms var(--ease-out-quint);
  }
  &__option-row { position: relative; z-index: 1; display: flex; align-items: center; gap: 14rpx; }
  /* 选中标记用自绘圆环 + 勾，不用 ●/○ 字符（字符基线随字体漂移，勾选态也没有颜色层次） */
  &__check {
    width: 34rpx; height: 34rpx; border-radius: 50%; flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
    border: 2rpx solid var(--border-dark); color: transparent;
    transition: background-color var(--dur-fast) var(--ease-default),
                border-color var(--dur-fast) var(--ease-default),
                color var(--dur-fast) var(--ease-default);
    &--on { background: var(--accent); border-color: var(--accent); color: var(--accent-contrast); }
  }
  &__option-text { flex: 1; min-width: 0; font-size: var(--font-md); color: var(--text-primary); }
  &__option-num { font-size: var(--font-sm); color: var(--accent); font-weight: 600; font-variant-numeric: tabular-nums; }

  &__footer { display: flex; align-items: center; gap: 24rpx; margin-top: 10rpx; font-size: var(--font-sm); color: var(--text-tertiary); }
  &__deadline { display: inline-flex; align-items: center; gap: 6rpx; }
  &__hint { color: var(--accent); }
}
</style>
