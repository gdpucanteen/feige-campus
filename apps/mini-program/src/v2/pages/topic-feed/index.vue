<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-topic-feed feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <view class="v2-topic-feed__topbar">
      <view class="v2-topic-feed__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-topic-feed__back-icon" /></view>
      <view class="v2-topic-feed__head">
        <text class="v2-topic-feed__name">#{{ topicName }}</text>
      </view>
      <view v-if="shareable" class="v2-topic-feed__share feige-press" @tap="shareTopic">
        <view class="feige-i feige-i-share-gray v2-topic-feed__share-icon" />
      </view>
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.topicFeed.loading') }}</text></view>
    <!-- 停用态：契约把「话题不存在或非 ACTIVE」统一收成 404，前端无从区分二者，
         故如实合并成一句「已停用或不存在」，不给重试（重试必然同样 404）。 -->
    <view v-else-if="disabled" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-comment-gray v2-topic-feed__empty-glyph" /></view>
      <text class="feige-empty__title">{{ t('mini.topicFeed.emptyGoneTitle') }}</text>
      <text class="feige-empty__copy">{{ t('mini.topicFeed.emptyGoneCopy') }}</text>
    </view>
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <view v-else-if="state === 'empty'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-comment-gray v2-topic-feed__empty-glyph" /></view>
      <text class="feige-empty__title">{{ t('mini.topicFeed.emptyTitle') }}</text>
      <text class="feige-empty__copy">{{ t('mini.topicFeed.emptyCopy') }}</text>
    </view>
    <view v-else class="v2-topic-feed__list">
      <view v-for="item in items" :key="item.id" class="v2-topic-feed__card feige-press" @tap="openDetail(item.id)">
        <view class="v2-topic-feed__card-head">
          <view class="feige-avatar feige-avatar--md" :class="{ 'v2-topic-feed__avatar--img': displayOf(item).avatarSrc }">
            <image v-if="displayOf(item).avatarSrc" class="v2-topic-feed__avatar-img" :src="displayOf(item).avatarSrc!" mode="aspectFill" />
            <template v-else>{{ displayOf(item).initial }}</template>
          </view>
          <text class="v2-topic-feed__author">{{ displayOf(item).name }}</text>
          <!-- 匿名 + 认证标（§3.6）：匿名时认证状态不展示；角标给"匿名内容"的明示（与 feed 同口径） -->
          <view v-if="item.author?.verification === 'VERIFIED' && !displayOf(item).isAnonymous" class="feige-i feige-i-verified-blue v2-topic-feed__verified" />
          <text v-if="displayOf(item).isAnonymous" class="v2-topic-feed__anon-tag">{{ t('mini.anon.badge') }}</text>
          <!-- 内容状态标签（F3 §5.1 第 8 条）：话题流同样逐条过访问策略，作者本人会看到
               自己未过审/已下架的话题内容；与 feed/详情/个人主页共用同一枚工具与样式口径 -->
          <text v-if="!isPublicContentState(item.state)" class="v2-topic-feed__state-tag">{{ contentStateLabel(item.state) }}</text>
          <text class="v2-topic-feed__time">· {{ relativeTimeOf(item.createdAt) }}</text>
        </view>
        <text v-if="item.title" class="v2-topic-feed__title">{{ item.title }}</text>
        <text class="v2-topic-feed__body">{{ bodyOf(item) }}</text>
        <!-- 访问策略受限（accessGranted=false）：正文已替换为认证引导，封面图一并不渲染，避免图照看 -->
        <image
          v-if="item.accessGranted !== false && coverUrlOf(item)"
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
      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="!exhausted" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      <view v-else class="feige-more feige-more--end">{{ t('mini.common.exhausted') }}</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { useFontScale } from '../../shared/theme'

/**
 * V2 话题内容流（Threads 式话题聚合页）。
 * 内容视图与 feed 同一套契约 Content；卡片是只读轻量版——点赞/评论进详情页操作，
 * 本页不承担互动写路径，避免两处维护同一套乐观更新。
 *
 * <p>F4 §6.2「话题页支持最新/热门、关注、分享、举报和停用态」的落地边界：本轮只实现
 * **分享**与**停用态**——契约 {@code listTopicContents} 只有 Cursor/Limit，没有排序参数
 * （评论的 {@code sort} 是 `listComments` 独有），后端 {@code ContentListQuery.topic} 也没有
 * 排序键，故「最新/热门」无事实来源；关注与举报同样没有话题维度端点（契约只有
 * {@code followUser} 与 {@code reportContent}/{@code reportUser}/{@code reportComment}）。
 * 这三项宁可不做，也不画一根点不动的按钮或假装有排序的分栏。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { usePullDownRefresh, useReachBottom } from '@tarojs/taro'
import { getMediaDownloadUrl, getMediaDownloadUrls, topicContentsPager, type Content } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { uniqueInOrder } from '../../shared/concurrency'
import { buildShareLink } from '../../shared/share-link'
import { copyFailureHint, copyText } from '../../shared/clipboard'
import { errorTextOf, relativeTimeCn as relativeTimeOf, isResourceGone, studentVerifyGuideText, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import { contentDetailPath, contentStateLabel, isPublicContentState } from '../shared/content-status'
// 匿名展示统一口径（§3.4/§4.6）：persona 名/卡通头像走共享 helper，与 feed 同一出口
import { authorDisplay, type AuthorDisplayLabels } from '../../shared/anonymous-display'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const topicId = ref(''); const topicName = ref(t('mini.common.topic'))
const state = ref<PagePhase>('loading'); const errorText = ref(''); const errorKind = ref<PageErrorKind>('error')
const items = ref<Content[]>([]); const loadingMore = ref(false); const moreError = ref(''); const exhausted = ref(false)
/** 停用态：话题不存在或非 ACTIVE 时契约统一返回 404，页面据此呈现独立终态。 */
const disabled = ref(false)
/** 可分享：话题确实存在（有内容或暂无内容）才给分享入口，停用/错误态下分享无意义。 */
const shareable = computed(() => state.value === 'success' || state.value === 'empty')
let pager: CursorPager<Content> | null = null
let loadGeneration = 0

