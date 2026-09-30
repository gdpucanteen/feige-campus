<template>
  <view class="v2-feed feige-page">
    <view class="v2-feed__topbar">
      <view>
        <text class="v2-feed__eyebrow">FEIGE CAMPUS</text>
        <text class="v2-feed__headline">今天，校园里有什么新鲜事？</text>
      </view>
      <view class="v2-feed__actions">
        <view class="v2-feed__icon-button" @tap="openSearch">⌕</view>
        <view class="v2-feed__icon-button" @tap="openPublish">＋</view>
      </view>
    </view>

    <view class="v2-feed__tabs">
      <view v-for="tab in TABS" :key="tab.key" class="v2-feed__tab" :class="{ 'v2-feed__tab--active': activeTab === tab.key }" @tap="switchTab(tab.key)">
        <text>{{ tab.label }}</text>
      </view>
    </view>

    <view class="v2-feed__quick-grid">
      <view class="v2-feed__quick-card" @tap="openErrand"><text class="v2-feed__quick-icon">↗</text><text class="v2-feed__quick-title">校园跑腿</text><text class="v2-feed__quick-hint">帮你省一点时间</text></view>
      <view class="v2-feed__quick-card" @tap="openSecondhand"><text class="v2-feed__quick-icon">◌</text><text class="v2-feed__quick-title">二手好物</text><text class="v2-feed__quick-hint">让闲置继续流动</text></view>
      <view class="v2-feed__quick-card" @tap="openSchool"><text class="v2-feed__quick-icon">▦</text><text class="v2-feed__quick-title">切换学校</text><text class="v2-feed__quick-hint">切到你的其他校区</text></view>
    </view>

    <view v-if="state === 'loading'" class="v2-feed__phase">正在加载校园动态…</view>
    <view v-else-if="state === 'error'" class="v2-feed__phase v2-feed__phase--error"><text>{{ errorText }}</text><button class="feige-button v2-feed__retry" @tap="load">重新试试</button></view>
    <view v-else-if="state === 'empty'" class="v2-feed__phase"><text class="v2-feed__empty-title">这里还很安静</text><text class="v2-feed__empty-copy">发布第一条动态，和同校同学打个招呼。</text><button class="feige-button v2-feed__retry" @tap="openPublish">去发布</button></view>
    <view v-else class="v2-feed__list">
      <view v-for="item in items" :key="item.id" class="v2-feed__card" @tap="openDetail(item.id)">
        <view class="v2-feed__card-head"><view class="v2-feed__avatar">{{ (item.author?.handle || '同').slice(0, 1).toUpperCase() }}</view><view class="v2-feed__author-block" @tap.stop="openAuthor(item)"><text class="v2-feed__author" :class="{ 'v2-feed__author--link': canOpenAuthor(item) }">{{ item.author?.handle || '校园同学' }}</text><text class="v2-feed__meta">{{ item.boardName || '校园广场' }} · {{ formatDateTime(item.createdAt) }}</text></view><text v-if="item.author?.verification === 'VERIFIED'" class="v2-feed__verified">✓</text></view>
        <image v-if="coverUrlOf(item)" class="v2-feed__cover" :src="coverUrlOf(item)" mode="aspectFill" lazy-load />
        <text v-if="item.title" class="v2-feed__title">{{ item.title }}</text><text class="v2-feed__body">{{ bodyOf(item) }}</text>
        <view class="v2-feed__card-stats"><text class="v2-feed__stat-btn" @tap.stop="toggleLike(item)">{{ likedOf(item) ? '♥' : '♡' }} {{ item.stats?.reactionCount ?? 0 }}</text><text class="v2-feed__stat-btn" @tap.stop="openDetail(item.id)">◌ {{ item.stats?.commentCount ?? 0 }}</text><button class="v2-feed__stat-btn v2-feed__share-btn" open-type="share">↗ 分享</button><text class="v2-feed__time">{{ item.stats?.viewCount ?? 0 }} 次浏览</text></view>
      </view>
      <view v-if="loadingMore" class="v2-feed__more">正在加载更多…</view><view v-else-if="moreError" class="v2-feed__more v2-feed__more--error" @tap="loadMore">{{ moreError }} · 点击重试</view><view v-else-if="!exhausted" class="v2-feed__more" @tap="loadMore">加载更多</view><view v-else class="v2-feed__more v2-feed__more--end">你已经看到最新了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 首页瀑布流。
 * 互动口径（契约事实）：Content/FeedItem 不携带本人表态状态与表态 ID，
 * 点赞只能乐观更新 + 失败回滚；react 成功返回的 Reaction.id 存在本页会话内，
 * 用于本页会话内的取消赞（removeReaction）。重新进入页面后"已赞"状态以服务端为准（当前无法查询）。
 * 匿名/脱敏作者的 authorId 是稳定别名 ID，不代表真实用户，不提供用户主页跳转。
 */
