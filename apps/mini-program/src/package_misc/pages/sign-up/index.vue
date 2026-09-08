<template>
  <view class="sign-up-page">
    <CustomNavBar :title="t('活动报名')" show-back />

    <view v-if="loading" class="sign-up-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else-if="!activity" class="sign-up-page__empty">
      <text style="font-size: 80rpx">❓</text>
      <text class="sign-up-page__empty-text">{{ t('活动不存在或已结束') }}</text>
    </view>

    <view v-else class="sign-up-page__content">
      <!-- 活动信息 -->
      <view class="sign-up-page__info">
        <image
          v-if="activity.image"
          class="sign-up-page__img"
          :src="activity.image"
          mode="aspectFill"
        />
        <text class="sign-up-page__title">{{ activity.content || activity.title || t('活动') }}</text>
        <view class="sign-up-page__meta">
          <view v-if="activity.deposit" class="sign-up-page__meta-item">
            <text class="sign-up-page__meta-label">{{ t('报名费') }}</text>
            <text class="sign-up-page__meta-value">¥{{ activity.deposit }}</text>
          </view>
          <view class="sign-up-page__meta-item">
            <text class="sign-up-page__meta-label">{{ t('名额') }}</text>
            <text class="sign-up-page__meta-value">{{ activity.currentCount || 0 }}/{{ activity.quota || 0 }}</text>
          </view>
          <view class="sign-up-page__meta-item">
            <text class="sign-up-page__meta-label">{{ t('截止时间') }}</text>
            <text class="sign-up-page__meta-value">{{ formatDeadline(activity.deadline) }}</text>
          </view>
        </view>
      </view>

      <!-- 报名表单 -->
      <view v-if="!hasSignedUp && isActivitySignupOpen(activity.state)" class="sign-up-page__form">
        <text class="sign-up-page__form-title">{{ t('填写报名信息') }}</text>
        <view class="sign-up-page__form-item">
          <text class="sign-up-page__form-label">{{ t('姓名') }}</text>
          <input v-model="form.name" class="sign-up-page__form-input" :placeholder="t('请输入姓名')" />
        </view>
        <view class="sign-up-page__form-item">
          <text class="sign-up-page__form-label">{{ t('手机号') }}</text>
          <input v-model="form.phone" class="sign-up-page__form-input" :placeholder="t('请输入手机号')" type="number" />
        </view>
        <view class="sign-up-page__form-item">
          <text class="sign-up-page__form-label">{{ t('备注') }}</text>
          <textarea v-model="form.remark" class="sign-up-page__form-textarea" :placeholder="t('备注信息（选填）')" />
        </view>
      </view>

      <!-- 已报名状态 -->
      <view v-else-if="hasSignedUp" class="sign-up-page__signed">
        <text style="font-size: 80rpx">✅</text>
        <text class="sign-up-page__signed-text">{{ t('您已成功报名') }}</text>
        <button class="sign-up-page__checkin-btn" @tap="handleCheckIn">{{ t('活动签到') }}</button>
        <button class="sign-up-page__cancel-btn" @tap="handleCancel">{{ t('取消报名') }}</button>
      </view>

      <view v-else class="sign-up-page__ended">
        <text style="font-size: 80rpx">🏁</text>
        <text class="sign-up-page__ended-text">{{ t('活动已结束报名') }}</text>
      </view>

      <!-- 报名按钮 -->
      <view v-if="!hasSignedUp && isActivitySignupOpen(activity.state)" class="sign-up-page__action">
        <button
          class="sign-up-page__submit-btn"
          :loading="submitting"
          :disabled="!form.name || !form.phone"
          @tap="handleSubmit"
        >{{ activity.deposit ? t('支付并报名') : t('立即报名') }}</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { activityApi, paymentApi, isActivitySignupOpen, type SignUpActivity, type UnifiedPayResult } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(true)
const submitting = ref(false)
const activity = ref<SignUpActivity | null>(null)
const hasSignedUp = ref(false)
const activityId = ref('')
const form = reactive({ name: '', phone: '', remark: '' })

useLoad(async (options) => {
  activityId.value = options?.activityId || options?.id || ''
  await loadData()
})

