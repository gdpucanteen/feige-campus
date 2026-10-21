<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-search feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <view class="v2-search__bar">
      <view class="v2-search__back feige-press" :aria-label="t('mini.common.back')" @tap="goBack">
        <view class="feige-i feige-i-chevron-gray v2-search__back-icon" />
      </view>
      <view class="v2-search__field">
        <view class="feige-i feige-i-search-gray v2-search__glyph" />
        <input
          v-model="query"
          class="v2-search__input"
          :placeholder="placeholder"
          confirm-type="search"
          @confirm="handleSearch"
        />
      </view>
      <button
        class="v2-search__go feige-press"
        :disabled="state === 'loading' || !query.trim()"
        @tap="handleSearch"
      >{{ t('mini.common.searchAction') }}</button>
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <!-- 搜索域（F4 三维度）：内容 / 用户 / 闲置。
         话题维度没有检索端点（契约只有 searchContents / searchUsers），
         话题入口以「热门话题」序号列表承担，不摆一个点不动的假 tab。 -->
    <view class="v2-search__scopes">
      <text
        class="v2-search__scope"
        :class="{ 'v2-search__scope--active': scope === 'content' }"
        @tap="switchScope('content')"
      >{{ t('mini.search.tabContent') }}</text>
      <text
        class="v2-search__scope"
        :class="{ 'v2-search__scope--active': scope === 'user' }"
        @tap="switchScope('user')"
      >{{ t('mini.search.tabUsers') }}</text>
      <text
        class="v2-search__scope"
        :class="{ 'v2-search__scope--active': scope === 'goods' }"
        @tap="switchScope('goods')"
      >{{ t('mini.search.tabListings') }}</text>
    </view>

    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.search.searching') }}</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="handleSearch" />

    <view v-else-if="state === 'empty'" class="v2-search__empty-zone">
      <view class="feige-phase v2-search__empty">
        <view class="feige-empty__icon"><view class="feige-i feige-i-search-gray v2-search__empty-glyph" /></view>
        <text class="feige-empty__title">{{ emptyTitle }}</text>
        <text v-if="searched" class="v2-search__empty-desc">{{ t('mini.search.noResults') }}</text>
      </view>
      <view v-if="!searched && scope === 'content' && hotTopics.length > 0" class="v2-search__topics">
        <view class="v2-search__topics-head"><text class="v2-search__topics-title">{{ t('mini.tpl.hot-topics') }}</text></view>
        <view class="v2-search__hot-list">
          <view
            v-for="(topic, index) in hotTopics"
            :key="topic.id"
            class="v2-search__hot-row feige-press"
            @tap="openTopic(topic)"
          >
            <text class="v2-search__hot-rank" :class="{ 'v2-search__hot-rank--top': index < 3 }">{{ index + 1 }}</text>
            <text class="v2-search__hot-name"># {{ topic.name }}</text>
          </view>
        </view>
      </view>
      <view v-if="!searched && history.length > 0" class="v2-search__history">
        <view class="v2-search__history-head">
          <text class="v2-search__history-title">{{ t('mini.tpl.search-history') }}</text>
          <text class="v2-search__history-clear feige-press" @tap="clearHistory">{{ t('mini.tpl.clear-2') }}</text>
        </view>
        <view class="v2-search__history-chips">
          <text
            v-for="word in history"
            :key="word"
            class="v2-search__chip feige-press"
            @tap="searchFromHistory(word)"
          >{{ word }}</text>
        </view>
      </view>
    </view>

    <!-- 闲置商品结果：封面 + 标题 + 卖家 + 价格，点击进商品视图 -->
    <view v-else-if="scope === 'goods'" class="v2-search__list">
      <text class="v2-search__summary">{{ t('mini.tpl.total-2') }} {{ goodsItems.length }} {{ t('mini.tpl.results') }}{{ hasMore ? t('mini.tpl.pull-up-for-more') : '' }}</text>
      <view
        v-for="listing in goodsItems"
        :key="listing.id"
        class="v2-search__goods-row feige-press"
        @tap="openListing(listing.id)"
      >
        <image v-if="goodsCoverUrlOf(listing)" class="v2-search__goods-thumb" :src="goodsCoverUrlOf(listing)" mode="aspectFill" lazy-load />
        <view v-else class="v2-search__goods-thumb v2-search__goods-thumb--ph">
          <view class="feige-i feige-i-image-gray v2-search__goods-ph-icon" />
        </view>
        <view class="v2-search__goods-main">
          <text class="v2-search__goods-title">{{ listing.title }}</text>
          <text class="v2-search__goods-seller">{{ listing.seller?.handle ?? t('mini.tpl.unknown-seller') }}</text>
        </view>
        <text class="v2-search__goods-price feige-price">¥{{ goodsPriceOf(listing) }}</text>
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.tpl.loading-more') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="!hasMore" class="feige-more feige-more--end">{{ t('mini.tpl.no-more-results') }}</view>
    </view>

    <!-- 用户域结果：只渲染契约真实返回的 handle（昵称），按 userId 进用户主页。
         不渲染认证角标 / 已关注标记——UserSummary 没有这些字段，画出来就是编造。 -->
    <view v-else-if="scope === 'user'" class="v2-search__list">
      <text class="v2-search__summary">{{ t('mini.tpl.total-2') }} {{ userItems.length }} {{ t('mini.tpl.users') }}{{ hasMore ? t('mini.tpl.pull-up-for-more') : '' }}</text>
      <view
        v-for="user in userItems"
        :key="user.userId"
        class="v2-search__user-card feige-press"
        @tap="openUser(user.userId)"
      >
        <view class="feige-i feige-i-user-gray v2-search__user-glyph" />
        <text class="v2-search__user-handle">@{{ user.handle }}</text>
        <view class="feige-i feige-i-chevron-grayLight v2-search__user-arrow" />
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.tpl.loading-more') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="!hasMore" class="feige-more feige-more--end">{{ t('mini.tpl.no-more-results') }}</view>
    </view>

    <view v-else class="v2-search__list">
      <text class="v2-search__summary">{{ t('mini.tpl.total-2') }} {{ items.length }} {{ t('mini.tpl.results-2') }}{{ hasMore ? t('mini.tpl.pull-up-for-more') : '' }}</text>
      <view
        v-for="item in items"
        :key="item.id"
        class="v2-search__card feige-press"
        @tap="openDetail(item.id)"
      >
        <view class="v2-search__card-meta">
          <text class="v2-search__board">{{ item.boardName || t('mini.tpl.square') }}</text>
          <text
            v-if="item.author?.handle"
            class="v2-search__author"
            :class="{ 'v2-search__author--link': canOpenAuthor(item) }"
            @tap.stop="openAuthor(item)"
          >@{{ item.author.handle }}</text>
          <!-- 内容状态标签（F3 §5.1 第 8 条）：检索同样过访问策略与租户收窄，
               作者本人会搜到自己未过审/已下架的帖子；与 feed/话题流同一枚工具 -->
          <text v-if="!isPublicContentState(item.state)" class="v2-search__state-tag">{{ contentStateLabel(item.state) }}</text>
        </view>
        <text v-if="item.title" class="v2-search__title">{{ item.title }}</text>
        <text class="v2-search__body">{{ bodyOf(item) }}</text>
        <!-- 话题 chips（话题系统 v1）：检索列表同 feed 口径，tap 进话题流 -->
        <view v-if="(item.topics?.length ?? 0) > 0" class="v2-search__card-topics" @tap.stop>
          <text
            v-for="topic in item.topics"
            :key="topic.id"
            class="v2-search__chip v2-search__chip--result-topic feige-press"
            @tap="openTopic(topic)"
          ># {{ topic.name }}</text>
        </view>
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.tpl.loading-more') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="!hasMore" class="feige-more feige-more--end">{{ t('mini.tpl.no-more-results') }}</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：内容搜索（/api/v2/search/contents）。
 * ES 不可用时服务端自行降级 search_mirror 读取——前端只渲染结果，不感知降级。
 * 空关键词不发请求；结果卡与瀑布流同构，accessGranted=false 渲染认证引导占位。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { getMediaDownloadUrl, searchContents, searchUsers, topicsPager, type Content, type TopicSummary, type UserSummary } from '../../services/api/content'
