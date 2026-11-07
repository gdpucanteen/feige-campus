<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-my-posts feige-page">
    <view class="v2-my-posts__topbar">
      <view class="v2-my-posts__back feige-press" @tap="goBack">
        <view class="feige-i feige-i-chevron-gray v2-my-posts__back-icon" />
      </view>
      <text class="v2-my-posts__title">{{ t('mini.myPosts.title') }}</text>
      <view class="v2-my-posts__topbar-spacer" />
    </view>

    <view v-if="state === 'loading'" class="feige-phase">
      <view class="feige-spinner" />
      <text>{{ t('mini.common.loading') }}</text>
    </view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="reload" />

    <view v-else-if="items.length === 0" class="feige-phase">
      <text class="feige-empty__title">{{ t('mini.myPosts.emptyTitle') }}</text>
      <text class="feige-empty__copy">{{ t('mini.myPosts.emptyCopy') }}</text>
    </view>

    <view v-else class="v2-my-posts__list">
      <view v-for="item in items" :key="item.id" class="v2-my-posts__card">
        <view class="v2-my-posts__head">
          <view class="v2-my-posts__head-main">
            <text class="v2-my-posts__kind">{{ kindLabel(item.kind) }}</text>
            <!-- 匿名角标（§3.4）：作者中心条目让作者认得出"这条是对外匿名的"；数据源 MyContent.anonymous
                 （与 Content.anonymous 同源恒一致）；旧服务端不下发时（undefined）不渲染角标，如实缺省 -->
            <text v-if="item.anonymous" class="v2-my-posts__kind v2-my-posts__kind--anon">{{ t('mini.anon.badge') }}</text>
          </view>
          <text class="v2-my-posts__status" :class="`v2-my-posts__status--${item.status.toLowerCase()}`">
            {{ statusLabel(item.status) }}
          </text>
        </view>
        <text class="v2-my-posts__content-title">{{ item.title || t('mini.myPosts.untitled') }}</text>
        <text v-if="item.summary" class="v2-my-posts__summary">{{ item.summary }}</text>
        <text class="v2-my-posts__time">{{ formatDateTime(item.createdAt) }}</text>

        <view v-if="item.rejectReason" class="v2-my-posts__reject">
          <text class="v2-my-posts__reject-label">{{ t('mini.myPosts.rejectReason') }}</text>
          <text class="v2-my-posts__reject-text">{{ item.rejectReason }}</text>
        </view>

        <view class="v2-my-posts__actions">
          <!-- P2 修复（2026-11-07）：DRAFT 没有公开详情可看（跳详情 404/403）——不给入口 -->
          <button v-if="item.status !== 'DRAFT'" class="v2-my-posts__btn feige-press" @tap="openDetail(item)">{{ t('mini.myPosts.view') }}</button>
          <button
            v-if="item.canResubmit"
            class="v2-my-posts__btn v2-my-posts__btn--primary feige-press"
            :disabled="submittingId === item.id"
            @tap="resubmit(item)"
          >
            {{ submittingId === item.id ? t('mini.myPosts.resubmitting') : t('mini.myPosts.resubmit') }}
          </button>
        </view>
      </view>

      <view v-if="moreError" class="v2-my-posts__more" @tap="loadMore">{{ moreError }} {{ t('mini.myPosts.retry') }}</view>
      <view v-else-if="loadingMore" class="v2-my-posts__more">{{ t('mini.common.loading') }}</view>
      <view v-else-if="hasMore" class="v2-my-posts__more" @tap="loadMore">{{ t('mini.myPosts.loadMore') }}</view>
      <view v-else class="v2-my-posts__more">{{ t('mini.myPosts.noMore') }}</view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { useMiniI18n } from '../../i18n'
import { useFontScale } from '../../shared/theme'
import { myContentsPager, submitMyContent, type MyContent } from '../../services/api/content'
import { describePageError, formatDateTime, type PageErrorKind } from '../shared/page-utils'
import { contentDetailPath } from '../shared/content-status'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

/**
 * 作者中心「我的帖子」（GET /api/v2/contents/mine）：
 * 草稿/审核中/未通过/已发布都要让作者看到；未通过时展示驳回原因，DRAFT 可重新提交。
 * 归属只取签名账号，页面不接受也不传 authorId。
 */
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type Phase = 'loading' | 'success' | 'error'

const state = ref<Phase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<MyContent[]>([])
const pager = ref<ReturnType<typeof myContentsPager> | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const moreError = ref('')
const submittingId = ref('')

