<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-history feige-page">
    <view class="v2-history__bar">
      <text class="v2-history__title">{{ t('mini.secondhandV2.browseHistory') }}</text>
      <button v-if="rows.length > 0" class="v2-history__clear" :disabled="clearing" @tap="clearAll">
        {{ clearing ? t('mini.common.processing') : t('mini.secondhandV2.clearHistory') }}
      </button>
    </view>

    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.tpl.loading-2') }}</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else-if="rows.length === 0" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-time-indigo v2-history__glyph" /></view>
      <text class="feige-empty__title">{{ t('mini.secondhandV2.noBrowseHistory') }}</text>
    </view>

    <view v-else class="v2-history__list">
      <view v-for="row in rows" :key="row.listingId" class="v2-history__row feige-press" @tap="openListing(row.listingId)">
        <view class="v2-history__cover">
          <image v-if="coverUrl(row)" class="v2-history__cover-img" :src="coverUrl(row)" mode="aspectFill" />
          <view v-else class="v2-history__cover-ph">{{ (row.title || '?').slice(0, 1) }}</view>
        </view>
        <view class="v2-history__main">
          <text class="v2-history__item-title">{{ row.title || row.listingId }}</text>
          <text class="v2-history__price">¥{{ row.priceYuan }}</text>
          <text class="v2-history__meta">{{ t('mini.secondhandV2.viewedAt', { date: formatAt(row.lastAt) }) }}</text>
        </view>
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      <view v-else-if="rows.length > 0" class="feige-more feige-more--end">{{ t('mini.common.noMore') }}</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * P2-2 浏览足迹（GET /secondhand/browse-history）。
 * 契约只回 listingId + 首/末浏览时刻：逐 id getListing 回查商品卡（标题/价/封面）。
 * 清空走 POST /browse-history/clear，二次确认后本地清空列表。
 */
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { listBrowseHistory, clearBrowseHistory, getListing } from '../../services/api/trade'
import type { SecondhandListing } from '../../services/api/trade'
import { useMiniI18n } from '../../i18n'
import { useFontScale } from '../../shared/theme'
import { errorTextOf, describePageError, formatYuanMinor, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

interface HistoryRow {
  listingId: string
  lastAt: string | null
  title: string
  priceYuan: string
  coverId: string
}

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const rows = ref<HistoryRow[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const hasMore = ref(false)
const clearing = ref(false)
const coverUrls = ref<Record<string, string>>({})
let nextCursor: string | null = null
let loadGeneration = 0

function yuanOf(minor: number | undefined): string {
  if (!minor || minor <= 0) return '0.00'
  // P2 修复（2026-11-07）：浮点除法换算退出金额链路
  return formatYuanMinor(minor)
}

function coverUrl(row: HistoryRow): string {
  return row.coverId ? (coverUrls.value[row.coverId] ?? '') : ''
}

function formatAt(iso: string | null): string {
  if (!iso) return ''
  const then = Date.parse(iso)
  if (!Number.isFinite(then)) return ''
  const d = new Date(then)
  return `${d.getMonth() + 1}/${d.getDate()} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

function toRow(listing: SecondhandListing, lastAt: string | null): HistoryRow {
  const coverId = listing.mediaIds?.[0] ?? ''
  return {
    listingId: listing.id,
    lastAt,
    title: listing.title ?? '',
    priceYuan: yuanOf(listing.priceAmountMinor),
    coverId,
  }
}

async function fetchRow(listingId: string, lastAt: string | null): Promise<HistoryRow | null> {
  try {
    const listing = await getListing(listingId)
    return toRow(listing, lastAt)
  } catch {
    // 商品已删除/不可见：用占位行，至少让足迹可见，点击回详情会如实报错
    return { listingId, lastAt, title: '', priceYuan: '', coverId: '' }
  }
}

function openListing(listingId: string): void {
  if (!listingId) return
  void Taro.navigateTo?.({ url: `/v2/pages-trade/secondhand-order/index?listingId=${listingId}` })
}

async function load(): Promise<void> {
  const generation = ++loadGeneration
  state.value = 'loading'
  errorText.value = ''
  nextCursor = null
  rows.value = []
  try {
    const page = await listBrowseHistory({ limit: 20 })
    if (generation !== loadGeneration) return
    const fetched = await Promise.all(page.items.map((item) => fetchRow(item.listingId, item.lastAt ?? null)))
    if (generation !== loadGeneration) return
    rows.value = fetched.filter((row): row is HistoryRow => row !== null)
    nextCursor = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    state.value = rows.value.length > 0 ? 'success' : 'empty'
  } catch (cause) {
    if (generation !== loadGeneration) return
    const info = describePageError(cause, t('mini.tpl.failed-to-load-list'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor || loadingMore.value || !hasMore.value) return
  const generation = loadGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listBrowseHistory({ limit: 20, cursor: nextCursor })
    const fetched = await Promise.all(page.items.map((item) => fetchRow(item.listingId, item.lastAt ?? null)))
    // 在途期间清空/重载过列表：这一页属于旧游标，拼回去等于把刚清掉的足迹复活。
    if (generation !== loadGeneration) return
    rows.value = [...rows.value, ...fetched.filter((row): row is HistoryRow => row !== null)]
    nextCursor = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    if (generation === loadGeneration) {
      moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    }
  } finally {
    loadingMore.value = false
  }
}

async function clearAll(): Promise<void> {
  if (clearing.value) return
  const confirmed = await Taro.showModal({
    title: t('mini.secondhandV2.clearHistory'),
    content: t('mini.secondhandV2.clearHistoryConfirm'),
  }).catch(() => ({ confirm: false, cancel: true }))
  if (!confirmed.confirm) return
  clearing.value = true
  try {
    await clearBrowseHistory()
    // 清空即新一代：在途 loadMore 回来时必须丢弃，否则已清空的列表又拼出旧页。
    loadGeneration += 1
    rows.value = []
    nextCursor = null
    hasMore.value = false
    state.value = 'empty'
    Taro.showToast({ title: t('mini.secondhandV2.historyCleared'), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.common.operationFailed')), icon: 'none' })
  } finally {
    clearing.value = false
  }
}

useReachBottom(() => void loadMore())

onMounted(() => void load())
</script>

<style lang="scss">
.v2-history {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  box-sizing: border-box;
  padding-bottom: calc(env(safe-area-inset-bottom) + 24rpx);
  &__bar {
    display: flex; align-items: center; justify-content: space-between;
    padding: 20rpx 28rpx 12rpx;
  }
  &__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text); }
  &__clear {
    margin: 0; padding: 0 24rpx; height: 56rpx; line-height: 56rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(23rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__list { display: flex; flex-direction: column; }
  &__row {
    display: flex; align-items: center; gap: 20rpx;
    padding: 20rpx 28rpx;
    border-bottom: 1rpx solid var(--feige-hairline);
    &:last-child { border-bottom: 0; }
    &:active { background: var(--feige-surface-muted); }
  }
  &__cover {
    width: 120rpx; height: 120rpx; border-radius: var(--feige-radius-md);
    overflow: hidden; background: var(--feige-surface-muted); flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
  }
  &__cover-img { width: 100%; height: 100%; }
  &__cover-ph { font-size: calc(40rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6rpx; }
  &__item-title {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text);
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 1; overflow: hidden;
  }
  &__price { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-danger); }
  &__meta { font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
}
</style>
