<template>
  <view class="sign-up-page">
    <CustomNavBar :title="t('活动报名')" show-back />

    <view v-if="loading" class="sign-up-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else-if="!activity" class="sign-up-page__empty">
      <view class="medal medal--accent"><view class="fi fi--xl fi-question" /></view>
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

      <!-- P0-7/V5-R2-F2: 组织者核销入口 — 本人创建的活动无论是否已报名都在顶部可达
           （组织者未报名自己的活动是常态，入口不能依赖 hasSignedUp） -->
      <view v-if="isOwner" class="sign-up-page__owner-entry">
        <button class="sign-up-page__owner-btn" @tap="goVerify">{{ t('核销签到') }}</button>
        <text class="sign-up-page__owner-tip">{{ t('您是该活动组织者，点击进入扫码/输码核销') }}</text>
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
        <view class="medal medal--success"><view class="fi fi--xl fi-check" /></view>
        <text class="sign-up-page__signed-text">{{ t('您已成功报名') }}</text>

        <!-- P0-7: 签到码卡片（大字号便于现场出示） -->
        <view v-if="myInfo && myInfo.verifyCode" class="sign-up-page__code-card">
          <text class="sign-up-page__code-label">{{ t('签到码') }}</text>
          <text class="sign-up-page__code-value">{{ myInfo.verifyCode }}</text>
          <text class="sign-up-page__code-tip">{{ t('请向组织者出示此码完成签到核销') }}</text>
          <text v-if="myInfo.state === 1" class="sign-up-page__code-done">
            {{ t('已核销签到') }}{{ myInfo.checkedInTime ? ' · ' + myInfo.checkedInTime.slice(0, 16).replace('T', ' ') : '' }}
          </text>
        </view>

        <!-- P0-7: 需核销活动，签到按钮改为引导出示签到码 -->
        <button
          v-if="myInfo && myInfo.verifyCode && myInfo.state !== 1"
          class="sign-up-page__checkin-btn sign-up-page__checkin-btn--guide"
          @tap="handleCheckIn"
        >{{ t('活动签到') }}</button>
        <button
          v-else-if="!myInfo || !myInfo.verifyCode"
          class="sign-up-page__checkin-btn"
          @tap="handleCheckIn"
        >{{ t('活动签到') }}</button>

        <button class="sign-up-page__cancel-btn" @tap="handleCancel">{{ t('取消报名') }}</button>
      </view>

      <view v-else class="sign-up-page__ended">
        <view class="medal"><view class="fi fi--xl fi-flag" /></view>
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
import { ref, reactive, computed } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import {
  activityApi,
  paymentApi,
  isActivitySignupOpen,
  isVirtualPayResult,
  PAY_STATE,
  type SignUpActivity,
  type SignUpInfo,
  type UnifiedPayResult,
  type VirtualPayParams,
} from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const submitting = ref(false)
const activity = ref<SignUpActivity | null>(null)
const hasSignedUp = ref(false)
/** P0-7: 本人在该活动的报名记录（含6位签到码，仅本人可见） */
const myInfo = ref<SignUpInfo | null>(null)
const activityId = ref('')
const form = reactive({ name: '', phone: '', remark: '' })

/** P0-7: 组织者视角 — 当前用户是该活动创建者时展示核销入口 */
const isOwner = computed(() => {
  const ownerId = activity.value?.ownerId
  const uid = auth.user?.id
  return Boolean(ownerId && uid && String(ownerId) === String(uid))
})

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
    // P0-7: 已报名则拉取本人报名记录（含签到码；存量记录由后端懒生成）
    if (signed) {
      myInfo.value = await activityApi.mySignUp(activityId.value).catch(() => null)
    }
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

/** 轮询支付状态 — 后端 PayRecord.payState 使用 PAY_STATE 常量（对齐后端 PayState 枚举） */
const waitPaid = async (orderNum: string, maxTries = 10): Promise<boolean> => {
  for (let i = 0; i < maxTries; i++) {
    try {
      const rec = await paymentApi.queryStatus(orderNum) as unknown as { payState?: number }
      if (rec?.payState === PAY_STATE.PAID) return true
      if (rec && (rec.payState === PAY_STATE.REFUNDING || rec.payState === PAY_STATE.REFUNDED)) return false
    } catch (e) { console.warn('查询支付状态失败', e) }
    await new Promise((r) => setTimeout(r, 1500))
  }
  return false
}

// ============ V2-3修复: 已支付凭证本地留存（按 userId+activityId 维度） ============
// 后端 signUp 不校验支付订单，支付成功后 signUp 失败 = 已扣款无报名。
// 凭证留存后重试可跳过支付直接报名，避免创建新订单造成二次扣款。
const paidVoucherKey = () => {
  const uid = auth.user?.id || 'anonymous'
  return `feige_signup_paid_${uid}_${activityId.value}`
}
const getPaidVoucher = (): string => {
  try { return (Taro.getStorageSync(paidVoucherKey()) as string) || '' } catch { return '' }
}
const setPaidVoucher = (orderNum: string) => {
  try { Taro.setStorageSync(paidVoucherKey(), orderNum) } catch { /* ignore */ }
}
const clearPaidVoucher = () => {
  try { Taro.removeStorageSync(paidVoucherKey()) } catch { /* ignore */ }
}

