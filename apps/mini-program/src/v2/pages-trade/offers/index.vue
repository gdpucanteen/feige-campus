<template>
  <view class="v2-offers">
    <view class="v2-offers__head">
      <text class="v2-offers__title">{{ t('mini.offers.title') }}</text>
      <view class="v2-offers__tabs">
        <text
          class="v2-offers__tab"
          :class="{ 'v2-offers__tab--active': tab === 'MINE' }"
          @tap="switchTab('MINE')"
        >{{ t('mini.offers.tabMine') }}</text>
        <text
          class="v2-offers__tab"
          :class="{ 'v2-offers__tab--active': tab === 'RECEIVED' }"
          @tap="switchTab('RECEIVED')"
        >{{ t('mini.offers.tabReceived') }}</text>
      </view>
    </view>

    <view v-if="phase === 'loading'" class="v2-offers__phase">{{ t('mini.common.loading') }}</view>
    <view v-else-if="phase === 'error'" class="v2-offers__phase" @tap="load">
      {{ t('mini.offers.loadFailed') }} · {{ t('mini.common.retry') }}
    </view>
    <view v-else-if="rows.length === 0" class="v2-offers__empty">{{ t('mini.offers.empty') }}</view>
    <view v-else class="v2-offers__list">
      <view v-for="offer in rows" :key="offer.id" class="v2-offers__card">
        <view class="v2-offers__main" @tap="openListing(offer)">
          <view class="v2-offers__title-row">
            <text class="v2-offers__listing">{{ offer.listingTitle ?? t('mini.offers.listingGone') }}</text>
            <text class="v2-offers__state" :class="'v2-offers__state--' + offer.state">{{ stateText(offer.state) }}</text>
          </view>
          <text class="v2-offers__amount">{{ t('mini.offers.offerAmount') }} ¥{{ priceText(offer.amountMinor) }}</text>
          <text v-if="offer.message" class="v2-offers__message">{{ offer.message }}</text>
        </view>
        <view class="v2-offers__actions">
          <button
            v-if="tab === 'MINE' && offer.state === 'PENDING'"
            class="v2-offers__btn v2-offers__btn--ghost"
            :disabled="busyId === offer.id"
            @tap="cancel(offer)"
          >{{ t('mini.secondhandV2.offerCancel') }}</button>
          <template v-if="tab === 'RECEIVED' && offer.state === 'PENDING'">
            <button class="v2-offers__btn v2-offers__btn--primary" :disabled="busyId === offer.id" @tap="accept(offer)">
              {{ t('mini.secondhandV2.offerAccept') }}
            </button>
            <button class="v2-offers__btn v2-offers__btn--ghost" :disabled="busyId === offer.id" @tap="reject(offer)">
              {{ t('mini.secondhandV2.offerReject') }}
            </button>
          </template>
          <button v-if="tab === 'MINE' && offer.state === 'ACCEPTED'" class="v2-offers__btn v2-offers__btn--primary"
                  @tap="openListing(offer)">{{ t('mini.offers.goOrder') }}</button>
        </view>
      </view>
    </view>
    <text class="v2-offers__note">{{ t('mini.offers.note') }}</text>
  </view>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useMiniI18n } from '../../i18n'
import Taro from '@tarojs/taro'
import {
  acceptSecondhandOffer, cancelSecondhandOffer, listMySecondhandOffers, listReceivedSecondhandOffers,
  rejectSecondhandOffer, type SecondhandOffer,
} from '../../services/api/trade'
import { errorTextOf, formatYuanMinor } from '../../pages/shared/page-utils'
import { dedupeToast } from '../../shared/toast'

const { t } = useMiniI18n()

type Tab = 'MINE' | 'RECEIVED'
const tab = ref<Tab>('MINE')
const rows = ref<SecondhandOffer[]>([])
const phase = ref<'loading' | 'success' | 'error'>('loading')
const busyId = ref('')

function priceText(minor: number): string {
  // P2 修复（2026-11-07）：浮点除法换算退出金额链路，统一走 page-utils 整数运算
  return formatYuanMinor(minor)
}

function stateText(state: string): string {
  return t(`mini.offers.state.${state}`)
}

