<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-board feige-page">
    <FeigeTopbar :title="boardName || t('mini.board.title')" />

    <view v-if="boardDesc" class="v2-board__intro">
      <text class="v2-board__intro-text">{{ boardDesc }}</text>
    </view>

    <FeigeSkeleton v-if="state === 'loading'" />
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <FeigeEmpty v-else-if="state === 'empty'" icon="feige-i-message-gray" :title="t('mini.board.empty')">
      <text class="v2-board__empty-note">{{ t('mini.board.emptyNote') }}</text>
    </FeigeEmpty>

    <template v-else>
      <view v-for="item in items" :key="item.id" class="v2-board__card feige-press" @tap="openDetail(item.id)">
        <text v-if="item.title" class="v2-board__card-title">{{ item.title }}</text>
        <text v-if="item.excerpt || item.body" class="v2-board__card-text">{{ item.excerpt || item.body }}</text>
        <view class="v2-board__card-foot">
          <text class="v2-board__card-author">{{ authorName(item) }}</text>
          <view class="v2-board__card-meta">
            <!-- 互动数按契约 Content.stats 下发；0 不显示，不拿"0 次浏览"占位 -->
            <text v-if="statsLine(item)" class="v2-board__card-stat">{{ statsLine(item) }}</text>
            <text v-if="statsLine(item)" class="v2-board__card-sep">·</text>
            <text class="v2-board__card-time">{{ formatDateTime(item.createdAt) }}</text>
          </view>
        </view>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.board.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · {{ t('mini.board.retrySuffix') }}</view>
      <view v-else-if="exhausted && items.length" class="feige-more feige-more--end">{{ t('mini.board.exhausted') }}</view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { listContents, type Content } from '../../services/api/content'
import { contentDetailPath } from '../../pages/shared/content-status'
import { describePageError, errorTextOf, formatCount, formatDateTime, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

/**
 * 板块内容流（2026-11-09）：`GET /api/v2/contents?boardId=` 的页面出口。
 *
 * <p>此前校园页能列出板块（`GET /boards`），点进去却没有内容页，`content.listContents`
 * 的 `boardId` 参数全仓零消费——板块是个只能看名字的死胡同。本页按板块 id 拉游标信息流，
 * 点卡片进帖子详情；板块名/简介由校园页透传（列表接口不回简介）。
 */
const { t } = useMiniI18n()
usePageTitle('mini.board.title')
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const params = Taro.getCurrentInstance().router?.params ?? {}
const boardId = String(params.boardId ?? '')
const boardName = params.name ? decodeURIComponent(String(params.name)) : ''
const boardDesc = params.desc ? decodeURIComponent(String(params.desc)) : ''

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<Content[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(true)
let cursor: string | undefined

function authorName(item: Content): string {
  if (item.anonymous) return item.author?.anonymousName || t('mini.board.anonymous')
  return item.author?.handle || t('mini.board.anonymous')
}

/** 互动数一行：契约 Content.stats 下发，计数为 0 的项不出现（不拿"0 次浏览"占位） */
function statsLine(item: Content): string {
  const parts: string[] = []
  const views = item.stats?.viewCount ?? 0
  const comments = item.stats?.commentCount ?? 0
  if (views > 0) parts.push(`${formatCount(views)} ${t('mini.board.statsViews')}`)
  if (comments > 0) parts.push(`${formatCount(comments)} ${t('mini.board.statsComments')}`)
  return parts.join(' · ')
}

function absorb(page: { items: Content[]; nextCursor?: string | null }): void {
  items.value = [...items.value, ...page.items]
  cursor = page.nextCursor ?? undefined
  exhausted.value = !cursor
  state.value = items.value.length ? 'success' : 'empty'
}

async function load(): Promise<void> {
  state.value = 'loading'
  items.value = []
  cursor = undefined
  moreError.value = ''
  if (!boardId) {
    // 缺参不是"这个板块还没有帖子"——那是接口回了空列表才成立的结论。
    // 参数都不在，等于链接不完整，走 missing 档（灰气泡、不给注定失败的重试键）。
    state.value = 'error'
    errorKind.value = 'missing'
    errorText.value = t('mini.board.missingId')
    return
  }
  try {
    absorb(await listContents({ boardId, limit: 20 }))
  } catch (cause) {
    state.value = 'error'
    const info = describePageError(cause, t('mini.board.loadFailed'))
    errorKind.value = info.kind
    errorText.value = info.text
  }
}

async function loadMore(): Promise<void> {
  if (!cursor || loadingMore.value) return
  loadingMore.value = true
  moreError.value = ''
  try {
    absorb(await listContents({ boardId, cursor, limit: 20 }))
  } catch (cause) {
    moreError.value = errorTextOf(cause, t('mini.board.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

useReachBottom(() => { void loadMore() })

function openDetail(id: string): void {
  Taro.navigateTo({ url: contentDetailPath(id) }).catch(() => undefined)
}

void load()
</script>

<style lang="scss">
/* 页头统一走 FeigeTopbar（返回键 88rpx 热区、标题字号与全站一致），
   页面留白与全站统一为 28rpx（此前 24rpx，实测内容栏 365 vs 全站 361）。

   卡片形制（7.补.85）：原来用 `--feige-card-*` 那套，而 `--feige-card-border-width` 是 **0rpx**、
   `--feige-card-bg` 就等于 `--feige-surface`，浅色下页面底也是白的 —— 卡与背景同色又没有边框，
   实测整块只剩文字浮在白上；同目录 course / payments-detail 用的却是 `1PX border-strong`，一个组里两种形制。
   统一到第 21 轮定下的口径：surface + 1PX border-strong + radius-md + card-pad。 */
.v2-board {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 0 28rpx 80rpx;
  box-sizing: border-box;
}

.v2-board__intro {
  margin-bottom: 18rpx;
  padding: var(--feige-card-pad);
  border: 1PX solid var(--feige-border-strong);
  border-radius: var(--feige-radius-md);
  background: var(--feige-surface);
}
.v2-board__intro-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }

.v2-board__empty-glyph { width: 56rpx; height: 56rpx; }
.v2-board__empty-note { margin-top: 8rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

.v2-board__card {
  margin-bottom: 18rpx;
  padding: var(--feige-card-pad);
  border: 1PX solid var(--feige-border-strong);
  border-radius: var(--feige-radius-md);
  background: var(--feige-surface);
  display: flex;
  flex-direction: column;
  gap: 10rpx;
}
.v2-board__card-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; line-height: 1.4; }
.v2-board__card-text {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-secondary);
  line-height: 1.6;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.v2-board__card-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  margin-top: 4rpx;
  padding-top: 12rpx;
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
}
.v2-board__card-meta { display: flex; align-items: center; gap: 10rpx; flex-shrink: 0; }
.v2-board__card-sep { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); opacity: 0.6; }
.v2-board__card-author,
.v2-board__card-time,
.v2-board__card-stat { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
</style>
