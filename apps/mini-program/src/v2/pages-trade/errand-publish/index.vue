<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-epub">
    <view class="v2-epub__head">
      <text class="v2-epub__title">发布跑腿</text>
      <text class="v2-epub__sub">填写路线、物品和价格发布悬赏，接单广场只展示已支付订单；支付托管接入前你的订单会保持"待支付"。</text>
    </view>

    <view class="v2-epub__card">
      <text class="v2-epub__section">路线</text>
      <view class="v2-epub__field">
        <text class="v2-epub__label">取货地点</text>
        <view class="v2-epub__addr-row">
          <input v-model="pickUpPoint" class="v2-epub__input v2-epub__input--addr" placeholder="如：一号宿舍楼菜鸟驿站" :maxlength="120" />
          <text class="v2-epub__addr-btn" @tap="openAddressPicker('pickup')">地址簿</text>
        </view>
      </view>

      <view class="v2-epub__swap" @tap="swapPoints">
        <view class="v2-epub__swap-icon">⇅</view>
        <text class="v2-epub__swap-text">交换取/送</text>
      </view>

      <view class="v2-epub__field">
        <text class="v2-epub__label">送达地点</text>
        <view class="v2-epub__addr-row">
          <input v-model="deliverToPoint" class="v2-epub__input v2-epub__input--addr" placeholder="如：图书馆二楼自习区" :maxlength="120" />
          <text class="v2-epub__addr-btn" @tap="openAddressPicker('dropoff')">地址簿</text>
        </view>
      </view>
    </view>

    <view class="v2-epub__card">
      <text class="v2-epub__section">物品信息<i class="v2-epub__req">*</i></text>
      <view class="v2-epub__chips">
        <text
          v-for="t in ITEM_TYPES"
          :key="t.value"
          class="v2-epub__chip"
          :class="{ 'v2-epub__chip--active': itemType === t.value }"
          @tap="itemType = t.value"
        >{{ t.label }}</text>
      </view>
      <view class="v2-epub__field">
        <text class="v2-epub__label">物品描述</text>
        <input v-model="itemDescription" class="v2-epub__input" placeholder="选填，如：一杯热奶茶，请勿倒置" :maxlength="120" />
      </view>
      <view class="v2-epub__field">
        <text class="v2-epub__label">价值声明（元）</text>
        <input v-model="itemValueYuanText" class="v2-epub__input" type="digit" placeholder="选填，如：25" />
        <text class="v2-epub__hint">仅作丢损参考，平台不提供保价；超过 ¥5000 的物品请勿委托配送。</text>
      </view>
    </view>

    <view class="v2-epub__card">
      <text class="v2-epub__section">送达要求<i class="v2-epub__req">*</i></text>
      <view class="v2-epub__chips">
        <text
          v-for="opt in WINDOW_OPTIONS"
          :key="opt.hours"
          class="v2-epub__chip"
          :class="{ 'v2-epub__chip--active': windowHours === opt.hours }"
          @tap="windowHours = opt.hours"
        >{{ opt.label }}</text>
      </view>
      <text class="v2-epub__hint">
        发单时间 {{ formatDateTime(new Date().toISOString()) }}；要求 {{ requiredDeliveryText }} 前送达（超时可被骑手拒接/申诉）
      </text>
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
        <text class="v2-epub__hint">给骑手的参考信息：距离越远，越建议参考下方参考价定价。</text>
      </view>
    </view>

    <view class="v2-epub__card">
      <text class="v2-epub__section">价格声明<i class="v2-epub__req">*</i></text>
      <view class="v2-epub__field">
        <text class="v2-epub__label">悬赏金额（元）</text>
        <input v-model="feeYuanText" class="v2-epub__input" type="digit" placeholder="如：12 或 12.50" />
        <text class="v2-epub__hint">{{ feeHint }}</text>
      </view>
      <text class="v2-epub__hint">{{ suggestedFeeText }}</text>
    </view>

    <text v-if="submitError" class="v2-epub__error">{{ submitError }}</text>

    <button class="v2-epub__submit" :disabled="submitting" @tap="submit">
      {{ submitting ? '发布中…' : '发布跑腿单' }}
    </button>

    <FeigeAddressPicker :visible="addressPickerVisible" @close="addressPickerVisible = false" @select="onAddressPicked" />
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { createErrandOrder } from '../../services/api/trade'
import type { AddressBookEntry, ErrandOrder } from '../../services/api/trade'
import { errorTextOf, formatDateTime } from '../../pages/shared/page-utils'
import { useFontScale } from '../../shared/theme'
import FeigeAddressPicker from '../../pages/shared/FeigeAddressPicker.vue'