const loadData = async () => {
  if (!activityId.value) {
    Taro.showToast({ title: t('缺少活动ID'), icon: 'none' })
    loading.value = false
    return
  }
  try {
    const [detail, signed] = await Promise.all([
      activityApi.detail(activityId.value),
      activityApi.hasSignedUp(activityId.value).catch(() => false),
    ])
    activity.value = detail
    hasSignedUp.value = signed
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

/** 后端 CreatePaymentRequest.appId 为 @NotBlank，取真实微信 AppID */
const getWechatAppId = (): string => {
  try {
    const info = Taro.getAccountInfoSync?.()
    return info?.miniProgram?.appId || ''
  } catch { return '' }
}

/** 轮询支付状态 — 后端 PayRecord.payState: 0=待支付, 1=已支付(PAID) */
const waitPaid = async (orderNum: string, maxTries = 10): Promise<boolean> => {
  for (let i = 0; i < maxTries; i++) {
    try {
      const rec = await paymentApi.queryStatus(orderNum) as unknown as { payState?: number }
      if (rec?.payState === 1) return true
      if (rec && (rec.payState === 3 || rec.payState === 4)) return false
    } catch (e) { console.warn('查询支付状态失败', e) }
    await new Promise((r) => setTimeout(r, 1500))
  }
  return false
}

/** BUG-2修复: 付费活动先创建并完成 deposit 支付（bizType=SIGNUP），支付确认后再报名 */
const payDeposit = async (deposit: number): Promise<boolean> => {
  const payResult = await paymentApi.create({
    appId: getWechatAppId(),
    bizType: 'SIGNUP',
    bizId: activityId.value,
    amount: deposit,
    description: (activity.value?.title || t('活动')) + t('报名费'),
  }) as UnifiedPayResult

  if (!(payResult?.timeStamp && payResult?.nonceStr && payResult?.paySign && payResult?.pkg)) {
    throw new Error(t('支付参数异常'))
  }
  await Taro.requestPayment({
    timeStamp: payResult.timeStamp,
    nonceStr: payResult.nonceStr,
    package: payResult.pkg,
    signType: (payResult.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
    paySign: payResult.paySign,
  })
  return waitPaid(payResult.payNumber)
}

const handleSubmit = async () => {
  if (!form.name.trim()) {
    Taro.showToast({ title: t('请输入姓名'), icon: 'none' })
    return
  }
  if (!/^1\d{10}$/.test(form.phone)) {
    Taro.showToast({ title: t('请输入正确手机号'), icon: 'none' })
    return
  }
  const deposit = activity.value?.deposit || 0
  submitting.value = true
  try {
    if (deposit > 0) {
      // BUG-2修复: 付费活动必须先完成报名费支付，不再允许无支付环节伪造报名成功
      const paid = await payDeposit(deposit)
      if (!paid) {
        Taro.showToast({ title: t('支付未完成，需完成支付后才能报名成功'), icon: 'none', duration: 2500 })
        return
      }
    }
    await activityApi.signUp(activityId.value, {
      name: form.name,
      phone: form.phone,
      remark: form.remark || undefined,
    })
    hasSignedUp.value = true
    Taro.showToast({ title: t('报名成功'), icon: 'success' })
  } catch (e: unknown) {
    const err = e as { errMsg?: string; message?: string }
    if (err?.errMsg?.includes('cancel')) {
      Taro.showToast({ title: t('已取消支付，需完成支付后才能报名成功'), icon: 'none', duration: 2500 })
    } else {
      Taro.showToast({ title: err?.message || t('报名失败'), icon: 'none' })
    }
  } finally {
    submitting.value = false
  }
}

const handleCheckIn = async () => {
  try {
    await activityApi.checkIn(activityId.value)
    Taro.showToast({ title: t('签到成功'), icon: 'success' })
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('签到失败'), icon: 'none' })
  }
}

const handleCancel = () => {
  Taro.showModal({
    title: t('提示'),
    content: t('确定取消报名吗？'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await activityApi.cancelSignUp(activityId.value)
          hasSignedUp.value = false
          Taro.showToast({ title: t('已取消报名'), icon: 'success' })
        } catch (e: unknown) {
          Taro.showToast({ title: (e as Error)?.message || t('取消失败'), icon: 'none' })
        }
      }
    },
  })
}

const formatDeadline = (dateStr: string) => {
  if (!dateStr) return '无截止时间'
  const d = new Date(dateStr)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
</script>

<style lang="scss">
.sign-up-page {
  min-height: 100vh; background: #f5f5f5;
  &__loading, &__empty, &__ended { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; color: #999; font-size: 28rpx; }
  &__empty-text, &__ended-text { font-size: 28rpx; color: #999; margin-top: 16rpx; }
  &__content { padding: 16rpx; }
  &__info { background: #fff; border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
  &__img { width: 100%; height: 240rpx; border-radius: 12rpx; margin-bottom: 16rpx; }
  &__title { font-size: 32rpx; font-weight: 700; color: #333; display: block; margin-bottom: 16rpx; }
  &__meta { display: flex; flex-wrap: wrap; gap: 24rpx; }
  &__meta-item { display: flex; flex-direction: column; gap: 4rpx; }
  &__meta-label { font-size: 22rpx; color: #999; }
  &__meta-value { font-size: 28rpx; color: #333; font-weight: 600; }
  &__form { background: #fff; border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
  &__form-title { font-size: 30rpx; font-weight: 600; color: #333; display: block; margin-bottom: 16rpx; }
  &__form-item { margin-bottom: 20rpx; }
  &__form-label { font-size: 26rpx; color: #666; display: block; margin-bottom: 8rpx; }
  &__form-input { width: 100%; height: 72rpx; background: #f5f5f5; border-radius: 12rpx; padding: 0 24rpx; font-size: 28rpx; box-sizing: border-box; }
  &__form-textarea { width: 100%; height: 120rpx; background: #f5f5f5; border-radius: 12rpx; padding: 16rpx 24rpx; font-size: 28rpx; box-sizing: border-box; }
  &__action { padding: 16rpx 0; }
  &__submit-btn { width: 100%; height: 88rpx; border-radius: 44rpx; background: #4f46e5; color: #fff; font-size: 32rpx; border: none; }
  &__signed { display: flex; flex-direction: column; align-items: center; padding: 80rpx 0; gap: 24rpx; }
  &__signed-text { font-size: 32rpx; color: #2e7d32; font-weight: 600; }
  &__checkin-btn { width: 60%; height: 80rpx; border-radius: 40rpx; background: #00b894; color: #fff; font-size: 28rpx; border: none; }
  &__cancel-btn { width: 60%; height: 80rpx; border-radius: 40rpx; background: #fff; color: #ff4d4f; font-size: 28rpx; border: 1rpx solid #ff4d4f; }
}
</style>
