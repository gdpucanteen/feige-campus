<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="pageMetaStyle" />
  <view class="campaign-page feige-page">
    <FeigeTopbar :title="page?.campaign.title ?? t('mini.secondhandCampaign.title')" inset />
    <FeigeSkeleton v-if="state === 'loading'" />
    <FeigeErrorPhase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <FeigeEmpty v-else-if="state === 'inactive'" icon="feige-i-time-indigo" :title="t('mini.secondhandCampaign.inactive')" />
    <FeigeEmpty v-else-if="!page && !headers.length" icon="feige-i-time-indigo" :title="t('mini.secondhandCampaign.emptyCampaigns')" />
    <view v-else-if="page" class="campaign-page__grid">
      <button v-if="reminder?.canSubscribe || reminder?.subscribed" class="campaign-page__reminder"
              :disabled="reminderBusy" data-test="campaign-reminder" @tap="toggleReminder">
        {{ reminder.subscribed ? t('mini.secondhandCampaign.unsubscribe') : t('mini.secondhandCampaign.subscribe') }}
      </button>
      <FeigeEmpty v-if="!page.items.length" class="campaign-page__empty" icon="feige-i-time-indigo"
                  :title="t('mini.secondhandCampaign.emptyItems')" />
      <button v-for="item in page.items" :key="item.listingId" class="campaign-page__item" @tap="openListing(item.listingId)">
        <FeigeImage v-if="item.coverMediaId && coverUrls[item.coverMediaId]" class="campaign-page__image"
                    :src="coverUrls[item.coverMediaId]" mode="aspectFill" />
        <view v-else class="campaign-page__image campaign-page__placeholder">{{ item.title.slice(0, 1) }}</view>
        <text class="campaign-page__name">{{ item.title }}</text>
        <text class="campaign-page__price">{{ item.priceAmountMinor === 0 ? t('mini.secondhandCampaign.gift') : formatMoney(item.priceAmountMinor, item.currency) }}</text>
      </button>
    </view>
    <view v-else class="campaign-page__list">
      <button v-for="campaign in headers" :key="campaign.key" class="campaign-page__link" @tap="openCampaign(campaign.key)">
        {{ campaign.title }} ›
      </button>
    </view>
    <button v-if="state !== 'loading'" class="campaign-page__market" @tap="openMarket">{{ t('mini.secondhandCampaign.backToMarket') }}</button>
  </view>
</template>

<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import Taro, { useDidShow, usePullDownRefresh, useRouter, useShareAppMessage } from '@tarojs/taro'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import { currentIdentityGeneration, onTokensLifecycle, V2ApiError } from '../../services/api/client'
import { getMediaDownloadUrls } from '../../services/api/content'
import { cancelSecondhandCampaignSubscription, getSecondhandCampaign, getSecondhandCampaignReminderState,
  listSecondhandCampaigns, listSubscribableSecondhandCampaigns, subscribeSecondhandCampaign,
  type SecondhandCampaign, type SecondhandCampaignHeader, type SecondhandCampaignReminderState } from '../../services/api/secondhand-campaigns'
import { describePageError, formatMoney, type PageErrorKind } from '../../pages/shared/page-utils'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'

const { t } = useMiniI18n()
usePageTitle('mini.secondhandCampaign.title')
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle } = useFontScale()
const params = useRouter().params
const campaignKey = typeof params.campaignKey === 'string' ? params.campaignKey : ''
const state = ref<'loading' | 'error' | 'inactive' | 'ready'>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const page = ref<SecondhandCampaign>()
const headers = ref<SecondhandCampaignHeader[]>([])
const reminder = ref<SecondhandCampaignReminderState>()
const reminderBusy = ref(false)
const coverUrls = ref<Record<string, string>>({})
let generation = 0
let loadedIdentity = currentIdentityGeneration()

function route(key: string): string {
  return `/v2/pages-trade/secondhand-campaign/index?campaignKey=${encodeURIComponent(key)}`
}

function openCampaign(key: string): void {
  if (loadedIdentity === currentIdentityGeneration()) void Taro.navigateTo({ url: route(key) })
}

function openListing(listingId: string): void {
  if (loadedIdentity === currentIdentityGeneration()) {
    void Taro.navigateTo({ url: `/v2/pages-trade/secondhand-order/index?listingId=${encodeURIComponent(listingId)}` })
  }
}

function openMarket(): void {
  void Taro.redirectTo({ url: '/v2/pages-trade/secondhand-order/index?tab=DISCOVER' })
}

