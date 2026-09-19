<template>
  <view class="v2-sh-order">
    <view v-if="state === 'loading'" class="v2-sh-order__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-sh-order__phase v2-sh-order__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-sh-order__retry" @tap="load">重试</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-sh-order__phase">商品不存在或已下架</view>

    <!-- 未下单：商品摘要 + 下单表单 -->
    <view v-else-if="!order" class="v2-sh-order__panel">
      <view class="v2-sh-order__card">
        <text class="v2-sh-order__title">{{ listing?.title }}</text>
        <text class="v2-sh-order__price">{{ priceText }}</text>
        <text class="v2-sh-order__meta">卖家：{{ listing?.seller?.handle ?? '未知' }} · 成色 {{ listing?.conditionLevel ?? '-' }}</text>
      </view>
      <view class="v2-sh-order__card">
        <input v-model="pickupAddress" class="v2-sh-order__input" placeholder="自取地点（选填）" />
        <input v-model="remark" class="v2-sh-order__input" placeholder="给卖家留言（选填）" />
        <button
          class="v2-sh-order__primary"
          :disabled="state === 'submitting' || !listing"
          @tap="handleCreateOrder"
        >{{ state === 'submitting' ? '下单中…' : '提交订单' }}</button>
        <text v-if="feedback" class="v2-sh-order__error">{{ feedback }}</text>
        <text class="v2-sh-order__hint">下单金额取商品价（amountMinor=商品价），服务端不信任客户端改价。</text>
      </view>
    </view>

    <!-- 已下单：订单状态机 -->
    <view v-else class="v2-sh-order__panel">
      <view class="v2-sh-order__card">
        <text class="v2-sh-order__label">订单状态</text>
        <text class="v2-sh-order__state">{{ stateLabel }}</text>
        <text class="v2-sh-order__meta">金额：{{ orderPriceText }}</text>
        <text v-if="order.escrowReleased" class="v2-sh-order__meta">担保已放款</text>
      </view>

      <view v-if="payment" class="v2-sh-order__card">
        <text class="v2-sh-order__label">支付单</text>
        <text class="v2-sh-order__meta">支付状态：{{ paymentStatusText }}</text>
      </view>

      <!-- 支付态：仅 AWAITING_PAYMENT 可发起支付 -->
      <button
        v-if="order.state === 'AWAITING_PAYMENT'"
        class="v2-sh-order__primary"
        :disabled="state === 'submitting'"
        @tap="handlePay"
      >{{ state === 'submitting' ? '处理中…' : '去支付' }}</button>

      <!-- 已支付未发货：申请退款（取消） -->
      <button
        v-if="order.state === 'PAID' || (order.state === 'SHIPPED' && canRefund)"
        class="v2-sh-order__ghost"
        :disabled="state === 'submitting'"
        @tap="handleRefund"
      >{{ state === 'submitting' ? '处理中…' : '申请退款' }}</button>

      <!-- 卖家已发货：确认收货 -->
      <button
        v-if="order.state === 'SHIPPED'"
        class="v2-sh-order__primary"
        :disabled="state === 'submitting'"
        @tap="handleConfirm"
      >{{ state === 'submitting' ? '处理中…' : '确认收货' }}</button>

      <text v-if="feedback" :class="actionOk ? 'v2-sh-order__ok' : 'v2-sh-order__error'">{{ feedback }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：二手订单（下单 → 支付态 → 收货/退款）。
 * 契约约束：
 *  - 下单 amountMinor 必须等于商品价，服务端不信任客户端价格；
 *  - 下单/退款是资金写操作，api 模块已关掉静默重试（失败立刻反馈）；
 *  - 契约无"买家取消未支付订单"端点，未支付订单的退出路径是等待超时关单（服务端责任），
 *    已支付订单走退款端点，本页不做任何契约外的"取消"请求。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { createPayment, getPayment } from '../../services/api/money'
import type { PaymentOrder } from '../../services/api/money'
import {
  TRADE_PATHS,
  confirmSecondhandOrder,
  createSecondhandOrder,
  getListing,
  getSecondhandOrder,
  requestSecondhandRefund,
} from '../../services/api/trade'
import type { SecondhandListing, SecondhandOrder } from '../../services/api/trade'
import { errorTextOf, formatMoney, type PagePhase } from '../shared/page-utils'

const state = ref<PagePhase>('loading')
const errorText = ref('')
const feedback = ref('')
const actionOk = ref(false)
const listing = ref<SecondhandListing | null>(null)
const order = ref<SecondhandOrder | null>(null)
const payment = ref<PaymentOrder | null>(null)
const pickupAddress = ref('')
const remark = ref('')

const listingId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.id ?? ''
})

const priceText = computed(() => (listing.value ? formatMoney(listing.value.priceAmountMinor, listing.value.currency) : ''))
const orderPriceText = computed(() => (order.value ? formatMoney(order.value.amountMinor, order.value.currency) : ''))

const STATE_LABELS: Record<string, string> = {
  CREATED: '已创建',
  AWAITING_PAYMENT: '待支付',
  PAID: '已支付',
  SHIPPED: '已发货',
  CONFIRMED: '已确认',
  REFUND_REQUESTED: '退款中',
  REFUNDED: '已退款',
  COMPLETED: '已完成',
  CLOSED: '已关闭',
}
const stateLabel = computed(() => (order.value ? (STATE_LABELS[order.value.state] ?? order.value.state) : ''))

