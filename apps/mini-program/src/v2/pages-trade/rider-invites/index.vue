<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-ri feige-page">
    <FeigeTopbar :title="t('mini.riderInvites.title')" fallback="/v2/pages-trade/rider-earnings/index" />

    <feige-loading v-if="state === 'loading'" :text="t('mini.riderInvites.loading')" />
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <FeigeEmpty v-else-if="state === 'empty'" icon="feige-i-receipt-indigo" :title="t('mini.riderInvites.empty')">
      <text class="v2-ri__hint">{{ t('mini.riderInvites.emptyHint') }}</text>
    </FeigeEmpty>

    <template v-else>
      <text class="v2-ri__lead">{{ t('mini.riderInvites.lead') }}</text>

      <view v-for="item in items" :key="item.inviteId" class="v2-ri__card">
        <view class="v2-ri__row v2-ri__row--top">
          <text class="v2-ri__fee feige-num">{{ formatMoney(item.feeAmountMinor, item.currency) }}</text>
          <text class="v2-ri__no">{{ item.orderNo }}</text>
        </view>
        <view v-if="item.serviceWindowStart" class="v2-ri__line">
          <text class="v2-ri__label">{{ t('mini.riderInvites.window') }}</text>
          <text class="v2-ri__value">{{ windowText(item) }}</text>
        </view>
        <view class="v2-ri__line">
          <text class="v2-ri__label">{{ t('mini.riderInvites.pickup') }}</text>
          <text class="v2-ri__value v2-ri__value--ellipsis">{{ item.pickupPoint || '—' }}</text>
        </view>
        <view class="v2-ri__line">
          <text class="v2-ri__label">{{ t('mini.riderInvites.deliver') }}</text>
          <text class="v2-ri__value v2-ri__value--ellipsis">{{ item.deliverToPoint || '—' }}</text>
        </view>
        <view class="v2-ri__row v2-ri__row--meta">
          <text v-if="distanceText(item)" class="v2-ri__meta">{{ distanceText(item) }}</text>
          <text class="v2-ri__meta">{{ t('mini.riderInvites.expires', { time: formatDateTime(item.expiresAt) }) }}</text>
        </view>

        <view class="v2-ri__actions">
          <view class="v2-ri__btn v2-ri__btn--ghost feige-press"
                :class="{ 'v2-ri__btn--busy': decliningId === item.inviteId }"
                @tap="decline(item)">
            {{ decliningId === item.inviteId ? t('mini.riderInvites.declining') : t('mini.riderInvites.decline') }}
          </view>
          <view class="v2-ri__btn v2-ri__btn--primary feige-press" @tap="goAccept(item)">
            {{ t('mini.riderInvites.accept') }}
          </view>
        </view>
      </view>

      <text class="v2-ri__foot">{{ t('mini.riderInvites.acceptHint') }}</text>
    </template>
  </view>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { declineErrandRiderInvite, listMyErrandRiderInvites, type RiderInviteRow } from '../../services/api/trade'
import { describePageError, errorTextOf, formatDateTime, formatMoney, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

/**
 * 定向邀约待办（V175）。
 *
 * 这里只是"后台点名请我接的单"清单，**不是接单页**：点"去接单"跳到跑腿单详情，走原有的
 * POST /errand/orders/{id}/accept（定位同意、资质、当日配额、并发裁决一个都不少）——
 * 邀约从来不替骑手做接单决定，否则人没看手机单就被压在一个人身上。
 *
 * "这次不接"只改邀约状态：订单继续留在接单广场，别人不受影响，后台可以换人再请。
 * 列表不含手机号与详细地址，那两样仍走下单后的联系方式窗口。
 */
const { t } = useMiniI18n()
usePageTitle('mini.riderInvites.title')

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<RiderInviteRow[]>([])
const decliningId = ref('')

function windowText(item: RiderInviteRow): string {
  if (!item.serviceWindowEnd) return formatDateTime(item.serviceWindowStart as string)
  return `${formatDateTime(item.serviceWindowStart as string)} — ${formatDateTime(item.serviceWindowEnd)}`
}

function distanceText(item: RiderInviteRow): string {
  const meters = item.distanceMeters
  if (!meters || meters <= 0) return ''
  return meters >= 1000 ? `${(meters / 1000).toFixed(1)} km` : `${meters} m`
}

async function load(): Promise<void> {
  state.value = 'loading'
  try {
    const page = await listMyErrandRiderInvites()
    items.value = page.items ?? []
    state.value = items.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    const info = describePageError(cause)
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

function goAccept(item: RiderInviteRow): void {
  Taro.navigateTo({ url: `/v2/pages-trade/errand-order/index?id=${item.orderId}` }).catch(() => undefined)
}

async function decline(item: RiderInviteRow): Promise<void> {
  if (decliningId.value) return
  decliningId.value = item.inviteId
  try {
    await declineErrandRiderInvite(item.inviteId)
    items.value = items.value.filter((row) => row.inviteId !== item.inviteId)
    if (items.value.length === 0) state.value = 'empty'
  } catch (cause) {
    // 409 = 已过期 / 已被别人接走 / 已经拒过：不是操作失败，是这一条已经不需要回应了。
    // 统一提示后刷新列表，让用户看到"它已经不在待办里"，而不是原地重试一个死动作。
    feigeToast(errorTextOf(cause, t('mini.riderInvites.declineFailed')))
    void load()
  } finally {
    decliningId.value = ''
  }
}

onMounted(() => { void load() })
</script>

<style lang="scss">
.v2-ri { min-height: 100vh; background: var(--feige-bg); padding: 0 28rpx calc(env(safe-area-inset-bottom) + 60rpx); box-sizing: border-box; }

.v2-ri__lead { display: block; margin: 12rpx 4rpx 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
.v2-ri__hint { display: block; margin-top: 12rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); text-align: center; }

.v2-ri__card { margin-top: 20rpx; padding: var(--feige-card-pad); background: var(--feige-surface); border: 1PX solid var(--feige-border-strong); border-radius: var(--feige-radius-md); display: flex; flex-direction: column; gap: 12rpx; }
.v2-ri__row { display: flex; align-items: center; justify-content: space-between; gap: 20rpx; }
.v2-ri__row--top { align-items: baseline; }
.v2-ri__row--meta { margin-top: 4rpx; }
.v2-ri__fee { font-size: calc(38rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-ri__no { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ri__line { display: flex; align-items: flex-start; gap: 16rpx; }
.v2-ri__label { flex: none; width: 96rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ri__value { flex: 1; min-width: 0; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.5; }
.v2-ri__value--ellipsis { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.v2-ri__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

.v2-ri__actions { display: flex; gap: 16rpx; margin-top: 16rpx; }
.v2-ri__btn { flex: 1; height: 72rpx; line-height: 72rpx; text-align: center; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-ri__btn--primary { background: var(--feige-cta); color: var(--feige-on-cta); }
.v2-ri__btn--ghost { background: transparent; color: var(--feige-text-secondary); border: var(--feige-divider-width) solid var(--feige-divider-color); }
.v2-ri__btn--busy { opacity: 0.6; }

.v2-ri__foot { display: block; margin: 28rpx 4rpx 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
.v2-ri__empty-glyph { width: 72rpx; height: 72rpx; }
</style>