/**
 * V2-3修复: 确保报名费已支付（替代原 payDeposit）
 * - 本地已有凭证：轮询确认复用（覆盖"支付成功但报名失败"与"回调晚到轮询超时"两种场景），跳过二次支付
 * - 无凭证：创建新订单发起支付，微信侧支付成功后立即落盘凭证（后续报名失败可安全重试）
 * 返回 { paid: 已确认支付; pending: 支付处理中（勿发起新订单） }
 */
const ensurePaid = async (deposit: number): Promise<{ paid: boolean; pending: boolean }> => {
  // 1) 复用已支付凭证
  const voucher = getPaidVoucher()
  if (voucher) {
    const confirmed = await waitPaid(voucher, 4)
    if (confirmed) return { paid: true, pending: false }
    try {
      const rec = await paymentApi.queryStatus(voucher) as unknown as { payState?: number }
      if (rec && (rec.payState === PAY_STATE.REFUNDING || rec.payState === PAY_STATE.REFUNDED)) {
        // 订单已退款/退款中 — 凭证失效，允许重新走支付
        clearPaidVoucher()
      } else {
        // 待支付或查询不到（回调延迟/弱网）— 保留凭证引导稍后重试，绝不发起新订单
        return { paid: false, pending: true }
      }
    } catch {
      return { paid: false, pending: true }
    }
  }

  // 2) 创建新订单发起支付
  const payResult = await paymentApi.create({
    appId: getWechatAppId(),
    bizType: 'SIGNUP',
    bizId: activityId.value,
    amount: deposit,
    description: (activity.value?.title || t('活动')) + t('报名费'),
  }) as UnifiedPayResult

  // V2-1附带修复: 若后端未来将 SIGNUP 归入虚拟支付通道，返回 channel="virtual" 时
  // 必须用 requestVirtualPayment 发起（当前后端 SIGNUP 走普通通道，此为防御分支）
  if (isVirtualPayResult(payResult)) {
    const virtualRes = payResult as VirtualPayParams
    await new Promise<void>((resolve, reject) => {
      // eslint-disable-next-line @typescript-eslint/no-explicit-any
      (Taro as any).requestVirtualPayment({
        timeStamp: virtualRes.timeStamp,
        nonceStr: virtualRes.nonceStr,
        package: virtualRes.pkg,
        signType: (virtualRes.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
        paySign: virtualRes.paySign,
        mode: 'short_series',
        currency: 'CNY',
        success: () => resolve(),
        fail: (err: unknown) => reject(err),
      })
    })
  } else {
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
  }

  // 微信侧支付已完成 — 立即落盘凭证（此后任何失败都可凭凭证重试，不会二次扣款）
  setPaidVoucher(payResult.payNumber)
  const paid = await waitPaid(payResult.payNumber)
  return { paid, pending: !paid }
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
  let paidDeposit = deposit <= 0
  try {
    if (deposit > 0) {
      // V2-3修复: 先确保报名费已支付（已付凭证自动复用，不会重复扣款）
      const { paid, pending } = await ensurePaid(deposit)
      if (!paid) {
        // 轮询超时/回调延迟 — 凭证已留存，稍后重试自动跳过支付，不诱导重复支付
        Taro.showToast({
          title: pending
            ? t('支付处理中，请稍后重试报名（已支付费用不会重复扣除）')
            : t('支付未完成，需完成支付后才能报名成功'),
          icon: 'none',
          duration: 3000,
        })
        return
      }
      paidDeposit = true
    }
    const info = await activityApi.signUp(activityId.value, {
      name: form.name,
      phone: form.phone,
      remark: form.remark || undefined,
    })
    hasSignedUp.value = true
    // P0-7: 报名成功即保存签到码，立即展示"签到码：123456"
    myInfo.value = info || null
    Taro.showToast({ title: t('报名成功'), icon: 'success' })
  } catch (e: unknown) {
    const err = e as { errMsg?: string; message?: string }
    if (err?.errMsg?.includes('cancel')) {
      Taro.showToast({ title: t('已取消支付，需完成支付后才能报名成功'), icon: 'none', duration: 2500 })
    } else if (paidDeposit) {
      // V2-3修复: 已扣款但 signUp 失败 — 明确告知费用已支付、勿重复支付，可安全重试
      Taro.showToast({
        title: `${err?.message || t('报名失败')}；${t('报名费已支付，请勿重复支付，稍后重试将自动跳过支付')}`,
        icon: 'none',
        duration: 3500,
      })
    } else {
      Taro.showToast({ title: err?.message || t('报名失败'), icon: 'none' })
    }
  } finally {
    submitting.value = false
  }
}

const handleCheckIn = async () => {
  // P0-7: 需核销的活动，引导用户向组织者出示签到码（服务端同样会拒绝无码签到）
  if (myInfo.value?.verifyCode) {
    Taro.showModal({
      title: t('需组织者核销'),
      content: t('本活动签到需组织者核验，请向组织者出示您的签到码 ') + myInfo.value.verifyCode,
      showCancel: false,
      confirmText: t('知道了'),
    })
    return
  }
  try {
    await activityApi.checkIn(activityId.value)
    Taro.showToast({ title: t('签到成功'), icon: 'success' })
    // 签到成功后刷新本人报名记录（展示核销时间）
    myInfo.value = await activityApi.mySignUp(activityId.value).catch(() => myInfo.value)
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('签到失败'), icon: 'none' })
  }
}