async function load(): Promise<void> {
  const request = ++generation
  const identity = currentIdentityGeneration()
  const isCurrent = () => request === generation && identity === currentIdentityGeneration()
  loadedIdentity = identity
  page.value = undefined
  headers.value = []
  coverUrls.value = {}
  reminder.value = undefined
  state.value = 'loading'
  try {
    if (!campaignKey) {
      const rows = await listSubscribableSecondhandCampaigns()
      if (!isCurrent()) return
      headers.value = rows
    } else {
      if (!/^[a-z][a-z0-9-]{0,31}$/.test(campaignKey)) {
        state.value = 'inactive'
        return
      }
      const detail = await getSecondhandCampaign(campaignKey)
      if (!isCurrent()) return
      page.value = detail
      const reminderState = await getSecondhandCampaignReminderState(campaignKey)
      if (!isCurrent()) return
      reminder.value = reminderState
      const covers = [...new Set(detail.items.flatMap(item => item.coverMediaId ? [item.coverMediaId] : []))]
      if (covers.length) {
        void getMediaDownloadUrls(covers, {
          onImage(id, url) { if (isCurrent()) coverUrls.value[id] = url },
        }).catch(() => undefined)
      }
    }
    state.value = 'ready'
  } catch (cause) {
    if (!isCurrent()) return
    if (cause instanceof V2ApiError && cause.httpStatus === 404) {
      state.value = 'inactive'
      return
    }
    const error = describePageError(cause, t('mini.secondhandCampaign.loadFailed'))
    errorText.value = error.text
    errorKind.value = error.kind
    state.value = 'error'
  }
}

async function toggleReminder(): Promise<void> {
  if (!page.value || !reminder.value || reminderBusy.value
    || loadedIdentity !== currentIdentityGeneration()) return
  reminderBusy.value = true
  try {
    reminder.value = reminder.value.subscribed
      ? await cancelSecondhandCampaignSubscription(page.value.campaign.key)
      : await subscribeSecondhandCampaign(page.value.campaign.key)
  } catch (cause) {
    const error = describePageError(cause, t('mini.secondhandCampaign.reminderFailed'))
    errorText.value = error.text
    errorKind.value = error.kind
    state.value = 'error'
  } finally {
    reminderBusy.value = false
  }
}

useDidShow(load)
usePullDownRefresh(() => { void load().finally(() => Taro.stopPullDownRefresh()) })
useShareAppMessage(() => ({ title: page.value?.campaign.title ?? t('mini.secondhandCampaign.title'),
  path: page.value ? route(page.value.campaign.key) : '/v2/pages-trade/secondhand-campaign/index' }))

const unsubscribe = onTokensLifecycle(() => {
  if (loadedIdentity !== currentIdentityGeneration()) void load()
})
onUnmounted(() => { generation++; unsubscribe() })
</script>

<style scoped>
.campaign-page { min-height: 100vh; min-height: 100dvh; padding-bottom: 36rpx; }
.campaign-page__grid { display: grid; margin: 18rpx 26rpx; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18rpx; }
.campaign-page__list { display: flex; margin: 18rpx 26rpx; flex-direction: column; gap: 12rpx; }
.campaign-page__item, .campaign-page__link { display: flex; width: 100%; margin: 0; flex-direction: column; border: 0; border-radius: 22rpx; overflow: hidden; background: var(--feige-surface); text-align: left; }
.campaign-page__reminder { grid-column: 1 / -1; width: 100%; margin: 0; border: 0; border-radius: 18rpx; background: var(--feige-warning-bg); color: var(--feige-warning); }
.campaign-page__empty { grid-column: 1 / -1; }
.campaign-page__item { padding: 0 0 16rpx; gap: 10rpx; }
.campaign-page__item::after, .campaign-page__link::after, .campaign-page__market::after { border: 0; }
.campaign-page__link { padding: 16rpx 24rpx; font-weight: 600; }
.campaign-page__image { display: flex; width: 100%; height: 220rpx; }
.campaign-page__placeholder { align-items: center; justify-content: center; color: var(--feige-warning); background: var(--feige-warning-bg); font-size: calc(52rpx * var(--feige-font-scale, 1)); }
.campaign-page__name { margin: 0 16rpx; overflow-wrap: anywhere; line-height: 1.4; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.campaign-page__price { margin: 0 16rpx; color: var(--feige-danger-text); font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.campaign-page__market { width: auto; margin: 20rpx 26rpx 0; border: 0; border-radius: 18rpx; background: var(--feige-warning-bg); color: var(--feige-warning); }
</style>