async function load(): Promise<void> {
  phase.value = 'loading'
  try {
    // P1 修复（2026-11-06）：50→100（服务端页上限），降低报价多时 PENDING 落在窗口外的概率
    const page = tab.value === 'MINE'
      ? await listMySecondhandOffers({ limit: 100 })
      : await listReceivedSecondhandOffers({ limit: 100 })
    rows.value = page.items
    phase.value = 'success'
  } catch {
    rows.value = []
    phase.value = 'error'
  }
}

function switchTab(next: Tab): void {
  if (tab.value === next) return
  tab.value = next
  rows.value = []
  void load()
}

function openListing(offer: SecondhandOffer): void {
  void Taro.navigateTo({
    url: `/v2/pages-trade/secondhand-order/index?listingId=${encodeURIComponent(offer.listingId)}`,
  })
}

async function cancel(offer: SecondhandOffer): Promise<void> {
  if (busyId.value !== '') return
  busyId.value = offer.id
  try {
    const updated = await cancelSecondhandOffer(offer.id)
    rows.value = rows.value.map((item) => item.id === updated.id ? updated : item)
    Taro.showToast({ title: t('mini.secondhandV2.offerCancelled'), icon: 'none' })
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.secondhandV2.offerActionFailed')))
  } finally {
    busyId.value = ''
  }
}

async function accept(offer: SecondhandOffer): Promise<void> {
  if (busyId.value !== '') return
  busyId.value = offer.id
  try {
    const updated = await acceptSecondhandOffer(offer.id)
    rows.value = rows.value.map((item) => item.id === updated.id ? updated : item)
    Taro.showToast({ title: t('mini.secondhandV2.offerAcceptedToast'), icon: 'none' })
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.secondhandV2.offerActionFailed')))
  } finally {
    busyId.value = ''
  }
}

async function reject(offer: SecondhandOffer): Promise<void> {
  if (busyId.value !== '') return
  busyId.value = offer.id
  try {
    const updated = await rejectSecondhandOffer(offer.id)
    rows.value = rows.value.map((item) => item.id === updated.id ? updated : item)
    Taro.showToast({ title: t('mini.secondhandV2.offerRejectedToast'), icon: 'none' })
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.secondhandV2.offerActionFailed')))
  } finally {
    busyId.value = ''
  }
}

onMounted(() => { void load() })

// P1 修复（2026-11-06）：跨页返回时静默重拉——此前只在挂载时拉一次，
// 支付/取消报价后返回本页看到的还是旧状态。
Taro.useDidShow(() => {
  if (didShowFirst) {
    didShowFirst = false
    return
  }
  void load()
})
let didShowFirst = true
</script>

<style scoped>
.v2-offers { min-height: 100vh; padding: 24rpx; background: var(--feige-bg); box-sizing: border-box; }
.v2-offers__head { display: flex; align-items: baseline; justify-content: space-between; margin-bottom: 20rpx; }
.v2-offers__title { font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-offers__tabs { display: flex; gap: 20rpx; }
.v2-offers__tab { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); padding: 6rpx 0; }
.v2-offers__tab--active { color: var(--feige-primary); font-weight: 700; border-bottom: 3rpx solid var(--feige-primary); }
.v2-offers__phase, .v2-offers__empty { padding: 80rpx 0; text-align: center; color: var(--feige-text-tertiary); }
.v2-offers__list { display: flex; flex-direction: column; gap: 16rpx; }
.v2-offers__card { padding: 20rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface); display: flex; flex-direction: column; gap: 12rpx; }
.v2-offers__title-row { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.v2-offers__listing { flex: 1; font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.v2-offers__state { font-size: calc(20rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-offers__state--ACCEPTED { color: var(--feige-primary); font-weight: 700; }
.v2-offers__state--REJECTED, .v2-offers__state--CANCELLED, .v2-offers__state--EXPIRED { color: var(--feige-text-tertiary); }
.v2-offers__amount { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 700; }
.v2-offers__message { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-offers__actions { display: flex; gap: 12rpx; justify-content: flex-end; }
.v2-offers__btn { font-size: calc(22rpx * var(--feige-font-scale, 1)); line-height: 56rpx; padding: 0 24rpx; border-radius: var(--feige-radius-full); }
.v2-offers__btn--primary { color: #fff; background: var(--feige-primary); }
.v2-offers__btn--ghost { color: var(--feige-text-secondary); background: var(--feige-surface-muted); }
.v2-offers__note { display: block; margin-top: 24rpx; color: var(--feige-text-tertiary); font-size: calc(20rpx * var(--feige-font-scale, 1)); text-align: center; }
</style>
