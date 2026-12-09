<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-offers">
    <!-- 公共页头（FeigeTopbar）：全站二级页统一 88rpx 高 / 32rpx 居中标题；页签条留在标题下方 -->
    <FeigeTopbar :title="t('mini.offers.title')" />
    <view class="v2-offers__head">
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

    <feige-loading v-if="phase === 'loading'" />
    <FeigeErrorPhase v-else-if="phase === 'error'" :text="t('mini.offers.loadFailed')" @retry="load" />
    <FeigeEmpty
      v-else-if="rows.length === 0"
      icon="feige-i-warn-gray"
      :title="t('mini.offers.empty')"
    />
    <view v-else class="v2-offers__list">
      <view v-for="offer in rows" :key="offer.id" class="v2-offers__card">
        <view class="v2-offers__main" @tap="openListing(offer)">
          <view class="v2-offers__title-row">
            <text class="v2-offers__listing">{{ offer.listingTitle ?? t('mini.offers.listingGone') }}</text>
            <text class="v2-offers__state" :class="'v2-offers__state--' + offer.state">{{ stateText(offer.state) }}</text>
          </view>
          <text class="v2-offers__amount">{{ t('mini.offers.offerAmount') }} ¥{{ priceText(offer.amountMinor) }}</text>
          <!-- 时限（V182 可配）：PENDING 是还价有效期、ACCEPTED 是买家下单截止；都在创建/接受那一刻算死落库 -->
          <text v-if="deadlineTextOf(offer)" class="v2-offers__deadline">{{ deadlineTextOf(offer) }}</text>
          <text v-if="offer.message" class="v2-offers__message">{{ offer.message }}</text>
        </view>
        <view class="v2-offers__actions">
          <button
            v-if="tab === 'MINE' && (offer.state === 'PENDING' || (offer.state === 'ACCEPTED' && offer.exclusiveReservation))"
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
      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="loadMoreError" class="feige-more feige-more--error" @tap="loadMore">{{ loadMoreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
    </view>
    <text class="v2-offers__note">{{ t('mini.offers.note') }}</text>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { onMounted, ref } from 'vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import Taro from '@tarojs/taro'
import {
  acceptSecondhandOffer, cancelSecondhandOffer, getListing, listMySecondhandOffers, listReceivedSecondhandOffers,
  rejectSecondhandOffer, type SecondhandOffer,
} from '../../services/api/trade'
import { errorTextOf, formatDateTime, formatYuanMinor } from '../../pages/shared/page-utils'
import { dedupeToast, feigeToast } from '../../shared/toast'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'

const { t } = useMiniI18n()
usePageTitle('mini.offers.title')

type Tab = 'MINE' | 'RECEIVED'
const tab = ref<Tab>('MINE')
const rows = ref<SecondhandOffer[]>([])
const phase = ref<'loading' | 'success' | 'error'>('loading')
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const loadMoreError = ref('')
const busyId = ref('')
/** 请求代际：switchTab/didShow/下拉刷新共用，慢响应不覆盖新页签数据。 */
let loadGeneration = 0

function priceText(minor: number): string {
  // P2 修复（2026-11-07）：浮点除法换算退出金额链路，统一走 page-utils 整数运算
  return formatYuanMinor(minor)
}

function stateText(state: string): string {
  return t(`mini.offers.state.${state}`)
}

/**
 * 时限文案（V182 可配的议价两段窗口）：服务端在创建/接受那一刻把 {@code expiresAt} 算死落库，
 * 之后运营改配置不回改这张——所以这里只播报服务端给的那一刻，不自己加小时数。
 *
 * <p>两个页签是两种人称，文案必须分开（2026-11-13 修正）：
 * "我的还价"里 ACCEPTED 是**我**得去下单；"收到的还价"里 ACCEPTED 是**买家**得去下单，
 * 卖家看到"须在 {time} 前下单"会以为要自己下单——同一句话在对面那一侧是错的。
 *
 * <p>已过点的仍在列表里（列表来自上次拉取）时不播报：不给一个早已过去的"倒计时"，
 * 刷新后服务端会把状态翻成 EXPIRED。坏时间同样返回空串。
 */
function deadlineTextOf(offer: SecondhandOffer): string {
  const iso = typeof offer.expiresAt === 'string' ? offer.expiresAt.trim() : ''
  if (!iso) return ''
  const at = Date.parse(iso)
  if (Number.isNaN(at) || at <= Date.now()) return ''
  const time = formatDateTime(iso)
  if (offer.state === 'PENDING') return t('mini.offers.offerValidUntil', { time })
  if (offer.state === 'ACCEPTED') {
    return tab.value === 'RECEIVED'
      ? t('mini.offers.orderBeforeBuyer', { time })
      : t('mini.offers.orderBefore', { time })
  }
  return ''
}

async function load(): Promise<void> {
  // 代际守卫（P2 修复）：快速切 Tab 时后到的旧响应不得覆盖新 Tab 的数据——
  // MINE→RECEIVED→MINE 连点，RECEIVED 的慢回包会把"我收到的"报价渲染进"我发出的"页签
  // （按钮与截止文案的人称口径全错）。与同目录 followed-sellers/follows 同一模式。
  const generation = ++loadGeneration
  nextCursor.value = null
  hasMore.value = false
  loadingMore.value = false
  loadMoreError.value = ''
  phase.value = 'loading'
  try {
    // P1 修复（2026-11-06）：50→100（服务端页上限），降低报价多时 PENDING 落在窗口外的概率
    const page = tab.value === 'MINE'
      ? await listMySecondhandOffers({ limit: 100 })
      : await listReceivedSecondhandOffers({ limit: 100 })
    if (generation !== loadGeneration) return
    rows.value = page.items
    nextCursor.value = page.nextCursor ?? null
    hasMore.value = page.hasMore
    phase.value = 'success'
  } catch {
    if (generation !== loadGeneration) return
    rows.value = []
    phase.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (loadingMore.value || !hasMore.value || !nextCursor.value || phase.value !== 'success') return
  const generation = loadGeneration
  const cursor = nextCursor.value
  const currentTab = tab.value
  loadingMore.value = true
  loadMoreError.value = ''
  try {
    const page = currentTab === 'MINE'
      ? await listMySecondhandOffers({ limit: 100, cursor })
      : await listReceivedSecondhandOffers({ limit: 100, cursor })
    if (generation !== loadGeneration) return
    rows.value.push(...page.items)
    nextCursor.value = page.nextCursor ?? null
    hasMore.value = page.hasMore
  } catch (cause) {
    if (generation !== loadGeneration) return
    // 首屏数据仍然有效；保留 cursor 以便用户直接重试这一页。
    loadMoreError.value = errorTextOf(cause, t('mini.offers.loadFailed'))
  } finally {
    if (generation === loadGeneration) loadingMore.value = false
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
  // 撤销不可逆（CANCELLED 终态）：二次确认，modal 异常按未确认处理
  const confirmed = await Taro.showModal({
    title: t('mini.secondhandV2.offerCancel'),
    content: t('mini.secondhandV2.offerCancelConfirm'),
  }).catch(() => ({ confirm: false, cancel: true }))
  if (!confirmed.confirm) return
  busyId.value = offer.id
  try {
    const updated = await cancelSecondhandOffer(offer.id)
    rows.value = rows.value.map((item) => item.id === updated.id ? updated : item)
    feigeToast(t('mini.secondhandV2.offerCancelled'))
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
    const generation = loadGeneration
    const listing = await getListing(offer.listingId, { skipCache: true })
    if (generation !== loadGeneration) return
    if (offer.listingVersion == null || listing.version !== offer.listingVersion) {
      feigeToast(t('mini.secondhandOrder.offerListingChanged'))
      return
    }
    const fields = listing.disclosure?.fields.map(field => [field.label, field.displayValue,
      ...field.photoPositions.map(position => t('mini.listingPublish.disclosurePhotoPosition', { position: position + 1 })),
    ].filter(Boolean).join(' · ')) ?? []
    const confirmed = await Taro.showModal({
      title: t('mini.secondhandV2.offerAccept'),
      content: [listing.title, listing.description, ...fields,
        t('mini.offers.offerAmount') + ' ¥' + priceText(offer.amountMinor)].filter(Boolean).join('\n'),
    })
    if (!confirmed.confirm || generation !== loadGeneration) return
    const updated = await acceptSecondhandOffer(offer.id)
    if (generation !== loadGeneration) return
    rows.value = rows.value.map((item) => item.id === updated.id ? updated : item)
    feigeToast(t('mini.secondhandV2.offerAcceptedToast'))
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.secondhandV2.offerActionFailed')))
  } finally {
    busyId.value = ''
  }
}

async function reject(offer: SecondhandOffer): Promise<void> {
  if (busyId.value !== '') return
  // 拒绝不可逆（REJECTED 终态）：二次确认，modal 异常按未确认处理
  const confirmed = await Taro.showModal({
    title: t('mini.secondhandV2.offerReject'),
    content: t('mini.secondhandV2.offerRejectConfirm'),
  }).catch(() => ({ confirm: false, cancel: true }))
  if (!confirmed.confirm) return
  busyId.value = offer.id
  try {
    const updated = await rejectSecondhandOffer(offer.id)
    rows.value = rows.value.map((item) => item.id === updated.id ? updated : item)
    feigeToast(t('mini.secondhandV2.offerRejectedToast'))
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.secondhandV2.offerActionFailed')))
  } finally {
    busyId.value = ''
  }
}

onMounted(() => { void load() })
Taro.useReachBottom(() => { void loadMore() })

// P1 修复（2026-11-06）：跨页返回时静默重拉——此前只在挂载时拉一次，
// 支付/取消报价后返回本页看到的还是旧状态。
Taro.useDidShow(() => {
  if (didShowFirst) {
    didShowFirst = false
    return
  }
  void load()
})

// P1 修复：config 开了 enablePullDownRefresh 但从未注册处理器——下拉后原生菊花常驻不收
// （无人调 stopPullDownRefresh），数据也永不因下拉而刷新。补上：刷新完成后收起菊花。
Taro.usePullDownRefresh?.(() => {
  void load().finally(() => {
    void Taro.stopPullDownRefresh()
  })
})
let didShowFirst = true
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
</script>

<style scoped>
.v2-offers { min-height: 100vh; min-height: 100dvh; padding: 0 28rpx calc(48rpx + env(safe-area-inset-bottom)); background: var(--feige-bg); box-sizing: border-box; }
.v2-offers__head { display: flex; align-items: baseline; justify-content: space-between; margin-bottom: 20rpx; }
.v2-offers__tabs { display: flex; gap: 20rpx; }
.v2-offers__tab { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); padding: 6rpx 0; }
.v2-offers__tab--active { color: var(--feige-primary); font-weight: 700; border-bottom: 3rpx solid var(--feige-primary); }
/* loading / error / empty 改走全局 .feige-phase / FeigeErrorPhase / .feige-empty */
.v2-offers__list { display: flex; flex-direction: column; gap: 16rpx; }
.v2-offers__card { padding: var(--feige-card-pad); border: 1PX solid var(--feige-border-strong); border-radius: var(--feige-radius-md); background: var(--feige-surface); display: flex; flex-direction: column; gap: 12rpx; }
.v2-offers__title-row { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.v2-offers__listing { flex: 1; font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.v2-offers__state { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); flex: none; }
/* 四个状态别都落成灰：待处理要人动手（正文色+700），已接受是成功档（绿），
   已拒绝/已撤销/已过期是失效档（tertiary）。此前 PENDING/EXPIRED/REJECTED 同色，
   一屏四张卡只能靠读字分辨状态（7.补.81）。 */
.v2-offers__state--PENDING { color: var(--feige-text); font-weight: 700; }
.v2-offers__state--ACCEPTED { color: var(--feige-success-text); font-weight: 700; }
.v2-offers__state--REJECTED, .v2-offers__state--CANCELLED, .v2-offers__state--EXPIRED { color: var(--feige-text-tertiary); }
/* <text> 是行内元素：金额与留言本来是同一行的两段文字，渲染出来是「¥38.00能便宜点吗？」
   ——金额和留言被拼在一起（实拍 7.补.81）。逐条改成块级，留言自然落到下一行。 */
.v2-offers__amount { display: block; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 700; font-variant-numeric: tabular-nums; }
.v2-offers__deadline { display: block; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-warning); }
.v2-offers__message { display: block; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-offers__actions { display: flex; gap: 12rpx; justify-content: flex-end; }
.v2-offers__btn { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 76rpx; padding: 0 32rpx; border-radius: var(--feige-radius-full); text-align: center; }
/* 小程序原生 button 自带 ::after 半像素描边（rgba(0,0,0,.2) + scale(.5)），自定义圆角/底色上会多一圈灰环 */
.v2-offers__btn::after { border: 0; }
.v2-offers__btn--primary { color: var(--feige-primary-contrast); background: var(--feige-primary); }
/* 撤销是"撤回"型动作：全宽浅灰底 + 灰字与禁用态同脸，改红字才看得出它可点 */
.v2-offers__btn--ghost { color: var(--feige-danger-text); background: var(--feige-surface-muted); }
.v2-offers__note { display: block; margin-top: 24rpx; color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); text-align: center; }
</style>
