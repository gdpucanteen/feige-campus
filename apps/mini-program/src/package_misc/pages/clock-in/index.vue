<template>
  <view class="clock-in-page">
    <CustomNavBar :title="t('打卡活动')" show-back />

    <!-- 活动列表 -->
    <view v-if="loading && activityList.length === 0" class="clock-in-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else-if="!loading && activityList.length === 0" class="clock-in-page__empty">
      <view class="medal"><view class="fi fi--xl fi-clipboard" /></view>
      <text class="clock-in-page__empty-text">{{ t('暂无打卡活动') }}</text>
    </view>

    <scroll-view v-else scroll-y class="clock-in-page__list">
      <view
        v-for="item in activityList"
        :key="item.id"
        class="clock-in-page__card"
      >
        <view class="clock-in-page__card-header">
          <text class="clock-in-page__card-title">{{ item.activityName }}</text>
          <text
            v-if="item.state === 1"
            class="clock-in-page__card-badge clock-in-page__card-badge--active"
          >{{ t('进行中') }}</text>
          <text v-else class="clock-in-page__card-badge">{{ t('已结束') }}</text>
        </view>

        <!-- Bug修复: 后端 ClockInActivity 无 description/rules 字段，显示 totalDays 和 rewardAmount -->
        <view class="clock-in-page__card-desc">
          <text>需打卡 {{ item.totalDays || 0 }} 天</text>
          <text v-if="item.rewardAmount"> | 奖励: ¥{{ item.rewardAmount }}</text>
        </view>

        <view v-if="item.fee && item.fee > 0" class="clock-in-page__card-deposit">
          <text>报名费: ¥{{ item.fee }}</text>
        </view>

        <view class="clock-in-page__card-actions">
          <button
            v-if="item.state === 1 && !clockedToday[item.id]"
            class="clock-in-page__btn clock-in-page__btn--primary"
            @tap="handleClockIn(item)"
          >{{ t('前往打卡') }}</button>
          <button
            v-else-if="item.state === 1 && clockedToday[item.id]"
            class="clock-in-page__btn clock-in-page__btn--done"
            disabled
          >{{ t('今日已打卡') }}</button>
          <button
            class="clock-in-page__btn clock-in-page__btn--secondary"
            @tap="goRecords(item.id)"
          >{{ t('打卡记录') }}</button>
        </view>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { clockInApi, type ClockInActivity } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const activityList = ref<ClockInActivity[]>([])
const clockedToday = reactive<Record<string, boolean>>({})

useLoad(async () => {
  await loadData()
})

const loadData = async () => {
  loading.value = true
  try {
    const schoolId = auth.schoolId || 1
    const res = await clockInApi.activityList(schoolId)
    activityList.value = res || []
    // MP-CLOCKIN-01修复: 串行改并行，使用 Promise.all 同时检查所有活动打卡状态
    const activeActivities = activityList.value.filter(a => a.state === 1)
    await Promise.all(activeActivities.map(async (activity) => {
      try {
        const checkRes = await clockInApi.checkToday(activity.id)
        clockedToday[activity.id] = checkRes.hasClocked
      } catch {
        // 忽略单个活动检查失败
      }
    }))
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const handleClockIn = (activity: ClockInActivity) => {
  // Bug修复: 后端 fee 字段单位是元(BigDecimal)，不需要除以100
  if (activity.fee && activity.fee > 0) {
    // 需要支付报名费
    Taro.showModal({
      title: t('打卡报名'),
      content: `该活动需支付 ¥${activity.fee} 报名费，是否继续？`,
      success: async (res) => {
        if (res.confirm) {
          await payAndClockIn(activity)
        }
      },
    })
  } else {
    // 免费打卡，直接跳转发帖页
    goClockInPost(activity)
  }
}

const payAndClockIn = async (activity: ClockInActivity) => {
  try {
    Taro.showLoading({ title: t('创建订单...') })
    // BUG-18修复: 后端 /v1/clock-in/pay 返回 { needPay, payInfo: PaymentResult, dayIndex, orderNum }，
    // 支付参数嵌套在 payInfo 里且包字段名为 pkg（顶层取 paySign 永远走"支付参数异常"分支）
    type PayResult = { payInfo?: { paySign?: string; timeStamp?: string; nonceStr?: string; pkg?: string; signType?: string; payNumber?: string } }
    const payRes = await clockInApi.pay(activity.id) as PayResult
    Taro.hideLoading()
    const info = payRes?.payInfo
    if (info?.paySign) {
      await Taro.requestPayment({
        timeStamp: info.timeStamp || '',
        nonceStr: info.nonceStr || '',
        package: info.pkg || '',
        signType: (info.signType || 'RSA') as 'RSA',
        paySign: info.paySign,
      })
      Taro.showToast({ title: t('支付成功'), icon: 'success' })
      goClockInPost(activity)
    } else {
      Taro.showToast({ title: t('支付参数异常'), icon: 'none' })
    }
  } catch (e) {
    Taro.hideLoading()
    if ((e as { errMsg?: string })?.errMsg?.includes('cancel')) {
      Taro.showToast({ title: t('已取消支付'), icon: 'none' })
    } else {
      Taro.showToast({ title: e instanceof Error ? e.message : t('支付失败'), icon: 'none' })
    }
  }
}

const goClockInPost = (activity: ClockInActivity) => {
  // Bug修复: 后端 ClockInActivity 无 plateId 字段，使用 id 作为 activityId
  // 打卡跳转发帖页逻辑需后端配合，暂用 activity.id
  Taro.navigateTo({
    url: `/pages/publish/index?contentType=5&clockIn=2&activityId=${activity.id}`,
  })
}

const goRecords = (activityId: string) => {
  Taro.navigateTo({ url: `/package_misc/pages/clock-in-records/index?activityId=${activityId}` })
}
</script>

<style lang="scss">
.clock-in-page {
  min-height: 100vh; background: var(--bg-primary);
  &__loading, &__empty { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
  &__list { padding: 16rpx; }
  &__card { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
  &__card-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 16rpx; }
  &__card-title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); flex: 1; }
  &__card-badge { font-size: var(--fs-22); padding: 4rpx 16rpx; border-radius: 20rpx; background: var(--border-light); color: var(--text-tertiary); }
  &__card-badge--active { background: var(--success-bg); color: var(--success); }
  &__card-desc { margin-bottom: 12rpx; }
  &__card-desc text { font-size: var(--fs-26); color: var(--text-secondary); }
  &__card-rules { margin-bottom: 12rpx; }
  &__card-rule { display: block; font-size: var(--fs-24); color: var(--text-tertiary); margin-bottom: 4rpx; }
  &__card-deposit { margin-bottom: 16rpx; }
  &__card-deposit text { font-size: var(--fs-26); color: var(--price); font-weight: 600; }
  &__card-actions { display: flex; gap: 16rpx; }
  &__btn { flex: 1; height: 72rpx; border-radius: 36rpx; font-size: var(--fs-28); border: none; display: flex; align-items: center; justify-content: center; }
  &__btn--primary { background: var(--accent); color: #fff; }
  &__btn--secondary { background: var(--border-light); color: var(--text-secondary); }
  &__btn--done { background: var(--success-bg); color: var(--success); }
}
</style>