async function load(options?: { fresh?: boolean }) {
  if (!topicId.value) {
    state.value = 'error'; errorText.value = t('mini.tpl.missing-topic-parameter'); errorKind.value = 'error'
    return
  }
  const generation = ++loadGeneration
  state.value = 'loading'; moreError.value = ''; exhausted.value = false; disabled.value = false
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
    // 404/410 = 话题停用/不存在：走 disabled 终态（不给重试），而不是可重试的通用错误页。
    // 判据与内容详情共用 isResourceGone——同一族"目标没了"的局面，全端只有一份判断。
    if (isResourceGone(error)) { disabled.value = true; state.value = 'error'; return }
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
    if (generation === loadGeneration) moreError.value = errorTextOf(error, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

function bodyOf(item: Content): string {
  // 认证引导文案取共享常量：四处列表硬编码同一句话，改口径时会漏改，"一致"就成了假象
  if (item.accessGranted === false) return studentVerifyGuideText()
  return item.excerpt || item.title || ''
}

// ---------- 匿名/实名作者展示（与 feed 同一 helper 出口，§4.6 补 topic-feed 缺口） ----------
function anonLabels(): AuthorDisplayLabels {
  return {
    anonymousFallbackName: t('mini.tpl.anonymous-classmate'),
    unknownName: t('mini.common.campusClassmate'),
    anonymousFallbackInitial: t('mini.tpl.avatar-fallback-anonymous'),
    initialFallback: t('mini.tpl.avatar-fallback'),
  }
}
function displayOf(item: Content) { return authorDisplay(item.author ?? null, anonLabels()) }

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
    list.flatMap((item) => (item.accessGranted === false ? [] : item.mediaIds ?? []).filter((mediaId) => !coverUrls.value[mediaId])),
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

function openDetail(id: string): void { if (id) Taro.navigateTo({ url: contentDetailPath(id) }) }

/**
 * 分享话题页（F4 §6.2）：复制 H5 话题页链接，供站外粘贴打开。
 * 与内容详情页同一口径——{@link buildShareLink} 在 weapp 且未注入 {@code TARO_APP_H5_ORIGIN}
 * 时返回 null，此时明说"暂不可用"，不复制一条指向占位域名的死链（X-16）。
 */
async function shareTopic(): Promise<void> {
  const link = buildShareLink(`/v2/pages/topic-feed/index?id=${topicId.value}&name=${encodeURIComponent(topicName.value)}`)
  if (!link) {
    Taro.showToast({ title: t('mini.common.shareUnavailable'), icon: 'none' })
    return
  }
  const outcome = await copyText(link)
  Taro.showToast({ title: outcome.copied ? t('mini.tpl.topic-link-copied') : copyFailureHint(outcome.reason), icon: 'none' })
}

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
  topicName.value = params?.name ? decodeURIComponent(String(params.name)) : t('mini.common.topic')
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
/* 标题占满剩余宽度，把分享键挤到最右 */
.v2-topic-feed__head { flex: 1; min-width: 0; display: flex; align-items: center; }
.v2-topic-feed__share { display: flex; padding: 8rpx; }
.v2-topic-feed__share-icon { width: 40rpx; height: 40rpx; }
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
/* 匿名 persona 卡通头像（与 feed 同口径）：图片填满字母头像圆框 */
.v2-topic-feed__avatar--img { overflow: hidden; }
.v2-topic-feed__avatar-img { width: 100%; height: 100%; border-radius: 50%; display: block; }
.v2-topic-feed__author { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-topic-feed__verified { width: 28rpx; height: 28rpx; }
/* 匿名小角标：与 feed 的 v2-feed__anon-tag、状态标签同形（灰 pill） */
.v2-topic-feed__anon-tag {
  padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(20rpx * var(--feige-font-scale, 1)); font-weight: 600;
  white-space: nowrap; flex-shrink: 0;
}
/* 内容状态标签：与 feed 卡片、内容详情横幅、个人主页条目标签同色同形（shared/content-status） */
.v2-topic-feed__state-tag {
  padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(20rpx * var(--feige-font-scale, 1)); font-weight: 600; white-space: nowrap;
}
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
