<template>
  <view class="v2-errand">
    <view v-if="state === 'loading'" class="v2-errand__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-errand__phase v2-errand__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-errand__retry" @tap="loadExisting">重试</button>
    </view>

    <!-- 未有订单：发布跑腿单表单 -->
    <view v-else-if="!order" class="v2-errand__panel">
      <view class="v2-errand__card">
        <text class="v2-errand__section">发布跑腿单</text>
        <view class="v2-errand__kinds">
          <text
            v-for="option in SERVICE_OPTIONS"
            :key="option.value"
            class="v2-errand__kind"
            :class="{ 'v2-errand__kind--active': form.serviceType === option.value }"
            @tap="form.serviceType = option.value"
          >{{ option.label }}</text>
        </view>
        <input v-model="form.pickupLocation" class="v2-errand__input" placeholder="取件地点（必填）" />
        <input v-model="form.dropoffLocation" class="v2-errand__input" placeholder="送件地点（必填）" />
        <input v-model="rewardYuanText" class="v2-errand__input" type="digit" placeholder="悬赏金额（元，必填）" />
        <button
          class="v2-errand__primary"
          :disabled="state === 'submitting' || !canCreate"
          @tap="handleCreate"
        >{{ state === 'submitting' ? '发布中…' : '发布跑腿单' }}</button>
        <text v-if="feedback" class="v2-errand__error">{{ feedback }}</text>
      </view>
    </view>

    <!-- 订单详情：按角色 + 服务端状态渲染动作 -->
    <view v-else class="v2-errand__panel">
      <view class="v2-errand__card">
        <text class="v2-errand__label">订单状态</text>
        <text class="v2-errand__state">{{ stateLabel }}</text>
        <text class="v2-errand__meta">悬赏：{{ rewardText }}</text>
        <text v-if="order.pickupCode" class="v2-errand__meta">取件码：{{ order.pickupCode }}（仅双方可见）</text>
      </view>

      <!-- 发布者：未完成前可取消 -->
      <view v-if="role === 'PUBLISHER' && publisherCanCancel" class="v2-errand__card">
        <view class="v2-errand__row" @tap="cancelReason = cancelReason === 'PUBLISHER_CANCEL' ? '' : 'PUBLISHER_CANCEL'">
          <text>{{ cancelReason === 'PUBLISHER_CANCEL' ? '☑' : '☐' }} 我要取消（原因：发布者取消）</text>
        </view>
        <button class="v2-errand__ghost" :disabled="state === 'submitting'" @tap="handleCancel">取消订单</button>
      </view>

      <!-- 骑手：OPEN 可接单 -->
      <button
        v-if="role === 'RIDER' && order.state === 'OPEN'"
        class="v2-errand__primary"
        :disabled="state === 'submitting'"
        @tap="handleAccept"
      >{{ state === 'submitting' ? '处理中…' : '抢单' }}</button>

      <!-- 骑手：ACCEPTED → 取件 -->
      <view v-if="role === 'RIDER' && order.state === 'ACCEPTED'" class="v2-errand__card">
        <input v-model="pickupCode" class="v2-errand__input" placeholder="取件码" />
        <button class="v2-errand__primary" :disabled="state === 'submitting' || !pickupCode.trim()" @tap="handlePickup">
          {{ state === 'submitting' ? '处理中…' : '确认取件' }}
        </button>
      </view>

      <!-- 骑手：PICKED_UP → 送达（凭证 MediaID） -->
      <view v-if="role === 'RIDER' && order.state === 'PICKED_UP'" class="v2-errand__card">
        <input v-model="proofMediaId" class="v2-errand__input" placeholder="送达凭证 MediaID" />
        <button class="v2-errand__primary" :disabled="state === 'submitting' || !proofMediaId.trim()" @tap="handleDeliver">
          {{ state === 'submitting' ? '处理中…' : '确认送达' }}
        </button>
      </view>

      <!-- 骑手：DELIVERED → 完成 -->
      <button
        v-if="role === 'RIDER' && order.state === 'DELIVERED'"
        class="v2-errand__primary"
        :disabled="state === 'submitting'"
        @tap="handleComplete"
      >{{ state === 'submitting' ? '处理中…' : '完成订单' }}</button>

      <text v-if="feedback" :class="actionOk ? 'v2-errand__ok' : 'v2-errand__error'">{{ feedback }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：跑腿订单（发布者下单/取消 + 骑手接单/取件/送达/完成）。
 * 角色与动作可操作性全部来自服务端返回的订单状态（state），客户端不做本地裁决；
 * 抢单并发由服务端 CAS 裁决，ERRAND_ALREADY_TAKEN 等稳定码有专门文案。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import {
  TRADE_PATHS,
  acceptErrandOrder,
  cancelErrandOrder,
  completeErrandOrder,
  createErrandOrder,
  deliverErrandOrder,
  listErrandOrders,
  pickupErrandOrder,
} from '../../services/api/trade'
import type { ErrandOrder } from '../../services/api/trade'
import { errorTextOf, formatMoney, type PagePhase } from '../shared/page-utils'

type ErrandOrderCreateInput = components['schemas']['ErrandOrderCreateRequest']
type OrderCancelInput = components['schemas']['OrderCancelRequest']

const SERVICE_OPTIONS: { value: NonNullable<ErrandOrderCreateInput['serviceType']>; label: string }[] = [
  { value: 'PICKUP_PACKAGE', label: '取快递' },
  { value: 'DELIVER_PACKAGE', label: '送快递' },
  { value: 'BUY_ERRAND', label: '帮买' },
  { value: 'QUEUE', label: '排队' },
  { value: 'OTHER', label: '其他' },
]

const state = ref<PagePhase>('loading')
const errorText = ref('')
const feedback = ref('')
const actionOk = ref(false)
const role = ref<'PUBLISHER' | 'RIDER'>('PUBLISHER')
const order = ref<ErrandOrder | null>(null)

const form = ref({
  serviceType: 'PICKUP_PACKAGE' as NonNullable<ErrandOrderCreateInput['serviceType']>,
  pickupLocation: '',
  dropoffLocation: '',
})
/** 悬赏只允许整数元输入，落库为 *Minor 整数，不做浮点运算。 */
const rewardYuanText = ref('')
const pickupCode = ref('')
const proofMediaId = ref('')
const cancelReason = ref('')

const orderId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.id ?? ''
})
const roleParam = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.role === 'RIDER' ? 'RIDER' : 'PUBLISHER'
})

