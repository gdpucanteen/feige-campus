<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-history feige-page">
    <!-- 公共页头（FeigeTopbar）：标题居中，右侧"清空"走 right 插槽，与管理员订单同一形制 -->
    <FeigeTopbar :title="t('mini.secondhandV2.browseHistory')" inset>
      <template #right>
        <button v-if="rows.length > 0" class="v2-history__clear" :disabled="clearing" @tap="clearAll">
          {{ clearing ? t('mini.common.processing') : t('mini.secondhandV2.clearHistory') }}
        </button>
      </template>
    </FeigeTopbar>

    <FeigeSkeleton v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <FeigeEmpty
      v-else-if="rows.length === 0"
      icon="feige-i-time-indigo"
      :title="t('mini.secondhandV2.noBrowseHistory')"
    />

    <view v-else class="v2-history__list">
      <view v-for="row in rows" :key="row.listingId" class="v2-history__row feige-press" @tap="openListing(row.listingId)">
        <view class="v2-history__cover">
          <FeigeImage v-if="coverUrl(row)" class="v2-history__cover-img" :src="coverUrl(row)" mode="aspectFill" />
          <view v-else class="v2-history__cover-ph">{{ (row.title || '?').slice(0, 1) }}</view>
        </view>
        <view class="v2-history__main">
          <!-- 回查商品失败时（已删/不可见）服务端只给了 listingId：标题回落成"商品已删除"，
              价格整段不渲染——否则屏幕上就是一串 ULID 加一个孤零零的「¥」（7.补.81 实拍）。 -->
          <text class="v2-history__item-title">{{ row.title || t('mini.offers.listingGone') }}</text>
          <text v-if="row.priceYuan" class="v2-history__price feige-num">¥{{ row.priceYuan }}</text>
          <text class="v2-history__meta">{{ t('mini.secondhandV2.viewedAt', { date: formatAt(row.lastAt) }) }}</text>
        </view>
        <!-- 单条删除（2026-11-15 补齐，契约 DELETE /users/browse-history/{listingId}）：幂等 204，
             行内移除；@tap.stop 防止触发整行进详情。 -->
        <button
          class="v2-history__remove"
          :disabled="removingId === row.listingId"
          @tap.stop="removeOne(row)"
        >{{ removingId === row.listingId ? t('mini.common.processing') : t('mini.common.delete') }}</button>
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
import { feigeToast } from '../../shared/toast'
import { listBrowseHistory, clearBrowseHistory, deleteBrowseHistoryItem, getListing } from '../../services/api/trade'
import type { SecondhandListing } from '../../services/api/trade'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import { errorTextOf, describePageError, formatYuanMinor, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.secondhandV2.browseHistory')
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
/** 单条删除在途的 listingId：行级 pending，按钮切换"处理中"并禁用（防双击）。 */
const removingId = ref('')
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
    feigeToast(t('mini.secondhandV2.historyCleared'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  } finally {
    clearing.value = false
  }
}

/** 单条删除：幂等 204 → 行内移除；失败如实提示且行保留（不伪装删成功）。 */
async function removeOne(row: HistoryRow): Promise<void> {
  if (removingId.value !== '' || row.listingId === '') return
  removingId.value = row.listingId
  try {
    await deleteBrowseHistoryItem(row.listingId)
    rows.value = rows.value.filter((item) => item.listingId !== row.listingId)
    if (rows.value.length === 0) state.value = 'empty'
    feigeToast(t('mini.secondhandV2.historyItemRemoved'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  } finally {
    removingId.value = ''
  }
}

useReachBottom(() => void loadMore())

onMounted(() => void load())
</script>

<style lang="scss">
.v2-history {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  box-sizing: border-box;
  padding-bottom: calc(env(safe-area-inset-bottom) + 24rpx);
  /* 页头改走公共 FeigeTopbar（inset 由组件自带 28rpx），清空按钮放 right 插槽 */
  &__clear {
    margin: 0; padding: 0 24rpx; height: 56rpx; line-height: 56rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__list { display: flex; flex-direction: column; }
  &__row {
    display: flex; align-items: center; gap: 20rpx;
    padding: 20rpx 28rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
    &:active { background: var(--feige-surface-muted); }
  }
  &__cover {
    width: 120rpx; height: 120rpx; border-radius: var(--feige-radius-md);
    overflow: hidden; background: var(--feige-surface-muted); flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
  }
  &__cover-img { width: 100%; height: 100%; }
  &__cover-ph { font-size: calc(40rpx * var(--feige-font-scale, 1)); color: var(--feige-text-placeholder); }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6rpx; }
  &__item-title {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text);
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 1; overflow: hidden;
  }
  &__price { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-danger-text); }
  &__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 单条删除：细边幽灵按钮，右侧竖排居中；不抢整行点击 */
  &__remove {
    flex-shrink: 0; margin: 0; padding: 0 20rpx; height: 52rpx; line-height: 52rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: var(--feige-divider-width) solid var(--feige-divider-color);
    border-radius: var(--feige-radius-full);
    font-size: calc(22rpx * var(--feige-font-scale, 1));
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
}
</style>