/**
 * 发布跑腿单（POST /api/v2/errand/orders，契约 201 = UNPAID 待支付）。
 * 下单信息完备性口径（对标美团发单的"物品/价格/送达要求"，只做普通配送）：
 *  - 物品类型必填（契约受控词表），价值声明选填——仅作丢损参考，平台不提供保价；
 *  - 价格声明（悬赏）发单人自主定价，起送价 ¥2 服务端强制（低于 400 VALIDATION_FAILED）；
 *  - "送达要求"= serviceWindowEnd（发单时冻结的绝对时限），页面同时展示发单时间与要求送达时间；
 *  - 履约策略快照/租户/发布者全部服务端裁决：本校未发布履约策略 503 如实呈现；
 *  - 支付渠道接入前订单保持 UNPAID：发布成功后跳订单详情并明示待支付状态。
 */
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

/** 起送价（与后端 ErrandApplicationService.MIN_FEE_MINOR 同一口径，¥2）。 */
const MIN_FEE_YUAN = 2

/** 单笔悬赏上限（与后端 ErrandApplicationService.MAX_FEE_MINOR 同一口径，¥5000）。 */
const MAX_FEE_YUAN = 5000

const ITEM_TYPES = [
  { value: 'CATERING', label: '餐饮外卖' },
  { value: 'DOCUMENT', label: '文件' },
  { value: 'FRESH', label: '生鲜' },
  { value: 'CAKE', label: '蛋糕' },
  { value: 'FLOWER', label: '鲜花' },
  { value: 'DIGITAL', label: '数码' },
  { value: 'CLOTHING', label: '服饰' },
  { value: 'EXPRESS', label: '帮取快递' },
  { value: 'OTHER', label: '其他' },
] as const

const WINDOW_OPTIONS = [
  { hours: 2, label: '2 小时内' },
  { hours: 4, label: '4 小时内' },
  { hours: 8, label: '今天内' },
  { hours: 24, label: '24 小时内' },
] as const

/**
 * 预估距离档与参考价一一对应（公开透明的简单口径：近距离 ¥3 起，每满 1 公里 +¥1）。
 * 参考价只是发单建议，悬赏金额最终由发单人自主定价；服务端只强制起送价 ¥2。
 */
const DISTANCE_OPTIONS = [
  { meters: 500, label: '500 米', suggestedYuan: 3 },
  { meters: 1000, label: '1 公里', suggestedYuan: 4 },
  { meters: 2000, label: '2 公里', suggestedYuan: 5 },
  { meters: 5000, label: '5 公里', suggestedYuan: 8 },
] as const

/**
 * campusId 是领域必填的归属标识（UUIDv7），当前尚无校区实体/接口：
 * 用学校级固定标识占位（区域闸对未配置区域的校园放行），校区实体落地后换成真实来源/选择器。
 */
const CAMPUS_ID = '01900000-0000-7000-8000-000000000001'

const pickUpPoint = ref('')
const deliverToPoint = ref('')
type ItemTypeValue = (typeof ITEM_TYPES)[number]['value']
const itemType = ref<ItemTypeValue | ''>('')
const itemDescription = ref('')
const itemValueYuanText = ref('')
const windowHours = ref<number>(2)
const distanceMeters = ref<number>(1000)
const feeYuanText = ref('')
const submitting = ref(false)
const submitError = ref('')