/** P0-7: 组织者跳转核销页 */
const goVerify = () => {
  Taro.navigateTo({ url: `/package_misc/pages/activity-verify/index?activityId=${activityId.value}` })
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
          myInfo.value = null
          // V2-3修复: 取消报名后清掉已支付凭证 — 再次报名需重新支付，不能复用旧凭证跳过支付
          clearPaidVoucher()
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
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const d = new Date(dateStr.replace(' ', 'T'))
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

// 分享卡片：标题仅含活动名（超长截断 ≤40 字，未加载/空数据回退应用文案），path 带 activityId（落地页 useLoad 已接参）。
// 隐私红线（对齐 lottery 核销码约束）：签到码 verifyCode 与报名表单（姓名/手机号/备注）绝不进标题与 path。
const buildActivityShareTitle = (): string => {
  const title = (activity.value?.content || activity.value?.title || '').trim()
  if (!title) return t('肥哥校园 · 校园活动')
  const short = title.length > 20 ? `${title.slice(0, 20)}…` : title
  return `【活动】${short}`
}

useShareAppMessage(() => ({
  title: buildActivityShareTitle(),
  path: `/package_misc/pages/sign-up/index?activityId=${activityId.value}`,
}))
useShareTimeline(() => ({
  title: buildActivityShareTitle(),
  query: `activityId=${activityId.value}`,
}))
</script>

<style lang="scss">
.sign-up-page {
  min-height: 100vh; background: var(--bg-primary);
  &__loading, &__empty, &__ended { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__empty-text, &__ended-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
  &__content { padding: 16rpx; }
  &__info { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
  &__img { width: 100%; height: 240rpx; border-radius: 12rpx; margin-bottom: 16rpx; }
  &__title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__meta { display: flex; flex-wrap: wrap; gap: 24rpx; }
  &__meta-item { display: flex; flex-direction: column; gap: 4rpx; }
  &__meta-label { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__meta-value { font-size: var(--fs-28); color: var(--text-primary); font-weight: 600; }
  &__form { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
  &__form-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__form-item { margin-bottom: 20rpx; }
  &__form-label { font-size: var(--fs-26); color: var(--text-secondary); display: block; margin-bottom: 8rpx; }
  &__form-input { width: 100%; height: 72rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); box-sizing: border-box; }
  &__form-textarea { width: 100%; height: 120rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 16rpx 24rpx; font-size: var(--fs-28); box-sizing: border-box; }
  &__action { padding: 16rpx 0; }
  &__submit-btn { width: 100%; height: 88rpx; border-radius: 44rpx; background: var(--accent); color: #fff; font-size: var(--fs-32); border: none; }
  &__signed { display: flex; flex-direction: column; align-items: center; padding: 80rpx 0; gap: 24rpx; }
  &__signed-text { font-size: var(--fs-32); color: var(--success); font-weight: 600; }
  // P0-7: 签到码卡片 — 大字号便于现场出示
  &__code-card { width: 80%; display: flex; flex-direction: column; align-items: center; gap: 12rpx; padding: 32rpx 24rpx; background: rgba(79, 70, 229, 0.08); border-radius: 16rpx; box-sizing: border-box; }
  &__code-label { font-size: var(--fs-24); color: var(--accent-light); }
  &__code-value { font-size: var(--fs-72); font-weight: 700; color: var(--accent); letter-spacing: 12rpx; line-height: 1.2; }
  &__code-tip { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__code-done { font-size: var(--fs-24); color: var(--success); font-weight: 600; }
  &__checkin-btn { width: 60%; height: 80rpx; border-radius: 40rpx; background: #00b894; color: #fff; font-size: var(--fs-28); border: none; }
  &__checkin-btn--guide { background: var(--accent); }
  // P0-7/V5-R2-F2: 组织者核销入口（顶部常驻，不依赖已报名状态）
  &__owner-entry { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; display: flex; flex-direction: column; align-items: center; gap: 12rpx; }
  &__owner-tip { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__owner-btn { width: 60%; height: 80rpx; border-radius: 40rpx; background: var(--bg-card); color: var(--accent); font-size: var(--fs-28); border: 1rpx solid var(--accent); }
  &__cancel-btn { width: 60%; height: 80rpx; border-radius: 40rpx; background: var(--bg-card); color: var(--danger); font-size: var(--fs-28); border: 1rpx solid var(--danger); }
}
</style>