import { listListings } from '../../services/api/trade'
import type { SecondhandListing } from '../../services/api/trade'
import { errorTextOf, studentVerifyGuideText, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import { contentDetailPath, contentStateLabel, isPublicContentState } from '../../pages/shared/content-status'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('empty')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const query = ref('')
// 失败重试必须记住搜索词：用户在失败后清空输入框时，"重试"按钮仍应重放上一次搜索
const lastQuery = ref('')
const searched = ref(false)
const items = ref<Content[]>([])
// ---------- 游标分页（论坛 P1-21：此前只拉一页，第 21 条起永远搜不到） ----------
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const moreError = ref('')

// ---------- 搜索历史（本地最近 10 条，纯客户端无需契约） ----------
const HISTORY_KEY = 'v2_search_history'
const history = ref<string[]>(readHistory())

// ---------- 热门话题（话题系统 v1 入口）：未搜索时展示，失败静默不打扰搜索 ----------
const hotTopics = ref<TopicSummary[]>([])

/** 输入框提示按域区分：用户域搜的是昵称/handle，不是内容关键词（F4 搜索三维度）。 */
const placeholder = computed(() => {
  if (scope.value === 'goods') return t('mini.tpl.search-secondhand-titles')
  return scope.value === 'user' ? t('mini.tpl.search-by-nickname') : t('mini.tpl.search-content-keywords')
})

/** 空态标题按域区分：未搜索给引导语，搜索过给"没找到"。 */
const emptyTitle = computed(() => {
  if (!searched.value) {
    if (scope.value === 'goods') return t('mini.tpl.enter-keywords-to-search-listings')
    return scope.value === 'user' ? t('mini.tpl.enter-a-nickname-to-search-users') : t('mini.tpl.enter-keywords-to-search-content')
  }
  if (scope.value === 'goods') return t('mini.tpl.no-matching-listings-2')
  return scope.value === 'user' ? t('mini.tpl.no-matching-users') : t('mini.tpl.no-matching-content')
})

async function loadHotTopics(): Promise<void> {
  try {
    const first = await topicsPager({ limit: 8 }).next()
    hotTopics.value = first?.items ?? []
  } catch {
    // 话题未配置/接口异常：入口自然缺席，不给搜索页制造错误态
  }
}

function openTopic(topic: { id: string; name: string }): void {
  Taro.navigateTo({ url: `/v2/pages/topic-feed/index?id=${topic.id}&name=${encodeURIComponent(topic.name)}` })
}

function readHistory(): string[] {
  try {
    const raw = Taro.getStorageSync(HISTORY_KEY)
    const parsed = typeof raw === 'string' ? JSON.parse(raw) : []
    return Array.isArray(parsed) ? parsed.filter((word) => typeof word === 'string' && word.trim()).slice(0, 10) : []
  } catch {
    return []
  }
}

function saveHistory(keyword: string): void {
  const next = [keyword, ...history.value.filter((word) => word !== keyword)].slice(0, 10)
  history.value = next
  try {
    Taro.setStorageSync(HISTORY_KEY, JSON.stringify(next))
  } catch {
    // 存储不可用静默：历史是增强功能，不是关键数据
  }
}

function clearHistory(): void {
  history.value = []
  try {
    Taro.removeStorageSync(HISTORY_KEY)
  } catch {
    // 同上：静默
  }
}

function searchFromHistory(word: string): void {
  query.value = word
  void handleSearch()
}

function bodyOf(item: Content): string {
  if (item.accessGranted === false) return studentVerifyGuideText()
  return item.excerpt || item.body || ''
}

function openDetail(contentId: string): void {
  if (!contentId) return
  Taro.navigateTo({ url: contentDetailPath(contentId) })
}

// 匿名/脱敏作者的 authorId 是稳定别名 ID，不代表真实用户，不给用户主页跳转
function canOpenAuthor(item: Content): boolean {
  return Boolean(item.author && !item.author.anonymous && !item.author.masked && item.author.authorId)
}

function openAuthor(item: Content): void {
  if (!canOpenAuthor(item)) return
  Taro.navigateTo({ url: `/v2/pages/user-profile/index?userId=${item.author?.authorId ?? ''}` })
}

// 搜索代际守卫：切域/连搜时后到的旧响应不得写进新域的结果集
let searchGeneration = 0

async function handleSearch(): Promise<void> {
  const keyword = query.value.trim() || lastQuery.value
  // loading 态不拦截：代际守卫保证"最后一次搜索胜出"，切域/连点都安全
  if (!keyword) return
  const generation = ++searchGeneration
  lastQuery.value = keyword
  state.value = 'loading'
  errorText.value = ''
  try {
    if (scope.value === 'goods') {
      // 闲置商品域：走商品标题子串搜索（与二手页同一契约端点）
      const page = await listListings({ keyword, limit: 20 })
      if (generation !== searchGeneration) return
      goodsItems.value = page.items
      goodsCursor.value = page.nextCursor
      hasMore.value = page.hasMore && page.nextCursor !== null
      searched.value = true
      saveHistory(keyword)
      state.value = page.items.length === 0 ? 'empty' : 'success'
      for (const listing of page.items) void ensureGoodsCover(listing)
      return
    }
    // 用户域：走 /api/v2/search/users（注意参数是 query，不是内容域的 q）
    if (scope.value === 'user') {
      const page = await searchUsers({ query: keyword, limit: 20 })
      if (generation !== searchGeneration) return
      userItems.value = page.items
      userCursor.value = page.nextCursor
      hasMore.value = page.hasMore && page.nextCursor !== null
      searched.value = true
      saveHistory(keyword)
      state.value = page.items.length === 0 ? 'empty' : 'success'
      return
    }
    const page = await searchContents({ q: keyword, limit: 20 })
    if (generation !== searchGeneration) return
    items.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    searched.value = true
    saveHistory(keyword)
    state.value = page.items.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    if (generation !== searchGeneration) return
    const info = describePageError(cause, t('mini.tpl.search-failed-try-again-later'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  const keyword = lastQuery.value
  if (!keyword || loadingMore.value) return
  const generation = searchGeneration
  if (scope.value === 'goods') {
    if (!goodsCursor.value) return
    loadingMore.value = true
    moreError.value = ''
    try {
      const page = await listListings({ keyword, limit: 20, cursor: goodsCursor.value })
      if (generation !== searchGeneration) return
      const merged = new Map(goodsItems.value.map((item) => [item.id, item]))
      for (const item of page.items) merged.set(item.id, item)
      goodsItems.value = [...merged.values()]
      goodsCursor.value = page.nextCursor
      hasMore.value = page.hasMore && page.nextCursor !== null
      for (const listing of page.items) void ensureGoodsCover(listing)
    } catch (cause) {
      moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    } finally {
      loadingMore.value = false
    }
    return
  }
  if (scope.value === 'user') {
    if (!userCursor.value) return
    loadingMore.value = true
    moreError.value = ''
    try {
      const page = await searchUsers({ query: keyword, limit: 20, cursor: userCursor.value })
      if (generation !== searchGeneration) return
      // 按 userId 去重合并：翻页期间新用户入选会造成游标边界漂移
      const merged = new Map(userItems.value.map((user) => [user.userId, user]))
      for (const user of page.items) merged.set(user.userId, user)
      userItems.value = [...merged.values()]
      userCursor.value = page.nextCursor
      hasMore.value = page.hasMore && page.nextCursor !== null
    } catch (cause) {
      moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    } finally {
      loadingMore.value = false
    }
    return
  }
  if (!nextCursor.value) return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await searchContents({ q: keyword, limit: 20, cursor: nextCursor.value })
    if (generation !== searchGeneration) return
    // 按 id 去重合并：翻页期间新内容入选会造成游标边界漂移
    const merged = new Map(items.value.map((item) => [item.id, item]))
    for (const item of page.items) merged.set(item.id, item)
    items.value = [...merged.values()]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

// ---------- 闲置商品域（对标闲鱼全局搜索搜商品）：复用商品标题搜索契约 ----------

const scope = ref<'content' | 'goods' | 'user'>('content')
const goodsItems = ref<SecondhandListing[]>([])
const goodsCursor = ref<string | null>(null)
/** 封面直链缓存（mediaId → 短时效 URL），与商品页同一取链机制。 */
const goodsCovers = reactive<Record<string, { url: string; failed: boolean }>>({})

// ---------- 用户域（F4 搜索三维度之「用户」）：GET /api/v2/search/users ----------
// 契约 UserSummary 只有 userId + handle 两个字段——**没有认证状态、没有关注状态**
// （执行文档 §6.1 提到的这两项目前后端不返回）。这里只渲染真实拿到的昵称并按 userId 跳主页，
// 不伪造认证角标或"已关注"标记——那是把猜测当成事实。
const userItems = ref<UserSummary[]>([])
const userCursor = ref<string | null>(null)

function openUser(userId: string): void {
  if (!userId) return
  Taro.navigateTo({ url: `/v2/pages/user-profile/index?userId=${userId}` })
}

/** 统一顶栏左返回：优先回退上一页，页面栈为空时回首页 tab。 */
function goBack(): void {
  Taro.navigateBack().catch(() => Taro.switchTab({ url: '/v2/pages/feed/index' }))
}

function switchScope(next: 'content' | 'goods' | 'user'): void {
  if (scope.value === next) return
  scope.value = next
  // 使在途的旧域响应失效：后到不得写进新域
  searchGeneration += 1
  // 已有搜索词：切域即重搜；否则回到该域的初始态
  if (searched.value && lastQuery.value) {
    void handleSearch()
  } else {
    state.value = 'empty'
    items.value = []
    goodsItems.value = []
    userItems.value = []
    hasMore.value = false
  }
}

function goodsCoverUrlOf(listing: SecondhandListing): string {
  const coverId = listing.mediaIds?.[0]
  const cached = coverId ? goodsCovers[coverId] : undefined
  return cached && !cached.failed ? cached.url : ''
}

async function ensureGoodsCover(listing: SecondhandListing): Promise<void> {
  const coverId = listing.mediaIds?.[0]
  if (!coverId || goodsCovers[coverId]) return
  goodsCovers[coverId] = { url: '', failed: false }
  try {
    const download = await getMediaDownloadUrl(coverId)
    if (goodsCovers[coverId]) goodsCovers[coverId].url = download.url
  } catch {
    if (goodsCovers[coverId]) goodsCovers[coverId].failed = true
  }
}

/** 商品结果价格签：整数元省略小数。 */
function goodsPriceOf(listing: SecondhandListing): string {
  const minor = listing.priceAmountMinor
  const yuan = Math.floor(minor / 100)
  const cents = minor % 100
  return cents === 0 ? String(yuan) : `${yuan}.${String(cents).padStart(2, '0')}`
}

function openListing(listingId: string): void {
  if (listingId) void Taro.navigateTo({ url: `/v2/pages-trade/secondhand-order/index?listingId=${listingId}` })
}

useReachBottom(() => void loadMore())

defineExpose({
  state,
  errorText,
  query,
  searched,
  items,
  history,
  hotTopics,
  clearHistory,
  handleSearch,
  loadMore,
  hasMore,
  scope,
  switchScope,
  goodsItems,
  goodsCoverUrlOf,
  goodsPriceOf,
  openListing,
  bodyOf,
  openDetail,
  canOpenAuthor,
  openAuthor,
  // 用户域（F4 三维度）：供用例断言"走的是 searchUsers 而不是 searchContents"
  userItems,
  openUser,
  placeholder,
})

onMounted(() => {
  // 初始态即 empty：搜索页没有"自动加载全部"的语义
  void loadHotTopics()
})
</script>

<style lang="scss">
.v2-search {
  min-height: 100vh;
  background: var(--feige-bg);

  /* 搜索域 Tab（内容 / 闲置） */
  &__scopes {
    display: flex;
    gap: 32rpx;
    padding: 0 32rpx 16rpx;
  }
  &__scope {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    padding: 6rpx 4rpx;
    &--active {
      color: var(--feige-primary);
      font-weight: 700;
      border-bottom: 4rpx solid var(--feige-primary);
    }
  }
  /* 闲置商品结果行：去卡片阴影/边框，通栏发丝线分隔（Threads 列表口径） */
  &__goods-row {
    display: flex;
    align-items: center;
    gap: 18rpx;
    padding: 22rpx 4rpx;
    border-bottom: 1rpx solid var(--feige-hairline);
    &:last-child { border-bottom: 0; }
  }
  &__goods-thumb {
    width: 128rpx;
    height: 128rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
    flex-shrink: 0;
    &--ph { display: flex; align-items: center; justify-content: center; }
  }
  &__goods-ph-icon { width: 44rpx; height: 44rpx; opacity: 0.6; }
  &__goods-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
  &__goods-title {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    color: var(--feige-text);
    line-height: 1.45;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden;
  }
  &__goods-seller {
    font-size: calc(21rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  &__goods-price { flex-shrink: 0; font-size: calc(30rpx * var(--feige-font-scale, 1)); }
  &__bar {
    position: sticky; top: 0; z-index: 20;
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: calc(env(safe-area-inset-top, 0px) + 16rpx) 28rpx 16rpx;
    background: var(--feige-surface);
    border-bottom: 1rpx solid var(--feige-hairline);
  }
  &__back {
    width: 64rpx; height: 64rpx; flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
    margin-left: -12rpx;
  }
  &__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
  &__field {
    flex: 1;
    display: flex;
    align-items: center;
    gap: 14rpx;
    height: 76rpx;
    padding: 0 26rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
  }
  &__glyph { width: 30rpx; height: 30rpx; }
  &__input { flex: 1; height: 76rpx; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__go {
    flex-shrink: 0;
    height: 76rpx;
    line-height: 76rpx;
    padding: 0 30rpx;
    background: var(--feige-cta);
    color: #ffffff;
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(27rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__empty-zone { display: flex; flex-direction: column; }
  &__empty { gap: 12rpx; padding: 56rpx 0 12rpx; align-items: center; }
  &__empty-desc { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); text-align: center; }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__list { padding: 26rpx 28rpx; display: flex; flex-direction: column; }
  &__summary { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 用户域结果项：与内容结果卡通栏同口径，只放昵称 + 右箭头（契约只给 handle） */
  &__user-card {
    display: flex;
    align-items: center;
    gap: 18rpx;
    padding: 26rpx 4rpx;
    border-bottom: 1rpx solid var(--feige-hairline);
    &:last-child { border-bottom: 0; }
  }
  &__user-glyph { flex: none; width: 36rpx; height: 36rpx; opacity: 0.75; }
  &__user-handle { flex: 1; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__user-arrow { flex: none; width: 26rpx; height: 26rpx; opacity: 0.45; }
  /* 结果项：Threads 式通栏 + 发丝线分隔（同 dm-list 口径） */
  &__card {
    border-bottom: 1rpx solid var(--feige-hairline);
    padding: 26rpx 4rpx;
    display: flex;
    flex-direction: column;
    gap: 12rpx;
    &:last-child { border-bottom: 0; }
  }
  &__card-meta {
    display: flex;
    gap: 16rpx;
    font-size: calc(23rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
  }
  &__board { color: var(--feige-primary); font-weight: 600; }
  &__author { color: var(--feige-text-secondary); }
  &__author--link { color: var(--feige-primary); font-weight: 600; }
  /* 内容状态标签：与 feed / 话题流卡片、详情横幅同色同形（shared/content-status） */
  &__state-tag {
    margin-left: auto; padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    font-size: calc(20rpx * var(--feige-font-scale, 1)); font-weight: 600; white-space: nowrap;
  }
  &__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__body {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    line-height: 1.6;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    overflow: hidden;
  }
  &__history { padding: 8rpx 28rpx 40rpx; display: flex; flex-direction: column; gap: 18rpx; }
  &__topics { padding: 8rpx 28rpx 8rpx; display: flex; flex-direction: column; gap: 14rpx; }
  &__topics-head { display: flex; align-items: center; }
  &__topics-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  /* 热门话题：列表形式带序号（Threads/热搜口径），发丝线分隔 */
  &__hot-list { display: flex; flex-direction: column; }
  &__hot-row {
    display: flex; align-items: center; gap: 20rpx;
    padding: 20rpx 4rpx;
    border-bottom: 1rpx solid var(--feige-hairline);
    &:last-child { border-bottom: 0; }
  }
  &__hot-rank {
    width: 36rpx; flex-shrink: 0;
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
    color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums;
    text-align: center;
    &--top { color: var(--feige-cta); }
  }
  &__hot-name {
    flex: 1; min-width: 0;
    font-size: calc(27rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  &__card-topics { display: flex; flex-wrap: wrap; gap: 12rpx; }
  &__chip--result-topic {
    padding: 6rpx 18rpx;
    background: var(--feige-accent-soft);
    border: 0;
    color: var(--feige-primary);
    font-weight: 600;
  }
  &__history-head { display: flex; justify-content: space-between; align-items: center; }
  &__history-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__history-clear { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__history-chips { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__chip {
    padding: 12rpx 28rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
}
</style>