const KIND_KEYS: Record<string, string> = {
  POST: 'mini.myPosts.kindPost',
  QUESTION: 'mini.myPosts.kindQuestion',
  PHOTO: 'mini.myPosts.kindPhoto',
  LOST_AND_FOUND: 'mini.myPosts.kindLostFound',
  REPOST: 'mini.myPosts.kindRepost',
  POLL: 'mini.myPosts.kindPoll',
  PARTY: 'mini.myPosts.kindParty',
  ANNOUNCEMENT: 'mini.myPosts.kindAnnouncement',
  DRAFT: 'mini.myPosts.kindDraft',
}

const STATUS_KEYS: Record<string, string> = {
  DRAFT: 'mini.myPosts.statusDraft',
  UNDER_REVIEW: 'mini.myPosts.statusUnderReview',
  PUBLISHED: 'mini.myPosts.statusPublished',
  HIDDEN: 'mini.myPosts.statusHidden',
  ARCHIVED: 'mini.myPosts.statusArchived',
  DELETED: 'mini.myPosts.statusDeleted',
}

function kindLabel(kind: string): string {
  const key = KIND_KEYS[kind]
  return key ? t(key) : kind
}

function statusLabel(status: string): string {
  const key = STATUS_KEYS[status]
  return key ? t(key) : status
}

async function reload(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  moreError.value = ''
  try {
    const next = myContentsPager({ limit: 20 })
    const page = await next.next()
    pager.value = next
    items.value = page?.items ?? []
    hasMore.value = page?.hasMore ?? false
    state.value = 'success'
  } catch (cause) {
    const info = describePageError(cause, t('mini.myPosts.loadFailed'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!pager.value || loadingMore.value || !hasMore.value) return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.value.next()
    if (page) {
      items.value = [...items.value, ...page.items]
      hasMore.value = page.hasMore
    }
  } catch (cause) {
    moreError.value = describePageError(cause, t('mini.myPosts.loadFailed')).text
  } finally {
    loadingMore.value = false
  }
}

async function resubmit(item: MyContent): Promise<void> {
  if (submittingId.value) return
  submittingId.value = item.id
  try {
    await submitMyContent(item.id)
    void Taro.showToast({ title: t('mini.myPosts.resubmitted'), icon: 'success' })
    await reload()
  } catch (cause) {
    void Taro.showToast({ title: describePageError(cause, t('mini.myPosts.resubmitFailed')).text, icon: 'none' })
  } finally {
    submittingId.value = ''
  }
}

function openDetail(item: MyContent): void {
  void Taro.navigateTo({ url: contentDetailPath(item.id) })
}

function goBack(): void {
  Taro.navigateBack().catch(() => Taro.switchTab({ url: '/v2/pages/profile/index' }))
}

useReachBottom(() => { void loadMore() })
onMounted(() => { void reload() })
</script>

<style lang="scss">
.v2-my-posts {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 0 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__topbar {
    display: flex; align-items: center; height: 88rpx;
  }
  &__back { width: 64rpx; height: 64rpx; display: flex; align-items: center; justify-content: center; }
  &__back-icon { width: 36rpx; height: 36rpx; }
  &__title { flex: 1; text-align: center; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__topbar-spacer { width: 64rpx; }
  &__list { display: flex; flex-direction: column; gap: 16rpx; padding-top: 12rpx; }
  &__card {
    padding: 24rpx 0; border-bottom: 1rpx solid var(--feige-hairline);
    display: flex; flex-direction: column; gap: 10rpx;
  }
  &__head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
  &__head-main { display: flex; align-items: center; gap: 12rpx; min-width: 0; }
  &__kind { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 匿名角标变体（§3.4「复用 __kind 标签样式新增 --anon 变体」）：灰 pill，同字号 */
  &__kind--anon {
    padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); color: var(--feige-text-secondary); font-weight: 600;
    white-space: nowrap;
  }
  &__status { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__status--draft { color: var(--feige-warning); }
  &__status--under_review { color: var(--feige-cta); }
  &__status--published { color: var(--feige-success); }
  &__status--hidden, &__status--archived { color: var(--feige-text-tertiary); }
  &__content-title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__summary { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; white-space: pre-wrap; word-break: break-word; }
  &__time { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__reject {
    margin-top: 6rpx; padding: 16rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-warning-bg); display: flex; flex-direction: column; gap: 6rpx;
  }
  &__reject-label { font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-warning); }
  &__reject-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.6; word-break: break-word; }
  &__actions { display: flex; gap: 16rpx; margin-top: 8rpx; }
  &__btn {
    margin: 0; padding: 0 28rpx; height: 64rpx; line-height: 64rpx;
    border-radius: var(--feige-radius-full); border: 0;
    background: var(--feige-surface-muted); color: var(--feige-text);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    &::after { border: 0; }
    &--primary { background: var(--feige-cta); color: #fff; font-weight: 600; }
    &[disabled] { opacity: .45; }
  }
  &__more { padding: 28rpx 0; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
}
</style>