import { onMounted, ref } from 'vue'
import Taro, { useDidShow, usePullDownRefresh, useReachBottom, useShareAppMessage } from '@tarojs/taro'
import { feedPager, getMediaDownloadUrl, react, removeReaction, type Content } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { errorTextOf, formatDateTime, STUDENT_VERIFY_GUIDE_TEXT, type PagePhase } from '../shared/page-utils'
const TABS = [{ key: 'RECOMMEND', label: '为你推荐' }, { key: 'FOLLOWING', label: '关注' }, { key: 'SCHOOL', label: '本校' }] as const
type TabKey = (typeof TABS)[number]['key']
const state = ref<PagePhase>('loading'); const errorText = ref(''); const activeTab = ref<TabKey>('RECOMMEND'); const items = ref<Content[]>([]); const loadingMore = ref(false); const moreError = ref(''); const exhausted = ref(false); let pager: CursorPager<Content> | null = null; let loadGeneration = 0
// 会话内已赞表：contentId → react 返回的 Reaction.id；跨页面/重进后以服务端为准
const likedReactionIds = new Map<string, string>()
const likeSubmittingIds = new Set<string>()
const coverUrls = ref<Record<string, string>>({}); let coverGeneration = 0
function bodyOf(item: Content): string { return item.accessGranted === false ? STUDENT_VERIFY_GUIDE_TEXT : item.excerpt || item.body || '' }
function openDetail(id: string): void { if (id) Taro.navigateTo({ url: `/v2/pages/content-detail/index?id=${id}` }) }
function canOpenAuthor(item: Content): boolean { return Boolean(item.author && !item.author.anonymous && !item.author.masked && item.author.authorId) }
function openAuthor(item: Content): void { if (!canOpenAuthor(item)) return; Taro.navigateTo({ url: `/v2/pages/user-profile/index?userId=${item.author?.authorId ?? ''}` }) }
function likedOf(item: Content): boolean { return likedReactionIds.has(item.id) }
function applyStats(id: string, patch: { reactionCount?: number }): void { const target = items.value.find((item) => item.id === id); if (!target) return; target.stats = { ...(target.stats ?? {}), ...patch } }
/** 卡片首图：mediaIds[0] 换短时效下载链接；失败不渲染首图，不打断信息流。 */
function coverUrlOf(item: Content): string { const mediaId = item.mediaIds?.[0]; return mediaId ? (coverUrls.value[mediaId] ?? '') : '' }
async function resolveCovers(list: Content[]): Promise<void> { const generation = ++coverGeneration; await Promise.all(list.map(async (item) => { const mediaId = item.mediaIds?.[0]; if (!mediaId || coverUrls.value[mediaId]) return; try { const download = await getMediaDownloadUrl(mediaId); if (generation === coverGeneration) coverUrls.value = { ...coverUrls.value, [mediaId]: download.url } } catch { /* 封面拉取失败：卡片只渲染文字 */ } })) }
async function toggleLike(item: Content): Promise<void> {
  if (!item.id || likeSubmittingIds.has(item.id)) return
  likeSubmittingIds.add(item.id)
  const previousCount = item.stats?.reactionCount ?? 0
  const reactionId = likedReactionIds.get(item.id)
  applyStats(item.id, { reactionCount: reactionId ? Math.max(0, previousCount - 1) : previousCount + 1 })
  try {
    if (reactionId) {
      await removeReaction(reactionId)
      likedReactionIds.delete(item.id)
    } else {
      const reaction = await react({ targetType: 'CONTENT', targetId: item.id, kind: 'LIKE' })
      likedReactionIds.set(item.id, reaction.id)
    }
  } catch (cause) {
    applyStats(item.id, { reactionCount: previousCount })
    Taro.showToast({ title: errorTextOf(cause, '点赞失败'), icon: 'none' })
  } finally {
    likeSubmittingIds.delete(item.id)
  }
}
function openSearch(): void { Taro.navigateTo({ url: '/v2/pages/search/index' }) }
function openPublish(): void { Taro.navigateTo({ url: '/v2/pages/publish/index' }) }
function openErrand(): void { Taro.navigateTo({ url: '/v2/pages-trade/errand-order/index' }) }
function openSecondhand(): void { Taro.navigateTo({ url: '/v2/pages-trade/secondhand-order/index' }) }
function openSchool(): void { Taro.navigateTo({ url: '/v2/pages/school-switch/index' }) }
// 微信分享（论坛审查 Phase 2）：此前"↗ 分享"是死文案、全端无 onShareAppMessage；
// 卡片改为 open-type=share 按钮，落地页是信息流本页
useShareAppMessage(() => ({ title: '校园圈子', path: '/v2/pages/feed/index' }))
/**
 * 首屏/切 Tab 加载。`silent` 供 useDidShow 静默刷新：不翻整页 loading、失败保留旧列表，
 * 避免每次切回 tab 都闪一次全屏 loading（本地数据仍在，刷新失败不打断浏览）。
 */