const rewardMinor = computed(() => {
  const trimmed = rewardYuanText.value.trim()
  if (!/^\d+$/.test(trimmed)) return -1
  return Number(trimmed) * 100
})
const canCreate = computed(() =>
  form.value.pickupLocation.trim().length > 0
  && form.value.dropoffLocation.trim().length > 0
  && rewardMinor.value >= 0)

const rewardText = computed(() => (order.value ? formatMoney(order.value.rewardAmountMinor, order.value.currency) : ''))

const STATE_LABELS: Record<string, string> = {
  CREATED: '已创建',
  AWAITING_PAYMENT: '待支付',
  PAID: '已支付',
  OPEN: '待接单',
  ACCEPTED: '已接单',
  PICKED_UP: '已取件',
  DELIVERED: '已送达',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
}
const stateLabel = computed(() => (order.value ? (STATE_LABELS[order.value.state] ?? order.value.state) : ''))

/** 服务端状态裁决：终态与骑手已接单后发布者不可取消。 */
const publisherCanCancel = computed(() => {
  if (!order.value) return false
  return ['CREATED', 'AWAITING_PAYMENT', 'PAID', 'OPEN'].includes(order.value.state)
})

/**
 * 契约没有"单个跑腿订单 GET"端点：详情按 id 从"我的订单"列表（role 过滤 + 游标翻页）定位，
 * 不发明契约外路径。
 */
async function locateOrder(id: string): Promise<ErrandOrder | null> {
  let cursor: string | null = null
  for (let page = 0; page < 5; page += 1) {
    const result = await listErrandOrders({ role: roleParam.value, limit: 50, ...(cursor ? { cursor } : {}) })
    const hit = result.items.find((item) => item.id === id)
    if (hit) return hit
    if (!result.hasMore || !result.nextCursor) return null
    cursor = result.nextCursor
  }
  return null
}

