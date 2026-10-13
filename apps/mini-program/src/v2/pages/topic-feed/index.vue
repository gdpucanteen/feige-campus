<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-topic-feed feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <view class="v2-topic-feed__topbar">
      <view class="v2-topic-feed__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-topic-feed__back-icon" /></view>
      <view class="v2-topic-feed__head">
        <text class="v2-topic-feed__name">#{{ topicName }}</text>
      </view>
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>正在加载话题内容…</text></view>
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <view v-else-if="state === 'empty'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-comment-gray v2-topic-feed__empty-glyph" /></view>
      <text class="feige-empty__title">这个话题还很安静</text>
      <text class="feige-empty__copy">暂无已通过审核的话题内容。</text>
    </view>
    <view v-else class="v2-topic-feed__list">
      <view v-for="item in items" :key="item.id" class="v2-topic-feed__card feige-press" @tap="openDetail(item.id)">
        <view class="v2-topic-feed__card-head">
          <view class="feige-avatar feige-avatar--md">{{ (item.author?.handle || '同').slice(0, 1).toUpperCase() }}</view>
          <text class="v2-topic-feed__author">{{ item.author?.handle || '校园同学' }}</text>
          <view v-if="item.author?.verification === 'VERIFIED'" class="feige-i feige-i-verified-blue v2-topic-feed__verified" />
          <text class="v2-topic-feed__time">· {{ relativeTimeOf(item.createdAt) }}</text>
        </view>
        <text v-if="item.title" class="v2-topic-feed__title">{{ item.title }}</text>
        <text class="v2-topic-feed__body">{{ bodyOf(item) }}</text>
        <image
          v-if="coverUrlOf(item)"
          class="v2-topic-feed__cover"
          :src="coverUrlOf(item)"
          mode="aspectFill"
          lazy-load
          @tap.stop="openDetail(item.id)"
        />
        <view class="v2-topic-feed__actions">
          <view class="v2-topic-feed__act">
            <view class="feige-i feige-i-heart-gray v2-topic-feed__act-icon" />
            <text v-if="(item.stats?.reactionCount ?? 0) > 0" class="v2-topic-feed__act-count">{{ item.stats?.reactionCount }}</text>
          </view>
          <view class="v2-topic-feed__act">
            <view class="feige-i feige-i-comment-gray v2-topic-feed__act-icon" />
            <text v-if="(item.stats?.commentCount ?? 0) > 0" class="v2-topic-feed__act-count">{{ item.stats?.commentCount }}</text>
          </view>
        </view>
      </view>
      <view v-if="loadingMore" class="feige-more">正在加载更多…</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="!exhausted" class="feige-more" @tap="loadMore">加载更多</view>
      <view v-else class="feige-more feige-more--end">已经到底了</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 话题内容流（Threads 式话题聚合页）。
 * 内容视图与 feed 同一套契约 Content；卡片是只读轻量版——点赞/评论进详情页操作，
 * 本页不承担互动写路径，避免两处维护同一套乐观更新。
 */