// ---------- 地址簿（对标美团跑腿：取/送两点都可从地址簿带入，支持一键交换） ----------

const addressPickerVisible = ref(false)
const addressPickerSlot = ref<'pickup' | 'dropoff'>('pickup')

function openAddressPicker(slot: 'pickup' | 'dropoff'): void {
  addressPickerSlot.value = slot
  addressPickerVisible.value = true
}

/** 选中地址 → 文本快照写入对应输入框（订单契约只收地点文本，联系人由履约联系方式窗口按需可见）。 */
function onAddressPicked(entry: AddressBookEntry): void {
  const text = entry.doorDetail ? `${entry.pointName} ${entry.doorDetail}` : entry.pointName
  const trimmed = text.slice(0, 120)
  if (addressPickerSlot.value === 'pickup') pickUpPoint.value = trimmed
  else deliverToPoint.value = trimmed
  addressPickerVisible.value = false
}

function swapPoints(): void {
  const pickup = pickUpPoint.value
  pickUpPoint.value = deliverToPoint.value
  deliverToPoint.value = pickup
}

// ---------- 本地草稿（参照二手发布页：字段级存取，发布成功即清；时限/距离不落草稿——它们是"这次下单的当下选择"） ----------

const DRAFT_STORAGE_KEY = 'v2:errand:publish:draft'

type ErrandPublishDraft = {
  pickUpPoint: string
  deliverToPoint: string
  itemType: string
  itemDescription: string
  itemValueYuanText: string
  feeYuanText: string
}

function draftFields(): ErrandPublishDraft {
  return {
    pickUpPoint: pickUpPoint.value,
    deliverToPoint: deliverToPoint.value,
    itemType: itemType.value,
    itemDescription: itemDescription.value,
    itemValueYuanText: itemValueYuanText.value,
    feeYuanText: feeYuanText.value,
  }
}

function restoreDraft(): void {
  let draft: unknown
  try {
    draft = JSON.parse(String(Taro.getStorageSync?.(DRAFT_STORAGE_KEY) ?? '')) as unknown
  } catch {
    return
  }
  if (draft === null || typeof draft !== 'object') return
  const source = draft as Record<string, unknown>
  const text = (key: string): string => (typeof source[key] === 'string' ? (source[key] as string) : '')
  pickUpPoint.value = text('pickUpPoint')
  deliverToPoint.value = text('deliverToPoint')
  if (ITEM_TYPES.some((t) => t.value === source.itemType)) itemType.value = source.itemType as ItemTypeValue
  itemDescription.value = text('itemDescription')
  itemValueYuanText.value = text('itemValueYuanText')
  feeYuanText.value = text('feeYuanText')
}

function clearDraft(): void {
  Taro.removeStorageSync?.(DRAFT_STORAGE_KEY)
}

watch([pickUpPoint, deliverToPoint, itemType, itemDescription, itemValueYuanText, feeYuanText], () => {
  Taro.setStorageSync?.(DRAFT_STORAGE_KEY, JSON.stringify(draftFields()))
})

onMounted(restoreDraft)

// ---------- 时间与金额的展示口径 ----------

function windowEndAt(hours: number): Date {
  return new Date(Date.now() + hours * 3_600_000)
}

const requiredDeliveryText = computed(() => formatDateTime(windowEndAt(windowHours.value).toISOString()))

const itemValueMinor = computed<number | null>(() => {
  const text = itemValueYuanText.value.trim()
  if (!text) return null
  const yuan = Number(text)
  if (!Number.isFinite(yuan) || yuan < 0) return null
  return Math.round(yuan * 100)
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
  if (feeMinor.value === null) return `金额必须大于 0，起送价 ¥${MIN_FEE_YUAN}，最多两位小数`
  if (feeMinor.value < MIN_FEE_YUAN * 100) return `低于起送价 ¥${MIN_FEE_YUAN}，骑手接单广场不会展示该悬赏`
  if (feeMinor.value > MAX_FEE_YUAN * 100) return `超过单笔上限 ¥${MAX_FEE_YUAN}，请拆分下单`
  return `预估支付 ¥${(feeMinor.value / 100).toFixed(2)}（CNY，平台担保；发布后骑手按此金额接单）`
})

