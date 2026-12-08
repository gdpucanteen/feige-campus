<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-ri feige-page">
    <FeigeTopbar :title="t('mini.riderInvites.title')" fallback="/v2/pages-trade/rider-earnings/index" />
    <LowcodeShell page-key="rider-invites-shell" />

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
        <!-- 收件地址不再下发（ER-10）：接单成功后的订单详情与联系方式窗口才可见，
             邀约列表只保留"够判断接不接"的事实（取货点/距离/费用/时限），不再渲染占位行。 -->
        <view class="v2-ri__row v2-ri__row--meta">
          <text v-if="distanceText(item)" class="v2-ri__meta">{{ distanceText(item) }}</text>
          <text class="v2-ri__meta">{{ t('mini.riderInvites.expires', { time: formatDateTime(item.expiresAt) }) }}</text>
        </view>

        <view class="v2-ri__actions">
          <view class="v2-ri__btn v2-ri__btn--ghost feige-press"
                :class="{ 'v2-ri__btn--busy': decliningId === item.inviteId || acceptingId !== '' }"
                @tap="decline(item)">
            {{ decliningId === item.inviteId ? t('mini.riderInvites.declining') : t('mini.riderInvites.decline') }}
          </view>
          <view class="v2-ri__btn v2-ri__btn--primary feige-press"
                :class="{ 'v2-ri__btn--busy': acceptingId === item.inviteId || decliningId !== '' }"
                @tap="accept(item)">
            {{ acceptingId === item.inviteId ? t('mini.common.processing') : t('mini.riderInvites.accept') }}
          </view>
        </view>
      </view>

      <text class="v2-ri__foot">{{ t('mini.riderInvites.acceptHint') }}</text>
    </template>
  </view>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { acceptErrandOrder, declineErrandRiderInvite, listMyErrandRiderInvites, type RiderInviteRow } from '../../services/api/trade'
