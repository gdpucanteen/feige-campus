<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-epub">
    <view class="v2-epub__head">
      <text class="v2-epub__title">发布跑腿</text>
      <text class="v2-epub__sub">填写取送信息发布悬赏，接单广场只展示已支付订单；支付托管接入前你的订单会保持"待支付"。</text>
    </view>

    <view class="v2-epub__form">
      <view class="v2-epub__field">
        <text class="v2-epub__label">取货地点</text>
        <input v-model="pickUpPoint" class="v2-epub__input" placeholder="如：一号宿舍楼菜鸟驿站" :maxlength="120" />
      </view>

      <view class="v2-epub__field">
        <text class="v2-epub__label">送达地点</text>
        <input v-model="deliverToPoint" class="v2-epub__input" placeholder="如：图书馆二楼自习区" :maxlength="120" />
      </view>

      <view class="v2-epub__field">
        <text class="v2-epub__label">期望完成时限</text>
        <view class="v2-epub__chips">
          <text
            v-for="opt in WINDOW_OPTIONS"
            :key="opt.hours"
            class="v2-epub__chip"
            :class="{ 'v2-epub__chip--active': windowHours === opt.hours }"
            @tap="windowHours = opt.hours"
          >{{ opt.label }}</text>
        </view>
        <text class="v2-epub__hint">服务时段：{{ windowText }}</text>
      </view>

      <view class="v2-epub__field">
        <text class="v2-epub__label">预估距离</text>
        <view class="v2-epub__chips">
          <text
            v-for="opt in DISTANCE_OPTIONS"
            :key="opt.meters"
            class="v2-epub__chip"
            :class="{ 'v2-epub__chip--active': distanceMeters === opt.meters }"
            @tap="distanceMeters = opt.meters"
          >{{ opt.label }}</text>
        </view>
        <text class="v2-epub__hint">距离是给骑手的参考信息，不影响费用</text>
      </view>

      <view class="v2-epub__field">
        <text class="v2-epub__label">跑腿费（元）</text>
        <input v-model="feeYuanText" class="v2-epub__input" type="digit" placeholder="如：12 或 12.50" />
        <text class="v2-epub__hint">{{ feeHint }}</text>
      </view>
    </view>

    <text v-if="submitError" class="v2-epub__error">{{ submitError }}</text>

    <button class="v2-epub__submit" :disabled="submitting" @tap="submit">
      {{ submitting ? '发布中…' : '发布跑腿单' }}
    </button>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { createErrandOrder } from '../../services/api/trade'
import type { ErrandOrder } from '../../services/api/trade'
import { errorTextOf, formatDateTime } from '../../pages/shared/page-utils'
import { useFontScale } from '../../shared/theme'

/**
 * 发布跑腿单（POST /api/v2/errand/orders，契约 201 = UNPAID 待支付）。
 * 契约约束：
 *  - 币种锁 CNY：页面收"元"、提交前换算成 feeAmountMinor（分），必须为正；
 *  - 服务时段由"现在 + 时限档"推导（serviceWindowStart/End 必填），距离是参考值不是计费依据；
 *  - 履约策略快照/租户/发布者全部服务端裁决：本校未发布履约策略 503 CAPABILITY_NOT_CONFIGURED，
 *    如实呈现"本校尚未开通"，绝不伪装发布成功；
 *  - 支付渠道接入前订单保持 UNPAID，不会进入接单广场：发布成功后跳订单详情并明示待支付状态。
 */
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const WINDOW_OPTIONS = [
  { hours: 2, label: '2 小时内' },
  { hours: 4, label: '4 小时内' },
  { hours: 8, label: '今天内' },
  { hours: 24, label: '24 小时内' },
] as const

const DISTANCE_OPTIONS = [
  { meters: 500, label: '500 米' },
  { meters: 1000, label: '1 公里' },
  { meters: 2000, label: '2 公里' },
  { meters: 5000, label: '5 公里' },
] as const

/**
 * campusId 是领域必填的归属标识（UUIDv7），当前尚无校区实体/接口：
 * 用学校级固定标识占位（区域闸对未配置区域的校园放行），校区实体落地后换成真实来源/选择器。
 */
