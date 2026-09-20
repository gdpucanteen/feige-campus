<template>
  <view :style="getWrapperStyle(p)">
    <view class="sign-cal__header">
      <text class="sign-cal__title">每日签到</text>
      <text class="sign-cal__streak">已连签{{ continuousDays }}天</text>
    </view>
    <view class="sign-cal__row">
      <view
        v-for="d in totalDays"
        :key="d"
        class="sign-cal__day"
        :class="{ 'sign-cal__day--done': d <= continuousDays, 'sign-cal__day--today': d === continuousDays + 1 }"
      >
        <text class="sign-cal__day-label">第{{ d }}天</text>
        <text v-if="d <= continuousDays" class="sign-cal__day-check">✓</text>
      </view>
    </view>
    <view class="sign-cal__action">
      <text v-if="!signedToday" class="sign-cal__btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleSignIn">立即签到</text>
      <text v-else class="sign-cal__btn sign-cal__btn--done">今日已签</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { userApi } from '@/services/api'
import { getWrapperStyle, toNumber } from './composables'

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})

const continuousDays = ref(Math.max(0, toNumber(p.value.continuousDays, 0)))
const totalDays = computed(() => {
  const configured = toNumber(p.value.totalDays, 7)
  return configured > 0 ? Math.floor(configured) : 7
})
const signedToday = ref(false)

const handleSignIn = async () => {
  try {
    await userApi.checkIn()
    Taro.showToast({ title: '签到成功', icon: 'success' })
    signedToday.value = true
    continuousDays.value++
  } catch {
    Taro.showToast({ title: '签到失败', icon: 'none' })
  }
}

onMounted(async () => {
  try {
    const res = await userApi.getCheckinStatus()
    const data = res as { streak?: unknown; checkedToday?: boolean }
    if (data.streak !== undefined) continuousDays.value = Math.max(0, toNumber(data.streak, continuousDays.value))
    if (data.checkedToday !== undefined) signedToday.value = data.checkedToday
  } catch {
    // 静默失败
  }
})
</script>

<style scoped>
.sign-cal__header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 24rpx; }
.sign-cal__title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); }
.sign-cal__streak { font-size: var(--fs-24); color: var(--success); background: var(--success-bg); padding: 4rpx 16rpx; border-radius: 20rpx; }
.sign-cal__row { display: flex; flex-wrap: wrap; gap: 12rpx; }
.sign-cal__day { width: calc((100% - 36rpx) / 4); aspect-ratio: 1.5; background: var(--bg-primary); border-radius: 12rpx; display: flex; flex-direction: column; align-items: center; justify-content: center; }
.sign-cal__day--done { background: var(--success-bg); border: 2rpx solid var(--success); }
.sign-cal__day--today { border: 2rpx solid var(--success); }
.sign-cal__day-label { font-size: var(--fs-22); color: var(--text-tertiary); }
.sign-cal__day--done .sign-cal__day-label { color: var(--success); font-weight: 600; }
.sign-cal__day-check { font-size: var(--fs-24); color: var(--success); margin-top: 4rpx; }
.sign-cal__action { margin-top: 24rpx; text-align: center; }
.sign-cal__btn { display: inline-block; padding: 16rpx 64rpx; background: var(--success); color: #fff; font-size: var(--fs-28); font-weight: 600; border-radius: 40rpx; }
.sign-cal__btn--done { background: #ccc; }
</style>