const suggestedFeeText = computed(() => {
  const option = DISTANCE_OPTIONS.find((item) => item.meters === distanceMeters.value) ?? DISTANCE_OPTIONS[1]
  return `参考价 ¥${option.suggestedYuan}（按预估距离估算，最终由你定价）`
})

function validate(): string {
  if (!pickUpPoint.value.trim()) return '请填写取货地点'
  if (!deliverToPoint.value.trim()) return '请填写送达地点'
  if (!itemType.value) return '请选择物品类型'
  if (itemValueYuanText.value.trim() && itemValueMinor.value === null) return '价值声明须为不小于 0 的金额'
  if (itemValueMinor.value !== null && itemValueMinor.value > 500_000) return '价值声明不得超过 ¥5000'
  if (feeMinor.value === null) return '请填写有效的跑腿费（大于 0 元）'
  if (feeMinor.value < MIN_FEE_YUAN * 100) return `跑腿费低于起送价 ¥${MIN_FEE_YUAN}`
  if (feeMinor.value > MAX_FEE_YUAN * 100) return `跑腿费超过单笔上限 ¥${MAX_FEE_YUAN}`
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
  const end = windowEndAt(windowHours.value)
  try {
    const order: ErrandOrder = await createErrandOrder({
      campusId: CAMPUS_ID,
      pickUpPoint: pickUpPoint.value.trim(),
      deliverToPoint: deliverToPoint.value.trim(),
      // validate() 已确保必选：非空断言与契约词表类型对齐
      itemType: itemType.value as ItemTypeValue,
      ...(itemDescription.value.trim() ? { itemDescription: itemDescription.value.trim() } : {}),
      ...(itemValueMinor.value !== null ? { itemValueMinor: itemValueMinor.value } : {}),
      serviceWindowStart: start.toISOString(),
      serviceWindowEnd: end.toISOString(),
      feeAmountMinor: feeMinor.value as number,
      distanceMeters: distanceMeters.value,
      requiredRiderTier: 1,
      currency: 'CNY',
    })
    void Taro.showToast({ title: '发布成功', icon: 'success' })
    clearDraft()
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
  gap: 24rpx;

  &__head { display: flex; flex-direction: column; gap: 10rpx; }
  &__title { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__sub { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }

  &__card {
    display: flex; flex-direction: column; gap: 22rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    padding: 30rpx;
  }
  &__section {
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text);
  }
  &__req { font-style: normal; color: var(--feige-danger); margin-left: 4rpx; }
  &__field { display: flex; flex-direction: column; gap: 12rpx; }
  &__label { font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__addr-row { display: flex; align-items: center; gap: 14rpx; }
  &__input {
    height: 84rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__input--addr { flex: 1; min-width: 0; }
  &__addr-btn {
    flex-shrink: 0;
    padding: 12rpx 24rpx;
    background: var(--feige-primary-soft);
    color: var(--feige-primary);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &:active { opacity: 0.7; }
  }
  &__swap {
    display: flex;
    align-items: center;
    gap: 10rpx;
    align-self: flex-start;
    padding: 4rpx 6rpx;
    margin: -8rpx 0;
    &:active { opacity: 0.6; }
  }
  &__swap-icon {
    width: 44rpx;
    height: 44rpx;
    display: flex;
    align-items: center;
    justify-content: center;
    background: var(--feige-primary-soft);
    color: var(--feige-primary);
    border-radius: 50%;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 700;
  }
  &__swap-text {
    font-size: calc(22rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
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
    /* .feige-button 同口径：反色实心、零光晕 */
    background: var(--feige-text); color: var(--feige-bg);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &:active { transform: scale(0.97); opacity: 0.92; }
    &[disabled] { opacity: 0.35; }
  }
}
</style>