const CAMPUS_ID = '01900000-0000-7000-8000-000000000001'

const pickUpPoint = ref('')
const deliverToPoint = ref('')
const windowHours = ref<number>(2)
const distanceMeters = ref<number>(1000)
const feeYuanText = ref('')
const submitting = ref(false)
const submitError = ref('')

const windowText = computed(() => {
  const start = new Date()
  const end = new Date(start.getTime() + windowHours.value * 3_600_000)
  return `${formatDateTime(start.toISOString())} ~ ${formatDateTime(end.toISOString())}`
})

const feeMinor = computed<number | null>(() => {
  const text = feeYuanText.value.trim()
  if (!text) return null
  const yuan = Number(text)
  if (!Number.isFinite(yuan) || yuan <= 0) return null
  const minor = Math.round(yuan * 100)
  return minor >= 1 ? minor : null
})

const feeHint = computed(() => {
  if (feeMinor.value === null) return '金额必须大于 0，最多两位小数'
  return `将发布 ¥${(feeMinor.value / 100).toFixed(2)} 悬赏（CNY，平台担保）`
})

function validate(): string {
  if (!pickUpPoint.value.trim()) return '请填写取货地点'
  if (!deliverToPoint.value.trim()) return '请填写送达地点'
  if (feeMinor.value === null) return '请填写有效的跑腿费（大于 0 元）'
  return ''
}

async function submit(): Promise<void> {
  if (submitting.value) return
  const invalid = validate()
  if (invalid) {
    submitError.value = invalid
    return
  }
  submitting.value = true
  submitError.value = ''
  const start = new Date()
  const end = new Date(start.getTime() + windowHours.value * 3_600_000)
  try {
    const order: ErrandOrder = await createErrandOrder({
      campusId: CAMPUS_ID,
      pickUpPoint: pickUpPoint.value.trim(),
      deliverToPoint: deliverToPoint.value.trim(),
      serviceWindowStart: start.toISOString(),
      serviceWindowEnd: end.toISOString(),
      feeAmountMinor: feeMinor.value as number,
      distanceMeters: distanceMeters.value,
      requiredRiderTier: 1,
      currency: 'CNY',
    })
    void Taro.showToast({ title: '发布成功', icon: 'success' })
    // 详情页如实显示 UNPAID 待支付；支付托管接入前不入接单广场
    setTimeout(() => {
      void Taro.redirectTo({ url: `/v2/pages-trade/errand-order/index?id=${order.id}` })
    }, 600)
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 503) {
      submitError.value = '本校尚未开通跑腿发单，请联系学校管理员'
    } else if (cause instanceof V2ApiError && cause.code === 'VALIDATION_FAILED') {
      submitError.value = cause.message || '填写信息未通过校验，请检查后重试'
    } else if (cause instanceof V2ApiError && cause.httpStatus === 401) {
      submitError.value = '登录已过期，请重新登录后再发布'
    } else {
      submitError.value = errorTextOf(cause, '发布失败，请稍后重试')
    }
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.v2-epub {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 32rpx 28rpx calc(80rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 28rpx;

  &__head { display: flex; flex-direction: column; gap: 10rpx; }
  &__title { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__sub { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__form {
    display: flex; flex-direction: column; gap: 26rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    padding: 30rpx;
  }
  &__field { display: flex; flex-direction: column; gap: 12rpx; }
  &__label { font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__input {
    height: 84rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__chips { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__chip {
    padding: 14rpx 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
    font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
    transition: all 120ms ease;
    &--active {
      background: var(--feige-primary-soft);
      border-color: var(--feige-primary);
      color: var(--feige-primary);
      font-weight: 600;
    }
  }
  &__hint { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__error { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); line-height: 1.5; }
  &__submit {
    height: 92rpx; line-height: 92rpx;
    background: var(--feige-text); color: var(--feige-bg);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700;
    box-shadow: 0 12rpx 28rpx rgba(79, 70, 229, 0.32);
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
}
</style>
