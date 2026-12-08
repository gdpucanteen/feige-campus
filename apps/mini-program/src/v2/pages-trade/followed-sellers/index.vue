<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-followed feige-page">
    <FeigeSkeleton v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <FeigeEmpty
      v-else-if="rows.length === 0"
      icon="feige-i-user-indigo"
      :title="t('mini.secondhandV2.noFollowedSellers')"
    />

    <view v-else class="v2-followed__list">
      <view v-for="row in rows" :key="row.sellerId" class="v2-followed__row feige-press" @tap="openSellerHome(row.sellerId)">
        <view class="feige-avatar feige-avatar--md">{{ (row.handle || '?').slice(0, 1).toUpperCase() }}</view>
        <view class="v2-followed__main">
          <text class="v2-followed__handle">{{ row.handle || t('mini.secondhandV2.sellerFallback') }}</text>
          <text class="v2-followed__meta">{{ t('mini.secondhandV2.followedAt', { date: formatFollowedAt(row.followedAt) }) }}</text>
        </view>
        <button
          class="v2-followed__unfollow"
          :disabled="pendingId !== ''"
          @tap.stop="unfollow(row)"
        >{{ pendingId === row.sellerId ? t('mini.tpl.processing') : t('mini.secondhandV2.following') }}</button>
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
 * P2-1 我的关注卖家列表（GET /secondhand/sellers/followed）。
 * 契约 FollowedSellerList 只回 sellerId + followedAt，不带昵称/头像：
 * 逐 sellerId 用 listUserListings(sellerId,{limit:1}) 取一条在售商品的 seller.handle 快照补昵称。
 * 行点击进卖家主页；取关走 DELETE follow，成功后本地移除。
 */
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { listFollowedSellers, listUserListings, unfollowSeller } from '../../services/api/trade'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.secondhandV2.myFollowedSellers')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

interface FollowedRow {
  sellerId: string
  followedAt: string | null
  handle: string
}

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const rows = ref<FollowedRow[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const hasMore = ref(false)
const pendingId = ref('')
let nextCursor: string | null = null
let loadGeneration = 0

/** 用卖家任意一条在售商品的 seller.handle 快照补昵称；失败回退空串（按 sellerFallback 渲染）。 */
async function enrichHandle(sellerId: string): Promise<string> {
  try {
    const page = await listUserListings(sellerId, { limit: 1 })
    return page.items[0]?.seller?.handle ?? ''
  } catch {
    return ''
  }
}

function formatFollowedAt(iso: string | null): string {
  if (!iso) return ''
  const then = Date.parse(iso)
  if (!Number.isFinite(then)) return ''
  const d = new Date(then)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

function openSellerHome(sellerId: string): void {
  if (!sellerId) return
  void Taro.navigateTo?.({ url: `/v2/pages/user-profile/index?userId=${sellerId}` })
}

async function load(): Promise<void> {
  const generation = ++loadGeneration
  state.value = 'loading'
  errorText.value = ''
  nextCursor = null
  rows.value = []
  try {
    const page = await listFollowedSellers({ limit: 20 })
    if (generation !== loadGeneration) return
    const enriched = await Promise.all(page.items.map(async (item): Promise<FollowedRow> => ({
      sellerId: item.sellerId,
      followedAt: item.followedAt ?? null,
      handle: await enrichHandle(item.sellerId),
    })))
    if (generation !== loadGeneration) return
    rows.value = enriched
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
    const page = await listFollowedSellers({ limit: 20, cursor: nextCursor })
    const enriched = await Promise.all(page.items.map(async (item): Promise<FollowedRow> => ({
      sellerId: item.sellerId,
      followedAt: item.followedAt ?? null,
      handle: await enrichHandle(item.sellerId),
    })))
    // 在途期间取关/重载过列表：旧页属于旧游标，拼回去会让刚取关的卖家复活。
    if (generation !== loadGeneration) return
    rows.value = [...rows.value, ...enriched]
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

async function unfollow(row: FollowedRow): Promise<void> {
  if (pendingId.value) return
  pendingId.value = row.sellerId
  try {
    await unfollowSeller(row.sellerId)
    // 取关即新一代：在途 loadMore 回来时不许把刚移除的卖家重新拼进列表。
    loadGeneration += 1
    rows.value = rows.value.filter((item) => item.sellerId !== row.sellerId)
    feigeToast(t('mini.secondhandV2.unfollowSuccess'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.tpl.failed-to-unfollow')))
  } finally {
    pendingId.value = ''
  }
}

useReachBottom(() => void loadMore())

onMounted(() => void load())
</script>

<style lang="scss">
.v2-followed {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  box-sizing: border-box;
  padding-bottom: calc(env(safe-area-inset-bottom) + 24rpx);
  &__glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__list { display: flex; flex-direction: column; }
  &__row {
    display: flex; align-items: center; gap: 20rpx;
    padding: 24rpx 28rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
    &:active { background: var(--feige-surface-muted); }
  }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__handle { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__unfollow {
    /* Taro H5 的 <button> 自带 width:100%：放在 flex 行里会把主文案挤成"一字一行"，
       实测卖家名被压成竖排 7 行、日期逐字换行（7.补.81 实拍）。按内容宽度收口。 */
    flex: 0 0 auto; width: auto; white-space: nowrap;
    margin: 0; padding: 0 30rpx; height: 58rpx; line-height: 58rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
}
</style>