import { describePageError, errorTextOf, formatDateTime, formatMoney, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import { requestSubscribe } from '../../shared/subscribe'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { currentIdentityGeneration, onTokensLifecycle } from '../../services/api/client'

/**
 * 定向邀约待办（V175）。
 *
 * 这是"后台点名请我接的单"待办。接受前明确确认并采集首个定位点，再复用原有
 * POST /errand/orders/{id}/accept（资质、当日配额、并发裁决一个都不少）；成功后才按 RIDER
 * 参与方视角打开详情。邀约从来不替骑手做接单决定。
 *
 * "这次不接"只改邀约状态：订单继续留在接单广场，别人不受影响，后台可以换人再请。
 * 列表不含手机号与收件地址（ER-10）——那两样仍走接单成功后的联系方式窗口与订单详情。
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
const acceptingId = ref('')
const RIDER_LOCATION_CONSENT_VERSION = 1
const RIDER_LOCATION_CONSENT_TEXT_VERSION = 'rider-location-consent-v1'
let pageIdentityGeneration = currentIdentityGeneration()
let loadGeneration = 0
let pageActive = true
let stopTokensLifecycle: (() => void) | null = null

function windowText(item: RiderInviteRow): string {
  if (!item.serviceWindowEnd) return formatDateTime(item.serviceWindowStart as string)
  return `${formatDateTime(item.serviceWindowStart as string)} — ${formatDateTime(item.serviceWindowEnd)}`
}

function distanceText(item: RiderInviteRow): string {
  const meters = item.distanceMeters
  if (!meters || meters <= 0) return ''
  return meters >= 1000
    ? t('mini.common.distanceKm', { value: (meters / 1000).toFixed(1) })
    : t('mini.common.distanceM', { value: meters })
}

async function load(): Promise<void> {
  const requestGeneration = ++loadGeneration
  const identityGeneration = currentIdentityGeneration()
  state.value = 'loading'
  try {
    const page = await listMyErrandRiderInvites()
    if (!pageActive || requestGeneration !== loadGeneration || identityGeneration !== currentIdentityGeneration()) return
    items.value = page.items ?? []
    state.value = items.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    if (!pageActive || requestGeneration !== loadGeneration || identityGeneration !== currentIdentityGeneration()) return
    const info = describePageError(cause)
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function accept(item: RiderInviteRow): Promise<void> {
  if (acceptingId.value !== '' || decliningId.value !== '') return
  const identityGeneration = currentIdentityGeneration()
  const confirmed = await Taro.showModal({
    title: t('mini.tpl.accept-order'),
    content: t('mini.errandOrder.acceptConfirm'),
  }).catch(() => ({ confirm: false, cancel: true }))
  if (!confirmed.confirm || !pageActive || identityGeneration !== currentIdentityGeneration()) return
  const assertCurrent = () => {
    if (!pageActive || identityGeneration !== currentIdentityGeneration()) throw new Error('Identity changed')
  }

  acceptingId.value = item.inviteId
  try {
    const fix = await Taro.getLocation({ type: 'gcj02' })
    assertCurrent()
    if (!Number.isFinite(fix.latitude) || !Number.isFinite(fix.longitude)) {
      throw new Error(t('mini.tpl.invalid-location-check-location-services-and-ret'))
    }
    const accepted = await acceptErrandOrder({
      orderId: item.orderId,
      consentVersion: RIDER_LOCATION_CONSENT_VERSION,
      consentTextVersion: RIDER_LOCATION_CONSENT_TEXT_VERSION,
      latitude: fix.latitude,
      longitude: fix.longitude,
      accuracyMeters: typeof fix.accuracy === 'number' && Number.isFinite(fix.accuracy) ? fix.accuracy : 0,
      capturedAt: new Date().toISOString(),
    }, { assertCurrent })
    if (!pageActive || identityGeneration !== currentIdentityGeneration()) return
    if (accepted.state !== 'ACCEPTED') throw new Error(t('mini.tpl.order-status-changed-refresh-to-see-the-latest-s'))

    items.value = items.value.filter((row) => row.inviteId !== item.inviteId)
    if (items.value.length === 0) state.value = 'empty'
    void requestSubscribe(['ERRAND_ACCEPTED'])
    feigeToast(t('mini.tpl.order-accepted'))
    await Taro.navigateTo({ url: `/v2/pages-trade/errand-order/index?id=${item.orderId}&role=RIDER` })
  } catch (cause) {
    if (!pageActive || identityGeneration !== currentIdentityGeneration()) return
    feigeToast(errorTextOf(cause, t('mini.tpl.failed-to-accept-order-try-again-later')))
    // 订单可能已被广场骑手抢先接走但响应超时；重读服务端 inbox，避免保留已失效按钮。
    void load()
  } finally {
    if (identityGeneration === currentIdentityGeneration()) acceptingId.value = ''
  }
}

async function decline(item: RiderInviteRow): Promise<void> {
  if (decliningId.value || acceptingId.value) return
  const identityGeneration = currentIdentityGeneration()
  decliningId.value = item.inviteId
  const assertCurrent = () => {
    if (!pageActive || identityGeneration !== currentIdentityGeneration()) throw new Error('Identity changed')
  }
  try {
    await declineErrandRiderInvite(item.inviteId, { assertCurrent })
    if (!pageActive || identityGeneration !== currentIdentityGeneration()) return
    items.value = items.value.filter((row) => row.inviteId !== item.inviteId)
    if (items.value.length === 0) state.value = 'empty'
  } catch (cause) {
    if (!pageActive || identityGeneration !== currentIdentityGeneration()) return
    // 409 = 已过期 / 已被别人接走 / 已经拒过：不是操作失败，是这一条已经不需要回应了。
    // 统一提示后刷新列表，让用户看到"它已经不在待办里"，而不是原地重试一个死动作。
    feigeToast(errorTextOf(cause, t('mini.riderInvites.declineFailed')))
    void load()
  } finally {
    if (identityGeneration === currentIdentityGeneration()) decliningId.value = ''
  }
}

onMounted(() => {
  pageActive = true
  pageIdentityGeneration = currentIdentityGeneration()
  stopTokensLifecycle = onTokensLifecycle(() => {
    const generation = currentIdentityGeneration()
    if (generation === pageIdentityGeneration) return
    pageIdentityGeneration = generation
    loadGeneration++
    items.value = []
    acceptingId.value = ''
    decliningId.value = ''
    state.value = 'loading'
    if (pageActive) void load()
  })
  void load()
})

onBeforeUnmount(() => {
  pageActive = false
  loadGeneration++
  stopTokensLifecycle?.()
  stopTokensLifecycle = null
})
</script>

<style lang="scss">
.v2-ri { min-height: 100vh; min-height: 100dvh; background: var(--feige-bg); padding: 0 28rpx calc(env(safe-area-inset-bottom) + 60rpx); box-sizing: border-box; }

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
