<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-legacy-comments feige-page">
    <FeigeTopbar :title="t('mini.legacyComments.title')" />
    <view class="v2-legacy-comments__notice">{{ t('mini.legacyComments.notice') }}</view>
    <view v-if="state === 'loading'" class="v2-legacy-comments__state">{{ t('mini.common.loading') }}</view>
    <view v-else-if="state === 'error'" class="v2-legacy-comments__state">
      <text>{{ errorText }}</text>
      <button class="feige-btn feige-btn--ghost" @tap="load">{{ t('mini.common.retry') }}</button>
    </view>
    <view v-else-if="items.length === 0" class="v2-legacy-comments__empty">{{ t('mini.legacyComments.empty') }}</view>
    <view v-else class="v2-legacy-comments__list">
      <view v-for="item in items" :key="item.id" class="feige-card v2-legacy-comments__card">
        <text class="v2-legacy-comments__visibility">{{ t('mini.legacyComments.private') }}</text>
        <text class="v2-legacy-comments__body">{{ item.body }}</text>
        <text class="v2-legacy-comments__meta">{{ formatCreatedAt(item.createdAt) }}</text>
        <button class="feige-btn feige-btn--ghost v2-legacy-comments__listing"
          @tap="openListing(item.listingId)">{{ t('mini.legacyComments.openListing') }}</button>
        <button class="feige-btn feige-btn--ghost v2-legacy-comments__delete"
          :disabled="deletingId !== ''" @tap="remove(item)">
          {{ deletingId === item.id ? t('mini.common.submitting') : t('mini.legacyComments.delete') }}
        </button>
      </view>
      <button v-if="hasMore" class="feige-btn feige-btn--ghost" :disabled="loadingMore" @tap="loadMore">
        {{ loadingMore ? t('mini.common.loading') : t('mini.legacyComments.more') }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { feigeToast } from '../../shared/toast'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { deleteListingComment, listMyLegacyAnonymousComments, type SecondhandListingComment } from '../../services/api/trade'
import { errorTextOf, type PagePhase } from '../../pages/shared/page-utils'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'

const { t } = useMiniI18n()
usePageTitle('mini.legacyComments.title')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const state = ref<PagePhase>('loading')
const errorText = ref('')
const items = ref<SecondhandListingComment[]>([])
const cursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const deletingId = ref('')

async function load(nextCursor?: string): Promise<void> {
  if (!nextCursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  try {
    const page = await listMyLegacyAnonymousComments({ limit: 20, ...(nextCursor ? { cursor: nextCursor } : {}) })
    items.value = nextCursor ? [...items.value, ...page.items] : page.items
    cursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause, t('mini.legacyComments.loadFailed'))
    if (nextCursor) feigeToast(errorText.value)
    else state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!cursor.value || loadingMore.value) return
  loadingMore.value = true
  try { await load(cursor.value) } finally { loadingMore.value = false }
}

async function remove(item: SecondhandListingComment): Promise<void> {
  if (deletingId.value) return
  const result = await Taro.showModal({
    title: t('mini.legacyComments.deleteTitle'),
    content: t('mini.legacyComments.deleteConfirm'),
    confirmText: t('mini.legacyComments.delete'),
    confirmColor: '#d94c42',
  })
  if (!result.confirm) return
  deletingId.value = item.id
  try {
    await deleteListingComment(item.id)
    items.value = items.value.filter(entry => entry.id !== item.id)
    feigeToast(t('mini.legacyComments.deleted'), { icon: 'success' })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.legacyComments.deleteFailed')))
  } finally { deletingId.value = '' }
}

function formatCreatedAt(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

function openListing(listingId: string): void {
  Taro.navigateTo({ url: `/v2/pages-trade/secondhand-order/index?listingId=${encodeURIComponent(listingId)}` })
}

onMounted(() => { void load() })
defineExpose({ state, errorText, items, hasMore, cursor, loadingMore, deletingId, load, loadMore, remove, openListing })
</script>

<style lang="scss">
.v2-legacy-comments {
  min-height: 100vh;
  min-height: 100dvh;
  padding: 0 28rpx 40rpx;
  color: var(--feige-text-primary);
  &__notice, &__empty, &__state { padding: 28rpx 8rpx; color: var(--feige-text-secondary); line-height: 1.6; }
  &__list { display: flex; flex-direction: column; gap: 20rpx; }
  &__card { display: flex; flex-direction: column; gap: 16rpx; padding: 26rpx; }
  &__visibility { align-self: flex-start; color: var(--feige-text-secondary); font-size: calc(23rpx * var(--feige-font-scale, 1)); }
  &__body { color: var(--feige-text-primary); line-height: 1.65; overflow-wrap: anywhere; }
  &__meta { color: var(--feige-text-secondary); font-size: calc(23rpx * var(--feige-font-scale, 1)); }
  &__delete { align-self: flex-end; margin: 0; }
}
</style>