import { onMounted, ref } from 'vue'
import Taro, { usePullDownRefresh, useReachBottom } from '@tarojs/taro'
import { getMediaDownloadUrl, getMediaDownloadUrls, topicContentsPager, type Content } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { uniqueInOrder } from '../../shared/concurrency'
import { errorTextOf, relativeTimeCn as relativeTimeOf, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const topicId = ref(''); const topicName = ref('话题')
const state = ref<PagePhase>('loading'); const errorText = ref(''); const errorKind = ref<PageErrorKind>('error')
const items = ref<Content[]>([]); const loadingMore = ref(false); const moreError = ref(''); const exhausted = ref(false)
let pager: CursorPager<Content> | null = null
let loadGeneration = 0

async function load(options?: { fresh?: boolean }) {
  if (!topicId.value) {
    state.value = 'error'; errorText.value = '缺少话题参数'; errorKind.value = 'error'
    return
  }
  const generation = ++loadGeneration
  state.value = 'loading'; moreError.value = ''; exhausted.value = false
  // fresh：下拉刷新要真回源，不能被翻页器首页的 5 秒读缓存吞掉（论坛 P2-8）。
  pager = topicContentsPager(topicId.value, { limit: 20 }, options?.fresh ? { skipCache: true } : undefined)
  try {
    const page = await pager.next()
    if (generation !== loadGeneration) return
    items.value = page?.items ?? []
    exhausted.value = !page?.hasMore
    state.value = items.value.length === 0 ? 'empty' : 'success'
    void resolveCovers(items.value)
  } catch (error) {
    if (generation !== loadGeneration) return
    errorText.value = errorTextOf(error); errorKind.value = describePageError(error).kind
    state.value = 'error'
  }
}

async function loadMore() {
  if (!pager || loadingMore.value || exhausted.value || state.value !== 'success') return
  const generation = loadGeneration
  loadingMore.value = true; moreError.value = ''
  try {
    const page = await pager.next()
    if (generation !== loadGeneration || !page) return
    items.value = [...items.value, ...page.items]
    exhausted.value = !page.hasMore
    void resolveCovers(page.items)
  } catch (error) {
    if (generation === loadGeneration) moreError.value = errorTextOf(error, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

function bodyOf(item: Content): string {
  if (item.accessGranted === false) return '完成学生认证后可查看'
  return item.excerpt || item.title || ''
}

/** 卡片首图：mediaIds[0] 换短时效下载链接；失败不渲染首图，不打断话题流。 */
const coverUrls = ref<Record<string, string>>({}); let coverGeneration = 0
function coverUrlOf(item: Content): string {
  const mediaId = item.mediaIds?.[0]
  return mediaId ? (coverUrls.value[mediaId] ?? '') : ''
}
async function resolveCovers(list: Content[]): Promise<void> {
  const generation = ++coverGeneration
  // P2-7：跨卡片去重后一次批量取链，取代逐个 getMediaDownloadUrl。
  const missing = uniqueInOrder(
    list.flatMap((item) => (item.mediaIds ?? []).filter((mediaId) => !coverUrls.value[mediaId])),
  )
  if (missing.length === 0) return
  try {
    const batch = await getMediaDownloadUrls(missing)
    if (generation !== coverGeneration) return
    const next = { ...coverUrls.value }
    for (const [mediaId, entry] of Object.entries(batch.urls ?? {})) {
      next[mediaId] = entry.url
    }
    coverUrls.value = next
  } catch {
    // 批量端点不可用（老后端）→ 退化逐条，失败则省略首图
    await Promise.all(missing.map(async (mediaId) => {
      try {
        const download = await getMediaDownloadUrl(mediaId)
        if (generation === coverGeneration) coverUrls.value = { ...coverUrls.value, [mediaId]: download.url }
      } catch { /* 拉取失败：省略首图 */ }
    }))
  }
}

function openDetail(id: string): void { if (id) Taro.navigateTo({ url: `/v2/pages/content-detail/index?id=${id}` }) }

function goBack() {
  Taro.navigateBack().catch(() => Taro.switchTab({ url: '/v2/pages/feed/index' }))
}

usePullDownRefresh(async () => {
  await load({ fresh: true })
  Taro.stopPullDownRefresh()
})
useReachBottom(() => { loadMore() })

onMounted(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  topicId.value = String(params?.id ?? '')
  topicName.value = params?.name ? decodeURIComponent(String(params.name)) : '话题'
  load()
})
</script>

<style lang="scss">

.v2-topic-feed {
  padding-bottom: calc(env(safe-area-inset-bottom, 0px) + 60rpx);
}

.v2-topic-feed__topbar {
  position: sticky; top: 0; z-index: 20;
  display: flex; align-items: center; gap: 20rpx;
  padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 28rpx 20rpx;
  background: var(--feige-bg); border-bottom: 1rpx solid var(--feige-hairline);
}

.v2-topic-feed__back { display: flex; padding: 8rpx; }
/* chevron 基础字形朝右（❯）：返回键转 180° 成 ‹ */
.v2-topic-feed__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
.v2-topic-feed__name { font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }

.v2-topic-feed__empty-glyph { width: 72rpx; height: 72rpx; }

.v2-topic-feed__list { padding: 20rpx 28rpx; display: flex; flex-direction: column; }

.v2-topic-feed__card {
  display: flex; flex-direction: column; gap: 12rpx;
  padding: 28rpx 0; border-bottom: 1rpx solid var(--feige-hairline);
}

.v2-topic-feed__card-head { display: flex; align-items: center; gap: 16rpx; }
.v2-topic-feed__author { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-topic-feed__verified { width: 28rpx; height: 28rpx; }
.v2-topic-feed__time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

.v2-topic-feed__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-topic-feed__body {
  font-size: calc(28rpx * var(--feige-font-scale, 1)); line-height: 1.55; color: var(--feige-text);
  display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 4; overflow: hidden;
}

.v2-topic-feed__cover {
  width: 100%; height: 420rpx; border-radius: 20rpx; background: var(--feige-accent-soft);
}

.v2-topic-feed__actions { display: flex; align-items: center; gap: 40rpx; }
.v2-topic-feed__act { display: flex; align-items: center; gap: 8rpx; }
.v2-topic-feed__act-icon { width: 34rpx; height: 34rpx; }
.v2-topic-feed__act-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
</style>