async function loadExisting(): Promise<void> {
  if (!orderId.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  role.value = roleParam.value
  try {
    order.value = await locateOrder(orderId.value)
    state.value = order.value ? 'success' : 'empty'
  } catch (cause) {
    errorText.value = errorTextOf(cause, '订单加载失败')
    state.value = 'error'
  }
}

async function handleCreate(): Promise<void> {
  if (!canCreate.value || state.value === 'submitting') return
  state.value = 'submitting'
  feedback.value = ''
  try {
    const payload: ErrandOrderCreateInput = {
      serviceType: form.value.serviceType,
      pickupLocation: form.value.pickupLocation.trim(),
      dropoffLocation: form.value.dropoffLocation.trim(),
      rewardAmountMinor: rewardMinor.value,
      currency: 'CNY',
    }
    order.value = await createErrandOrder(payload, { skipRetry: true })
    role.value = 'PUBLISHER'
    state.value = 'success'
    Taro.showToast({ title: '发布成功', icon: 'success' })
  } catch (cause) {
    actionOk.value = false
    feedback.value = errorTextOf(cause, '发布失败，请稍后重试')
    state.value = 'empty'
  }
}

async function runAction(action: () => Promise<ErrandOrder>, okText: string, fallbackError: string): Promise<void> {
  if (state.value === 'submitting') return
  state.value = 'submitting'
  feedback.value = ''
  try {
    order.value = await action()
    actionOk.value = true
    feedback.value = okText
    state.value = 'success'
  } catch (cause) {
    actionOk.value = false
    if (cause instanceof V2ApiError && cause.code === 'ERRAND_ALREADY_TAKEN') {
      feedback.value = '手慢了，该单已被其他骑手接走'
    } else if (cause instanceof V2ApiError && cause.code === 'TRADE_STATE_TRANSITION_DENIED') {
      feedback.value = '订单状态已变化，请刷新后查看最新状态'
    } else {
      feedback.value = errorTextOf(cause, fallbackError)
    }
    state.value = 'success'
  }
}

function handleAccept(): Promise<void> {
  if (!order.value) return Promise.resolve()
  return runAction(() => acceptErrandOrder(order.value!.id, { skipRetry: true }), '接单成功', '接单失败，请稍后重试')
}

function handlePickup(): Promise<void> {
  if (!order.value || !pickupCode.value.trim()) return Promise.resolve()
  return runAction(
    () => pickupErrandOrder(order.value!.id, { pickupCode: pickupCode.value.trim() }, { skipRetry: true }),
    '取件成功',
    '取件失败，请核对取件码',
  )
}

function handleDeliver(): Promise<void> {
  if (!order.value || !proofMediaId.value.trim()) return Promise.resolve()
  return runAction(
    () => deliverErrandOrder(order.value!.id, { proofMediaIds: [proofMediaId.value.trim()] }, { skipRetry: true }),
    '送达已登记',
    '送达登记失败，请稍后重试',
  )
}

function handleComplete(): Promise<void> {
  if (!order.value) return Promise.resolve()
  return runAction(() => completeErrandOrder(order.value!.id, { skipRetry: true }), '订单已完成', '完成失败，请稍后重试')
}

function handleCancel(): Promise<void> {
  if (!order.value || !cancelReason.value) return Promise.resolve()
  const body: OrderCancelInput = { reason: 'PUBLISHER_CANCEL' }
  return runAction(() => cancelErrandOrder(order.value!.id, body, { skipRetry: true }), '订单已取消', '取消失败，请稍后重试')
}

defineExpose({
  state,
  errorText,
  feedback,
  actionOk,
  role,
  order,
  form,
  rewardYuanText,
  rewardMinor,
  canCreate,
  stateLabel,
  publisherCanCancel,
  pickupCode,
  proofMediaId,
  loadExisting,
  handleCreate,
  handleAccept,
  handlePickup,
  handleDeliver,
  handleComplete,
  handleCancel,
  TRADE_PATHS,
})

onMounted(() => {
  void loadExisting()
})
</script>

<style lang="scss">
.v2-errand {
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
  &__section { font-size: 32rpx; font-weight: 700; color: #1f2329; }
  &__label { font-size: 26rpx; color: #646a73; }
  &__state { font-size: 36rpx; font-weight: 700; color: #1f2329; }
  &__meta { font-size: 26rpx; color: #646a73; }
  &__kinds { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__kind {
    padding: 8rpx 28rpx; border-radius: 999rpx; background: #fff;
    border: 2rpx solid #e5e6eb; font-size: 26rpx; color: #4e5969;
    &--active { background: #4f46e5; border-color: #4f46e5; color: #fff; }
  }
  &__input {
    height: 80rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__row { font-size: 26rpx; color: #4f46e5; }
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
  &__retry { margin-top: 16rpx; }
}
</style>
