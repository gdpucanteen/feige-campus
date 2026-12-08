<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="fontScaleMeta" />
  <view class="v2-legacy-forum-comments feige-page">
    <FeigeTopbar :title="t('mini.legacyForumComments.title')" />
    <view class="v2-legacy-forum-comments__notice">{{ t('mini.legacyForumComments.notice') }}</view>
    <view v-if="state === 'loading'" class="v2-legacy-forum-comments__state">{{ t('mini.common.loading') }}</view>
    <view v-else-if="state === 'error'" class="v2-legacy-forum-comments__state">
      <text>{{ errorText }}</text>
      <button class="feige-btn feige-btn--ghost" @tap="load">{{ t('mini.common.retry') }}</button>
    </view>
    <view v-else-if="items.length === 0" class="v2-legacy-forum-comments__empty">
      {{ t('mini.legacyForumComments.empty') }}
    </view>
    <view v-else class="v2-legacy-forum-comments__list">
      <view v-for="item in items" :key="item.id" class="feige-card v2-legacy-forum-comments__card">
        <text class="v2-legacy-forum-comments__private">{{ t('mini.legacyForumComments.private') }}</text>
        <text class="v2-legacy-forum-comments__body">{{ item.body }}</text>
        <text class="v2-legacy-forum-comments__meta">{{ formatCreatedAt(item.createdAt) }}</text>
        <button class="feige-btn feige-btn--ghost" @tap="openContent(item.contentId)">
          {{ t('mini.legacyForumComments.openContent') }}
        </button>
        <button v-if="item.status === 'VISIBLE'" class="feige-btn feige-btn--ghost"
          :disabled="deletingId !== '' || publishingId !== '' || republishedIds.has(item.id)" @tap="republish(item)">
          {{ publishingId === item.id ? t('mini.common.submitting') : republishedIds.has(item.id)
            ? t('mini.legacyForumComments.republished') : t('mini.legacyForumComments.republish') }}
        </button>
        <button class="feige-btn feige-btn--ghost" :disabled="deletingId !== '' || publishingId !== ''" @tap="remove(item)">
          {{ deletingId === item.id ? t('mini.common.submitting') : t('mini.legacyForumComments.delete') }}
        </button>
      </view>
      <button v-if="hasMore" class="feige-btn feige-btn--ghost" :disabled="loadingMore" @tap="loadMore">
        {{ loadingMore ? t('mini.common.loading') : t('mini.legacyForumComments.more') }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useMiniI18n } from '../../i18n'
import { feigeToast } from '../../shared/toast'
import { contentDetailPath } from '../../pages/shared/content-status'
import { useFontScale } from '../../shared/theme'
import { usePageTitle } from '../../shared/use-page-title'
import { deleteComment, listMyLegacyAnonymousComments, republishLegacyAnonymousComment, type LegacyAnonymousComment } from '../../services/api/content'
import { generateIdempotencyKey } from '../../services/api/client'
import { errorTextOf, type PagePhase } from '../../pages/shared/page-utils'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'

const { t } = useMiniI18n()
usePageTitle('mini.legacyForumComments.title')
const { pageMetaStyle: fontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const state = ref<PagePhase>('loading')
const errorText = ref('')
const items = ref<LegacyAnonymousComment[]>([])
const cursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const deletingId = ref('')
const publishingId = ref('')
const republishedIds = ref(new Set<string>())
const repostKeyPrefix = 'v2-legacy-forum-comment-repost:'

async function load(nextCursor?: string): Promise<void> {
  if (!nextCursor) { state.value = 'loading'; errorText.value = '' }
  try {
    const page = await listMyLegacyAnonymousComments({ limit: 20, ...(nextCursor ? { cursor: nextCursor } : {}) })
    items.value = nextCursor ? [...items.value, ...page.items] : page.items
    cursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause, t('mini.legacyForumComments.loadFailed'))
    if (nextCursor) feigeToast(errorText.value)
    else state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!cursor.value || loadingMore.value) return
  loadingMore.value = true
  try { await load(cursor.value) } finally { loadingMore.value = false }
}

async function remove(item: LegacyAnonymousComment): Promise<void> {
  if (deletingId.value) return
  const result = await Taro.showModal({ title: t('mini.legacyForumComments.deleteTitle'),
    content: t('mini.legacyForumComments.deleteConfirm'), confirmText: t('mini.legacyForumComments.delete'),
    confirmColor: '#d94c42' })
  if (!result.confirm) return
  deletingId.value = item.id
  try {
    await deleteComment(item.id)
    items.value = items.value.filter(entry => entry.id !== item.id)
    feigeToast(t('mini.legacyForumComments.deleted'), { icon: 'success' })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.legacyForumComments.deleteFailed')))
  } finally { deletingId.value = '' }
}

async function republish(item: LegacyAnonymousComment): Promise<void> {
  if (publishingId.value || deletingId.value || republishedIds.value.has(item.id) || item.status !== 'VISIBLE') return
  const result = await Taro.showModal({ title: t('mini.legacyForumComments.republishTitle'),
    content: t('mini.legacyForumComments.republishConfirm'), confirmText: t('mini.legacyForumComments.republish'),
    confirmColor: '#2878ff' })
  if (!result.confirm) return
  publishingId.value = item.id
  try {
    // 回复会脱离旧匿名楼层，明确按新实名主评论发布。保留源记录专属键，弱网或页面重进时重放同一结果。
    const storageKey = `${repostKeyPrefix}${item.id}`
    let key = String(Taro.getStorageSync(storageKey) || '')
    if (!/^[A-Za-z0-9_-]{8,64}$/.test(key)) {
      key = generateIdempotencyKey()
      Taro.setStorageSync(storageKey, key)
    }
    await republishLegacyAnonymousComment(item.id, { idempotencyKey: key })
    republishedIds.value = new Set(republishedIds.value).add(item.id)
    feigeToast(t('mini.legacyForumComments.republished'), { icon: 'success' })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.legacyForumComments.republishFailed')))
  } finally { publishingId.value = '' }
}

function openContent(contentId: string): void {
  Taro.navigateTo({ url: contentDetailPath(contentId) })
}

function formatCreatedAt(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

onMounted(() => { void load() })
defineExpose({ state, errorText, items, cursor, hasMore, loadingMore, deletingId, publishingId, republishedIds, load, loadMore, remove, republish, openContent })
</script>

<style lang="scss">
.v2-legacy-forum-comments {
  min-height: 100vh;
  min-height: 100dvh;
  padding: 0 28rpx 40rpx;
  box-sizing: border-box;
  &__notice, &__empty, &__state { margin: 24rpx 0; color: var(--text-secondary); font-size: calc(26rpx * var(--feige-font-scale, 1)); line-height: 1.6; }
  &__list { display: flex; flex-direction: column; gap: 20rpx; }
  &__card { display: flex; flex-direction: column; gap: 18rpx; padding: 26rpx; }
  &__private { color: var(--brand-primary); font-size: calc(23rpx * var(--feige-font-scale, 1)); }
  &__body { color: var(--text-primary); font-size: calc(28rpx * var(--feige-font-scale, 1)); white-space: pre-wrap; overflow-wrap: anywhere; }
  &__meta { color: var(--text-secondary); font-size: calc(22rpx * var(--feige-font-scale, 1)); }
}
</style>