const PAYMENT_LABELS: Record<string, string> = {
  CREATED: '已创建',
  PAYING: '支付中',
  SUCCEEDED: '支付成功',
  FAILED: '支付失败',
  CLOSED: '已关闭',
  REFUNDED: '已全额退款',
  PARTIAL_REFUNDED: '已部分退款',
}
const paymentStatusText = computed(() => (payment.value ? (PAYMENT_LABELS[payment.value.status] ?? payment.value.status) : ''))

/** 已发货后是否还能申请退款：以服务端返回的退款事实为准，终态不可再退。 */
const canRefund = computed(() => order.value !== null && order.value.refundId === undefined)

async function load(): Promise<void> {
  if (!listingId.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  try {
    listing.value = await getListing(listingId.value)
    state.value = listing.value ? 'success' : 'empty'
  } catch (cause) {
    errorText.value = errorTextOf(cause, '商品加载失败')
    state.value = 'error'
  }
}

async function handleCreateOrder(): Promise<void> {
  if (!listing.value || state.value === 'submitting') return
  state.value = 'submitting'
  feedback.value = ''
  try {
    order.value = await createSecondhandOrder({
      listingId: listing.value.id,
      amountMinor: listing.value.priceAmountMinor,
      currency: listing.value.currency,
      ...(pickupAddress.value.trim() ? { pickupAddress: pickupAddress.value.trim() } : {}),
      ...(remark.value.trim() ? { remark: remark.value.trim() } : {}),
    }, { skipRetry: true })
    state.value = 'success'
  } catch (cause) {
    actionOk.value = false
    feedback.value = cause instanceof V2ApiError && cause.code === 'PAYMENT_ORDER_NOT_PAYABLE'
      ? '商品当前不可下单（可能已被锁定/售出）'
      : errorTextOf(cause, '下单失败，请稍后重试')
    state.value = 'success'
  }
}

async function handlePay(): Promise<void> {
  if (!order.value || state.value === 'submitting') return
  state.value = 'submitting'
  feedback.value = ''
  try {
    payment.value = await createPayment({
      bizType: 'SECONDHAND',
      bizId: order.value.id,
      amountMinor: order.value.amountMinor,
      currency: order.value.currency,
      channel: 'WECHAT',
    }, { skipRetry: true })
    actionOk.value = true
    feedback.value = '支付单已创建，状态以服务端回调为准'
    order.value = await getSecondhandOrder(order.value.id)
    if (payment.value && payment.value.status === 'SUCCEEDED') {
      payment.value = await getPayment(payment.value.id)
    }
    state.value = 'success'
  } catch (cause) {
    actionOk.value = false
    feedback.value = errorTextOf(cause, '支付发起失败，请稍后重试')
    state.value = 'success'
  }
}

async function handleRefund(): Promise<void> {
  if (!order.value || state.value === 'submitting') return
  state.value = 'submitting'
  feedback.value = ''
  try {
    order.value = await requestSecondhandRefund(order.value.id, {
      refundAmountMinor: order.value.amountMinor,
      currency: order.value.currency,
      reason: 'CHANGE_MIND',
    }, { skipRetry: true })
    actionOk.value = true
    feedback.value = '退款申请已提交'
    state.value = 'success'
  } catch (cause) {
    actionOk.value = false
    feedback.value = cause instanceof V2ApiError && cause.code === 'REFUND_ALREADY_FINAL'
      ? '退款已办结，不能重复申请'
      : errorTextOf(cause, '退款申请失败，请稍后重试')
    state.value = 'success'
  }
}

async function handleConfirm(): Promise<void> {
  if (!order.value || state.value === 'submitting') return
  state.value = 'submitting'
  feedback.value = ''
  try {
    order.value = await confirmSecondhandOrder(order.value.id, { skipRetry: true })
    actionOk.value = true
    feedback.value = '已确认收货'
    state.value = 'success'
  } catch (cause) {
    actionOk.value = false
    feedback.value = errorTextOf(cause, '确认收货失败，请稍后重试')
    state.value = 'success'
  }
}

defineExpose({
  state,
  errorText,
  feedback,
  actionOk,
  listing,
  order,
  payment,
  stateLabel,
  paymentStatusText,
  canRefund,
  pickupAddress,
  remark,
  load,
  handleCreateOrder,
  handlePay,
  handleRefund,
  handleConfirm,
  TRADE_PATHS,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-sh-order {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase { padding: 120rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__panel { display: flex; flex-direction: column; gap: 24rpx; }
  &__card {
    background: #fff; border-radius: 16rpx; padding: 32rpx;
    display: flex; flex-direction: column; gap: 16rpx;
  }
  &__title { font-size: 34rpx; font-weight: 700; color: #1f2329; }
  &__price { font-size: 40rpx; font-weight: 700; color: #d03050; }
  &__label { font-size: 26rpx; color: #646a73; }
  &__state { font-size: 36rpx; font-weight: 700; color: #1f2329; }
  &__meta { font-size: 26rpx; color: #646a73; }
  &__input {
    height: 80rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__primary {
    height: 84rpx; line-height: 84rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__ghost {
    height: 84rpx; line-height: 84rpx; background: #fff; color: #d03050;
    border: 2rpx solid #d03050; border-radius: 12rpx; font-size: 30rpx;
  }
  &__error { font-size: 26rpx; color: #d03050; }
  &__ok { font-size: 26rpx; color: #18a058; }
  &__hint { font-size: 24rpx; color: #8f959e; }
  &__retry { margin-top: 16rpx; }
}
</style>