async function load(options?: { silent?: boolean }): Promise<void> {
  const silent = options?.silent === true
  const generation = ++loadGeneration
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  exhausted.value = false
  pager = feedPager({ tab: activeTab.value, limit: 10 })
  try {
    const page = await pager.next()
    if (generation !== loadGeneration) return
    items.value = page?.items ?? []
    exhausted.value = !page?.hasMore
    state.value = items.value.length ? 'success' : 'empty'
    void resolveCovers(items.value)
  } catch (cause) {
    if (generation !== loadGeneration) return
    if (!silent) {
      errorText.value = errorTextOf(cause, '内容加载失败')
      state.value = 'error'
    }
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || exhausted.value || state.value !== 'success') return
  const generation = loadGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.next()
    if (generation !== loadGeneration || !page) return
    items.value = [...items.value, ...page.items]
    exhausted.value = !page.hasMore
    void resolveCovers(page.items)
  } catch (cause) {
    if (generation === loadGeneration) moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

function switchTab(tab: TabKey): void {
  if (tab !== activeTab.value) {
    activeTab.value = tab
    void load()
  }
}

useReachBottom(() => void loadMore())

// 切回 tab 静默刷新：未读数/新内容不过夜。正在加载或出错态不打扰（错误态已有重试按钮）。
useDidShow(() => {
  if (state.value === 'success' || state.value === 'empty') void load({ silent: true })
})

// 下拉刷新：整页重新拉取，结束时收起下拉动画
usePullDownRefresh(() => {
  void load().finally(() => {
    void Taro.stopPullDownRefresh()
  })
})

defineExpose({ state, errorText, activeTab, items, loadingMore, moreError, exhausted, likedReactionIds, coverUrls, load, loadMore, switchTab, bodyOf, coverUrlOf, likedOf, canOpenAuthor, openAuthor, openDetail, toggleLike })

onMounted(() => void load())
</script>

<style lang="scss">
.v2-feed { padding: 28rpx 28rpx 56rpx; box-sizing: border-box; }
.v2-feed__topbar { display:flex; align-items:flex-start; justify-content:space-between; padding: 22rpx 0 34rpx; }.v2-feed__eyebrow { display:block; color:var(--feige-text-tertiary); font-size:20rpx; letter-spacing:4rpx; font-weight:700; }.v2-feed__headline { display:block; margin-top:12rpx; color:var(--feige-text); font-size:38rpx; line-height:1.25; font-weight:700; letter-spacing:-1rpx; }.v2-feed__actions { display:flex; gap:12rpx; }.v2-feed__icon-button { width:68rpx; height:68rpx; display:flex; align-items:center; justify-content:center; background:var(--feige-surface); border:1rpx solid var(--feige-border); border-radius:50%; font-size:38rpx; box-shadow:var(--feige-shadow-soft); }.v2-feed__tabs { display:flex; gap:30rpx; margin-bottom:24rpx; }.v2-feed__tab { padding-bottom:14rpx; color:var(--feige-text-tertiary); font-size:27rpx; font-weight:600; border-bottom:4rpx solid transparent; }.v2-feed__tab--active { color:var(--feige-text); border-bottom-color:var(--feige-text); }.v2-feed__quick-grid { display:flex; gap:12rpx; margin-bottom:28rpx; overflow:hidden; }.v2-feed__quick-card { flex:1; min-width:0; padding:20rpx 16rpx; background:var(--feige-surface); border:1rpx solid var(--feige-border); border-radius:20rpx; }.v2-feed__quick-icon { display:block; font-size:30rpx; font-weight:700; }.v2-feed__quick-title { display:block; margin-top:18rpx; font-size:25rpx; font-weight:700; }.v2-feed__quick-hint { display:block; margin-top:6rpx; color:var(--feige-text-tertiary); font-size:19rpx; white-space:nowrap; }.v2-feed__list { display:flex; flex-direction:column; gap:12rpx; }.v2-feed__card { padding:26rpx 4rpx 24rpx; border-bottom:1rpx solid var(--feige-border); }.v2-feed__card-head { display:flex; align-items:center; gap:14rpx; }.v2-feed__avatar { width:64rpx; height:64rpx; display:flex; align-items:center; justify-content:center; border-radius:50%; background:var(--feige-surface-muted); color:var(--feige-text); font-size:25rpx; font-weight:700; }.v2-feed__author-block { flex:1; display:flex; flex-direction:column; gap:4rpx; }.v2-feed__author { font-size:25rpx; font-weight:700; }.v2-feed__author--link { color:var(--feige-text); text-decoration:underline; text-underline-offset:6rpx; }.v2-feed__meta { color:var(--feige-text-tertiary); font-size:20rpx; }.v2-feed__verified { color:var(--feige-success); font-size:26rpx; font-weight:700; }.v2-feed__cover { width:100%; height:340rpx; margin:20rpx 0 0 78rpx; border-radius:16rpx; background:var(--feige-surface-muted); }.v2-feed__title { display:block; margin:20rpx 0 8rpx 78rpx; font-size:30rpx; font-weight:700; }.v2-feed__body { display:block; margin-left:78rpx; color:var(--feige-text-secondary); font-size:27rpx; line-height:1.55; display:-webkit-box; -webkit-box-orient:vertical; -webkit-line-clamp:4; overflow:hidden; }.v2-feed__card-stats { display:flex; gap:26rpx; margin:20rpx 0 0 78rpx; color:var(--feige-text-tertiary); font-size:21rpx; }.v2-feed__stat-btn { padding:4rpx 0; }.v2-feed__share-btn { background:none; border:none; margin:0; line-height:inherit; font-size:inherit; color:inherit; }.v2-feed__time { margin-left:auto; }.v2-feed__phase { padding:180rpx 0; text-align:center; color:var(--feige-text-secondary); }.v2-feed__empty-title,.v2-feed__empty-copy { display:block; }.v2-feed__empty-title { color:var(--feige-text); font-size:32rpx; font-weight:700; }.v2-feed__empty-copy { margin-top:12rpx; font-size:24rpx; }.v2-feed__retry { margin:28rpx auto 0; width:220rpx; }.v2-feed__more { padding:28rpx 0; text-align:center; color:var(--feige-text-tertiary); font-size:22rpx; }.v2-feed__more--error { color:var(--feige-danger); }
</style>
