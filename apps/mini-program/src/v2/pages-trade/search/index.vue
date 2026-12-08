<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-search feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <LowcodeShell page-key="search-shell" />
    <view class="v2-search__bar">
      <view class="v2-search__back feige-press" :aria-label="t('mini.common.back')" @tap="goBack">
        <view class="feige-i feige-i-chevron-gray v2-search__back-icon" />
      </view>
      <view class="v2-search__field">
        <view class="feige-i feige-i-search-gray v2-search__glyph" />
        <input v-model="query" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-search__input"
          :placeholder="placeholder"
          confirm-type="search"
          @confirm="handleSearch"
          @input="onQueryInput"
        />
        <!-- 方向 B：输入即有值时出清空钮，点按复位空态（二手发现页同款 × 语系） -->
        <text v-if="query" class="v2-search__clear" @tap.stop="clearQuery">×</text>
      </view>
      <button
        class="v2-search__go feige-press"
        :disabled="state === 'loading' || !query.trim()"
        @tap="handleSearch"
      >{{ t('mini.common.searchAction') }}</button>
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <!-- 搜索域（F4 三维度 + 跑腿）：内容 / 用户 / 闲置 / 跑腿。
         话题维度没有检索端点（契约只有 searchContents / searchUsers），
         话题入口以「热门话题」序号列表承担，不摆一个点不动的假 tab。
         跑腿维度：端点契约未落定（ERRAND_KEYWORD_SEARCH_READY=false），
         未搜时浏览进行中跑腿单（listOpenErrandOrders 真实端点），
         输入关键词搜索时如实标注「待接线」，不造假结果。 -->
    <view class="v2-search__scopes">
      <text class="v2-search__scope" :class="{ 'v2-search__scope--active': scope === 'all' }" @tap="switchScope('all')">{{ t('mini.common.all') }}</text>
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
      <text
        class="v2-search__scope"
        :class="{ 'v2-search__scope--active': scope === 'errand' }"
        @tap="switchScope('errand')"
      >{{ t('mini.search.tabErrands') }}</text>
    </view>

    <FeigeSkeleton v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="handleSearch" />

    <view v-else-if="state === 'empty'" class="v2-search__empty-zone">
      <feige-error-phase v-if="!searched && suggestionError" :text="suggestionError.text" :kind="suggestionError.kind" @retry="loadHotWords" />
      <feige-error-phase v-if="!searched && scope === 'content' && topicError" :text="topicError.text" :kind="topicError.kind" @retry="loadHotTopics" />
      <FeigeEmpty class="v2-search__empty" icon="feige-i-search-gray" :title="emptyTitle">
        <text v-if="searched" class="v2-search__empty-desc">{{ t('mini.search.noResults') }}</text>
      </FeigeEmpty>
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
      <!-- 近 7 天热搜词（项2）：端点契约未落定（HOT_SEARCH_WORDS_READY=false）时 hotWords 为空，
           区块自然缺席——不编造热搜词；点击词即搜，与历史词同一行为。 -->
      <view v-if="!searched && hotWords.length > 0" class="v2-search__hotwords">
        <view class="v2-search__hotwords-head">
          <text class="v2-search__hotwords-title">{{ t('mini.search.hotWordsTitle') }}</text>
        </view>
        <view class="v2-search__hotwords-chips">
          <text
            v-for="(word, i) in hotWords"
            :key="word"
            class="v2-search__chip v2-search__chip--hot feige-press"
            @tap="searchFromHistory(word)"
          ><text v-if="i < 3" class="v2-search__hotwords-rank">{{ i + 1 }}</text>{{ word }}</text>
        </view>
      </view>
    </view>

    <!-- 闲置商品结果：封面 + 标题 + 卖家 + 价格，点击进商品视图 -->
    <view v-else-if="scope === 'all' && aggregate" class="v2-search__list">
      <text class="v2-search__summary">{{ t('mini.search.tabContent') }}</text>
      <view v-if="remedies.contents" class="v2-search__restriction">
        <text>{{ t('mini.shared.forbiddenTitle') }}</text>
        <text class="v2-search__restriction-link feige-press" @tap="openRemedy('contents')">{{ remedies.contents.label }}</text>
      </view>
      <view v-for="post in aggregate.contents.items" :key="post.id" class="v2-search__goods-row feige-press" @tap="openDetail(post.id)">{{ post.title || bodyOf(post) }}</view>
      <text v-if="aggregate.contents.hasMore" @tap="switchScope('content')">{{ t('mini.common.moreLabel') }}</text>
      <text class="v2-search__summary">{{ t('mini.search.tabUsers') }}</text>
      <view v-if="remedies.users" class="v2-search__restriction">
        <text>{{ t('mini.shared.forbiddenTitle') }}</text>
        <text class="v2-search__restriction-link feige-press" @tap="openRemedy('users')">{{ remedies.users.label }}</text>
      </view>
      <view v-for="user in aggregate.users.items" :key="user.userId" class="v2-search__goods-row feige-press" @tap="openUser(user.userId)">{{ user.displayName }}</view>
      <text v-if="aggregate.users.hasMore" @tap="switchScope('user')">{{ t('mini.common.moreLabel') }}</text>
      <text class="v2-search__summary">{{ t('mini.search.tabListings') }}</text>
      <view v-if="remedies.goods" class="v2-search__restriction">
        <text>{{ t('mini.shared.forbiddenTitle') }}</text>
        <text class="v2-search__restriction-link feige-press" @tap="openRemedy('goods')">{{ remedies.goods.label }}</text>
      </view>
      <view v-for="listing in aggregate.goods.items" :key="listing.listingId" class="v2-search__goods-row feige-press" @tap="openListing(listing.listingId)">{{ listing.title }}</view>
      <text v-if="aggregate.goods.hasMore" @tap="switchScope('goods')">{{ t('mini.common.moreLabel') }}</text>
    </view>
    <view v-else-if="scope === 'goods'" class="v2-search__list">
      <!-- 筛选三件套（2026-11-15 补齐）：类目/成色 chips + 价格区间输入 + 排序 chips；
           无关键词也可按筛选浏览全部在售（loadMore 对 goods 域放开空词闸）。 -->
      <scroll-view class="v2-search__filters" scroll-x :show-scrollbar="false">
        <view class="v2-search__filters-track">
          <text
            class="v2-search__filter-chip"
            :class="{ 'v2-search__filter-chip--active': goodsSort !== 'LATEST' }"
            @tap="goodsSort = goodsSort === 'LATEST' ? 'PRICE_ASC' : goodsSort === 'PRICE_ASC' ? 'PRICE_DESC' : 'LATEST'; onGoodsFilterChanged()"
          >{{ sortLabelOf(goodsSort) }}</text>
          <text
            v-for="cat in GOODS_CATEGORIES"
            :key="cat"
            class="v2-search__filter-chip"
            :class="{ 'v2-search__filter-chip--active': goodsCategory === cat }"
            @tap="goodsCategory = goodsCategory === cat ? '' : cat; onGoodsFilterChanged()"
          >{{ cat }}</text>
          <text
            v-for="cond in GOODS_CONDITIONS"
            :key="cond.value"
            class="v2-search__filter-chip"
            :class="{ 'v2-search__filter-chip--active': goodsCondition === cond.value }"
            @tap="goodsCondition = goodsCondition === cond.value ? '' : cond.value; onGoodsFilterChanged()"
          >{{ cond.label }}</text>
          <view class="v2-search__filter-price">
            <input v-model="goodsMinPrice" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-search__filter-input"
              type="digit"
              maxlength="9"
              :placeholder="t('mini.search.priceFrom')"
              @blur="onGoodsFilterChanged"
            />
            <text class="v2-search__filter-dash">-</text>
            <input v-model="goodsMaxPrice" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-search__filter-input"
              type="digit"
              maxlength="9"
              :placeholder="t('mini.search.priceTo')"
              @blur="onGoodsFilterChanged"
            />
            <text
              class="v2-search__filter-chip"
              :class="{ 'v2-search__filter-chip--active': goodsCategory || goodsCondition || goodsMinPrice || goodsMaxPrice || goodsSort !== 'LATEST' }"
              @tap="clearGoodsFilters"
            >{{ t('mini.tpl.clear') }}</text>
          </view>
        </view>
        <text v-if="goodsPriceRangeError" class="v2-search__filter-error">{{ goodsPriceRangeError }}</text>
      </scroll-view>
      <text class="v2-search__summary">{{ t('mini.tpl.total-2') }} {{ goodsItems.length }} {{ t('mini.tpl.results') }}{{ hasMore ? t('mini.tpl.pull-up-for-more') : '' }}</text>
      <view
        v-for="listing in goodsItems"
        :key="listing.id"
        class="v2-search__goods-row feige-press"
        @tap="openListing(listing.id)"
      >
        <FeigeImage v-if="goodsCoverUrlOf(listing)" class="v2-search__goods-thumb" :src="goodsCoverUrlOf(listing)" mode="aspectFill" />
        <view class="v2-search__goods-main">
          <text class="v2-search__goods-title"><text v-for="(seg, i) in highlightSegments(listing.title, lastQuery)" :key="i" :class="{ 'v2-search__hit': seg.hit }">{{ seg.text }}</text></text>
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

    <!-- 跑腿域结果（项1）：任务标题（物品描述/服务类型）+ 跑腿费 + 状态标签。
         未搜时浏览进行中跑腿单（真实端点 listOpenErrandOrders）；
         输入关键词搜索时端点未落定，如实渲染「待接线」提示，不造假结果。 -->
    <view v-else-if="scope === 'errand'" class="v2-search__list">
      <FeigeEmpty
        v-if="errandPending"
        class="v2-search__errand-pending"
        icon="feige-i-bolt-indigo"
        :title="t('mini.search.errandPendingTitle')"
      >
        <text class="v2-search__empty-desc">{{ t('mini.search.errandPendingDesc') }}</text>
      </FeigeEmpty>
      <template v-else>
        <text class="v2-search__summary">{{ t('mini.tpl.total-2') }} {{ errandItems.length }} {{ t('mini.search.errandUnit') }}{{ hasMore ? t('mini.tpl.pull-up-for-more') : '' }}</text>
        <view
          v-for="order in errandItems"
          :key="order.id"
          class="v2-search__errand-row feige-press"
          @tap="openErrandOrder(order.id)"
        >
          <view class="v2-search__errand-main">
            <text class="v2-search__errand-title">{{ errandTitleOf(order) }}</text>
            <text class="v2-search__errand-meta">{{ errandServiceLabel(order.serviceType) }} · {{ order.pickupLocation || '—' }} → {{ order.dropoffLocation || '—' }}</text>
          </view>
          <view class="v2-search__errand-side">
            <text class="v2-search__errand-price feige-price">¥{{ errandPriceOf(order) }}</text>
            <text class="v2-search__errand-state">{{ errandStateLabel(order.state) }}</text>
          </view>
        </view>
        <view v-if="loadingMore" class="feige-more">{{ t('mini.tpl.loading-more') }}</view>
        <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
        <view v-else-if="!hasMore && errandItems.length > 0" class="feige-more feige-more--end">{{ t('mini.tpl.no-more-results') }}</view>
      </template>
    </view>

    <view v-else class="v2-search__list">
      <text class="v2-search__summary">{{ t('mini.tpl.total-2') }} {{ items.length }} {{ t('mini.tpl.results-2') }}{{ hasMore ? t('mini.tpl.pull-up-for-more') : '' }}</text>
      <!-- 帖子简卡收口（2026-11-15）：标题/正文高亮段、状态 pill、话题 chips 归 FeigePostCard；
           板块名+@handle meta 行（作者可点进主页）仍归本页（#head 插槽） -->
      <FeigePostCard
        v-for="item in items"
        :key="item.id"
        class="v2-search__card feige-press"
        :item="item"
        :title-segments="highlightSegments(item.title ?? '', lastQuery)"
        :body-segments="highlightSegments(bodyOf(item), lastQuery)"
        :body-clamp="2"
        show-topics
        @open="openDetail(item.id)"
        @topic-tap="openTopic"
      >
        <template #head>
          <view class="v2-search__card-meta">
            <text class="v2-search__board">{{ item.boardName || t('mini.tpl.square') }}</text>
            <text
              v-if="item.author?.handle"
              class="v2-search__author"
              :class="{ 'v2-search__author--link': canOpenAuthor(item) }"
              @tap.stop="openAuthor(item)"
            >@{{ item.author.handle }}</text>
          </view>
        </template>
      </FeigePostCard>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.tpl.loading-more') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="!hasMore" class="feige-more feige-more--end">{{ t('mini.tpl.no-more-results') }}</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
    <LowcodeShell page-key="search-bottom-slot" />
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
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { aggregateSearch, type AggregateSearchResult, getMediaDownloadUrl, searchContents, searchUsers, topicsPager, searchHotWords, type Content, type HotWordItem, type TopicSummary, type UserSummary } from '../../services/api/content'
import { listListings, listOpenErrandOrders, searchErrandOrders, type ErrandOrder } from '../../services/api/trade'
import type { SecondhandListing } from '../../services/api/trade'
import { schoolActionRemedyFor, errorTextOf, studentVerifyGuideText, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import { contentDetailPath } from '../../pages/shared/content-status'
import { highlightSegments } from '../../shared/search-highlight'
import { forumDraftScope } from '../../stores/forum-draft-owner'
import { onTokensLifecycle, V2ApiError } from '../../services/api/client'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'
import FeigePostCard from '../../pages/shared/FeigePostCard.vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'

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
let activeSession = forumDraftScope().session
let detachTokens: (() => void) | undefined
const history = ref<string[]>([])

// ---------- 热门话题（话题系统 v1 入口）：未搜索时展示，失败静默不打扰搜索 ----------
const hotTopics = ref<TopicSummary[]>([])

// ---------- 近 7 天热搜词（项2）：GET /search/hot，服务端行为日志倒序 TOP ----------
const hotWords = ref<string[]>([])

// ---------- 跑腿域（项1）：浏览进行中跑腿单 + 关键词搜索（GET /errand/orders/search） ----------
const errandItems = ref<ErrandOrder[]>([])
const errandCursor = ref<string | null>(null)
/** 关键词搜索态（true 走 searchErrandOrders 翻页；false 走接单广场浏览翻页）。 */
const errandIsSearch = ref(false)
/** 关键词搜索端点异常/未接时的诚实提示态（兜底，正常不触发）。 */
const errandPending = ref(false)

/** 输入框提示按域区分：用户域搜的是昵称/handle，不是内容关键词（F4 搜索三维度）。 */
const placeholder = computed(() => {
  if (scope.value === 'goods') return t('mini.tpl.search-secondhand-titles')
  if (scope.value === 'errand') return t('mini.search.placeholderErrands')
  return scope.value === 'user' ? t('mini.tpl.search-by-nickname') : t('mini.tpl.search-content-keywords')
})

/** 空态标题按域区分：未搜索给引导语，搜索过给"没找到"。 */
const emptyTitle = computed(() => {
  if (!searched.value) {
    if (scope.value === 'goods') return t('mini.tpl.enter-keywords-to-search-listings')
    if (scope.value === 'errand') return t('mini.search.enterKeywordsToSearchErrands')
    return scope.value === 'user' ? t('mini.tpl.enter-a-nickname-to-search-users') : t('mini.tpl.enter-keywords-to-search-content')
  }
  if (scope.value === 'goods') return t('mini.tpl.no-matching-listings-2')
  if (scope.value === 'errand') return t('mini.tpl.no-matching-content')
  return scope.value === 'user' ? t('mini.tpl.no-matching-users') : t('mini.tpl.no-matching-content')
})

let topicRequest = 0
let suggestionRequest = 0
const topicError = ref<ReturnType<typeof describePageError> | null>(null)
const suggestionError = ref<ReturnType<typeof describePageError> | null>(null)

async function loadHotTopics(): Promise<void> {
  const session = activeSession
  const request = ++topicRequest
  const current = () => request === topicRequest && session === activeSession && session === forumDraftScope().session
  try {
    const first = await topicsPager({ limit: 8 }).next()
    if (!current()) return
    topicError.value = null
    hotTopics.value = first?.items ?? []
  } catch (cause) {
    if (!current()) return
    topicError.value = describePageError(cause, t('mini.common.loadMoreFailed'))
    if (cause instanceof V2ApiError && [401, 403].includes(cause.httpStatus)) hotTopics.value = []
  }
}

/** 近 7 天热搜词（项2）：失败静默，区块自然缺席（同热门话题口径）。 */
async function loadHotWords(): Promise<void> {
  const session = activeSession
  const request = ++suggestionRequest
  const current = () => request === suggestionRequest && session === activeSession && session === forumDraftScope().session
  try {
    const words: HotWordItem[] = await searchHotWords({ limit: 10 })
    if (!current()) return
    suggestionError.value = null
    history.value = readHistory()
    hotWords.value = words.map((w) => w.keyword).filter((w) => typeof w === 'string' && w.trim())
  } catch (cause) {
    if (!current()) return
    suggestionError.value = describePageError(cause, t('mini.common.loadMoreFailed'))
    if (cause instanceof V2ApiError && [401, 403].includes(cause.httpStatus)) {
      history.value = []
      hotWords.value = []
    }
  }
}

function openTopic(topic: { id: string; name: string }): void {
  Taro.navigateTo({ url: `/v2/pages/topic-feed/index?id=${topic.id}&name=${encodeURIComponent(topic.name)}` })
}

function readHistory(): string[] {
  try {
    const raw = Taro.getStorageSync(HISTORY_KEY)
    const parsed = typeof raw === 'string' ? JSON.parse(raw) : []
    const owner = forumDraftScope().owner
    if (!owner || parsed?.owner !== owner || !Array.isArray(parsed.words)) return []
    return parsed.words.filter((word: unknown) => typeof word === 'string' && word.trim()).slice(0, 10)
  } catch {
    return []
  }
}

function saveHistory(keyword: string): void {
  const owner = forumDraftScope().owner
  if (!owner || activeSession !== forumDraftScope().session) return
  const next = [keyword, ...readHistory().filter((word) => word !== keyword)].slice(0, 10)
  try {
    Taro.setStorageSync(HISTORY_KEY, JSON.stringify({ owner, words: next }))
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

// ---------- 方向 B：输入防抖（300ms 边输边搜）+ 清空复位 ----------
// 代际守卫 searchGeneration 保证连搜/切域时旧响应不回写，防抖安全。
let queryDebounceTimer: ReturnType<typeof setTimeout> | undefined

function onQueryInput(): void {
  if (queryDebounceTimer) clearTimeout(queryDebounceTimer)
  const keyword = query.value.trim()
  if (!keyword) {
    clearQuery()
    return
  }
  queryDebounceTimer = setTimeout(() => void handleSearch(), 300)
}

/** 清空输入：复位空态（历史+热门话题重新出现），不写空关键词请求。 */
function clearQuery(): void {
  searchGeneration += 1
  loadingMore.value = false
  if (queryDebounceTimer) clearTimeout(queryDebounceTimer)
  query.value = ''
  searched.value = false
  lastQuery.value = ''
  state.value = 'empty'
  items.value = []
  goodsItems.value = []
  userItems.value = []
  errandItems.value = []
  errandPending.value = false
  errandIsSearch.value = false
  nextCursor.value = null
  goodsCursor.value = null
  userCursor.value = null
  errandCursor.value = null
  hasMore.value = false
  moreError.value = ''
  aggregate.value = null
  history.value = []
  hotWords.value = []
  void loadHotWords()
  void loadHotTopics()
  // 清空后停在跑腿域时：回到浏览进行中单
  if (scope.value === 'errand') void loadOpenErrands()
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
    if (scope.value === 'all') {
      aggregate.value = null
      const result = await aggregateSearch({ q: keyword, limit: 20 }, { skipCache: true })
      if (generation !== searchGeneration) return
      aggregate.value = result
      hasMore.value = false
      searched.value = true
      saveHistory(keyword)
      state.value = result.contents.items.length || result.users.items.length || result.goods.items.length
        || Object.keys(result.restrictions ?? {}).length ? 'success' : 'empty'
      return
    }
    if (scope.value === 'errand') {
      // 跑腿域：GET /errand/orders/search?q=（可接单+进行中任务池模糊搜索）
      errandPending.value = false
      errandIsSearch.value = true
      const page = await searchErrandOrders({ q: keyword, limit: 20 })
      if (generation !== searchGeneration) return
      errandItems.value = page.items
      errandCursor.value = page.nextCursor
      hasMore.value = page.hasMore && page.nextCursor !== null
      searched.value = true
      saveHistory(keyword)
      state.value = page.items.length === 0 ? 'empty' : 'success'
      return
    }
    if (scope.value === 'goods') {
      // 闲置商品域：关键词 + 筛选三件套同源加载（与二手页同一契约端点）
      await runGoodsSearch(keyword)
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

function searchPageFailed(cause: unknown, generation: number): void {
  if (generation !== searchGeneration || activeSession !== forumDraftScope().session) return
  const fallback = t('mini.common.loadMoreFailed')
  if (cause instanceof V2ApiError && (cause.httpStatus === 403 || cause.httpStatus === 401)) {
    switch (scope.value) {
      case 'content':
        items.value = []
        nextCursor.value = null
        break
      case 'user':
        userItems.value = []
        userCursor.value = null
        break
      case 'goods':
        goodsItems.value = []
        goodsCursor.value = null
        break
      case 'errand':
        errandItems.value = []
        errandCursor.value = null
        break
    }
    moreError.value = ''
    hasMore.value = false
    const info = describePageError(cause, fallback)
    errorKind.value = info.kind
    errorText.value = info.text
    state.value = 'error'
    return
  }
  moreError.value = errorTextOf(cause, fallback)
}

async function loadMore(): Promise<void> {
  const keyword = lastQuery.value
  if (loadingMore.value) return
  const generation = searchGeneration
  if (scope.value === 'errand') {
    // 跑腿域翻页：搜索态用 searchErrandOrders({q,cursor})；浏览态用接单广场 open。
    if (errandPending.value || !errandCursor.value) return
    loadingMore.value = true
    moreError.value = ''
    try {
      const page = errandIsSearch.value
        ? await searchErrandOrders({ q: lastQuery.value, cursor: errandCursor.value, limit: 20 })
        : await listOpenErrandOrders({ cursor: errandCursor.value, limit: 20 })
      if (generation !== searchGeneration) return
      const merged = new Map(errandItems.value.map((item) => [item.id, item]))
      for (const item of page.items) merged.set(item.id, item)
      errandItems.value = [...merged.values()]
      errandCursor.value = page.nextCursor
      hasMore.value = page.hasMore && page.nextCursor !== null
    } catch (cause) {
      searchPageFailed(cause, generation)
    } finally {
      if (generation === searchGeneration) loadingMore.value = false
    }
    return
  }
  if (!keyword && scope.value !== 'goods') return
  if (scope.value === 'goods') {
    if (!goodsCursor.value) return
    loadingMore.value = true
    moreError.value = ''
    try {
      await runGoodsSearch(lastQuery.value, goodsCursor.value)
    } finally {
      if (generation === searchGeneration) loadingMore.value = false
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
      searchPageFailed(cause, generation)
    } finally {
      if (generation === searchGeneration) loadingMore.value = false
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
    searchPageFailed(cause, generation)
  } finally {
    if (generation === searchGeneration) loadingMore.value = false
  }
}

// ---------- 闲置商品域（对标闲鱼全局搜索搜商品）：复用商品标题搜索契约 ----------

const scope = ref<'all' | 'content' | 'goods' | 'user' | 'errand'>('content')
const aggregate = ref<AggregateSearchResult | null>(null)
const remedies = computed(() => {
  const restrictions = aggregate.value?.restrictions
  return {
    contents: restrictions?.contents && schoolActionRemedyFor('SCHOOL_ACTION_DENIED', restrictions.contents.recovery),
    users: restrictions?.users && schoolActionRemedyFor('SCHOOL_ACTION_DENIED', restrictions.users.recovery),
    goods: restrictions?.goods && schoolActionRemedyFor('SCHOOL_ACTION_DENIED', restrictions.goods.recovery),
  }
})
function openRemedy(group: 'contents' | 'users' | 'goods'): void {
  const remedy = remedies.value[group]
  if (remedy) void Taro.navigateTo({ url: remedy.url })
}
const goodsItems = ref<SecondhandListing[]>([])
const goodsCursor = ref<string | null>(null)
/** 封面直链缓存（mediaId → 短时效 URL），与商品页同一取链机制。 */
const goodsCovers = reactive<Record<string, { url: string; failed: boolean }>>({})

// ---------- 闲置域筛选（2026-11-15 补齐）：类目/成色/价格区间/排序，契约早已支持，此前只有关键词 ----------

const goodsCategory = ref('')
const goodsCondition = ref('')
const goodsMinPrice = ref('')
const goodsMaxPrice = ref('')
/** 价格区间反向的就地提示（AV-8）：筛选面板内一行红字，不弹 toast、不阻塞搜索。 */
const goodsPriceRangeError = ref('')
const goodsSort = ref<'LATEST' | 'PRICE_ASC' | 'PRICE_DESC' | 'RATING_DESC' | 'CURATED'>('LATEST')

/** 类目/成色与二手页同源（同一批 i18n 键）；排序三档覆盖最常用意图。 */
const GOODS_CATEGORIES = [t('mini.tpl.textbooks'), t('mini.tpl.electronics'), t('mini.tpl.daily-goods'), t('mini.tpl.beauty'), t('mini.tpl.clothing'), t('mini.tpl.sports'), t('mini.tpl.instruments'), t('mini.tpl.other')] as const
const GOODS_CONDITIONS = [
  { value: 'NEW', get label() { return t('mini.enums.data.brand-new') } },
  { value: 'LIKE_NEW', get label() { return t('mini.enums.data.like-new') } },
  { value: 'GOOD', get label() { return t('mini.enums.data.minor-wear') } },
  { value: 'FAIR', get label() { return t('mini.enums.data.visible-wear') } },
  { value: 'BROKEN', get label() { return t('mini.enums.data.needs-repair') } },
] as const

/** 元字符串 → 分整数（非法/空 → null），与二手页 discoverQuery 同一口径。 */
function goodsMinorOf(raw: string): number | null {
  const trimmed = raw.trim()
  if (!/^\d{1,6}(\.\d{1,2})?$/.test(trimmed)) return null
  const [yuanPart, fractionPart = ''] = trimmed.split('.')
  return Number(yuanPart) * 100 + Number(`${fractionPart}00`.slice(0, 2))
}

/** 闲置域统一加载：首搜与翻页共用同源参数（漏带筛选的翻页会把"无筛选"的下一页拼进筛选结果）。 */
async function runGoodsSearch(keyword: string, cursor?: string | null): Promise<void> {
  const generation = cursor ? searchGeneration : ++searchGeneration
  if (!cursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  const minMinor = goodsMinorOf(goodsMinPrice.value)
  const maxMinor = goodsMinorOf(goodsMaxPrice.value)
  // 价格区间反向（下限 > 上限）时不能再静默丢上限：筛选面板要明说"只按最低价筛"，
  // 否则用户看到的条数对不上，也不知道自己是筛错了还是没搜到（AV-8）。翻页沿用首搜口径，
  // 不重复提示，所以只在无游标的首搜更新这条错误。
  if (!cursor) {
    goodsPriceRangeError.value = minMinor !== null && maxMinor !== null && maxMinor < minMinor
      ? t('mini.search.priceRangeInverted')
      : ''
  }
  try {
    const page = await listListings({
      limit: 20,
      ...(keyword ? { keyword } : {}),
      ...(goodsCategory.value ? { category: goodsCategory.value } : {}),
      ...(goodsCondition.value ? { conditionLevel: goodsCondition.value as SecondhandListing['conditionLevel'] } : {}),
      ...(minMinor !== null ? { minPriceMinor: minMinor } : {}),
      ...(maxMinor !== null && (minMinor === null || maxMinor >= minMinor) ? { maxPriceMinor: maxMinor } : {}),
      ...(goodsSort.value !== 'LATEST' ? { sort: goodsSort.value } : {}),
      ...(cursor ? { cursor } : {}),
    })
    if (generation !== searchGeneration) return
    if (cursor) {
      const merged = new Map(goodsItems.value.map((item) => [item.id, item]))
      for (const item of page.items) merged.set(item.id, item)
      goodsItems.value = [...merged.values()]
      for (const item of page.items) void ensureGoodsCover(item)
    } else {
      goodsItems.value = page.items
      for (const listing of page.items) void ensureGoodsCover(listing)
    }
    goodsCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    searched.value = true
    if (keyword) saveHistory(keyword)
    state.value = goodsItems.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    if (generation !== searchGeneration) return
    if (cursor) {
      if (cause instanceof V2ApiError && [401, 403].includes(cause.httpStatus)) {
        searchPageFailed(cause, generation)
      } else {
        moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
      }
    } else {
      const info = describePageError(cause, t('mini.tpl.failed-to-load-listings'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

/** 筛选变化：游标归零并重搜——有词按词搜，无词按筛选浏览全部在售。 */
function onGoodsFilterChanged(): void {
  goodsCursor.value = null
  goodsItems.value = []
  hasMore.value = false
  moreError.value = ''
  void runGoodsSearch(lastQuery.value.trim())
}

/** 清空筛选：同样重搜一次，回到"只按关键词"的口径。 */
function clearGoodsFilters(): void {
  goodsCategory.value = ''
  goodsCondition.value = ''
  goodsMinPrice.value = ''
  goodsMaxPrice.value = ''
  goodsSort.value = 'LATEST'
  onGoodsFilterChanged()
}

/** 排序 chip 文案：LATEST 档显示"最新"（当前档），非默认档显示目标排序名。 */
function sortLabelOf(sort: 'LATEST' | 'PRICE_ASC' | 'PRICE_DESC' | 'RATING_DESC' | 'CURATED'): string {
  if (sort === 'PRICE_ASC') return t('mini.search.sortPriceAsc')
  if (sort === 'PRICE_DESC') return t('mini.search.sortPriceDesc')
  return t('mini.search.sortLatest')
}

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
  // H5：走外壳 routeStack（Taro.navigateBack 对 hash 直跳不生效，会点了没反应）
  if (process.env.TARO_ENV === 'h5') {
    const shellBack = (globalThis as { __feigeBack?: () => void }).__feigeBack
    if (typeof shellBack === 'function') {
      shellBack()
      return
    }
  }
  Taro.navigateBack().catch(() => Taro.switchTab({ url: '/v2/pages/feed/index' }))
}

function switchScope(next: typeof scope.value): void {
  if (scope.value === next) return
  scope.value = next
  // 使在途的旧域响应失效：后到不得写进新域
  searchGeneration += 1
  loadingMore.value = false
  moreError.value = ''
  errandPending.value = false
  errandIsSearch.value = false
  // 已有搜索词：切域即重搜；否则回到该域的初始态
  if (searched.value && lastQuery.value) {
    void handleSearch()
  } else {
    state.value = 'empty'
    items.value = []
    goodsItems.value = []
    userItems.value = []
    hasMore.value = false
    // 跑腿域未搜索时：浏览进行中跑腿单（真实端点），而非空屏
    if (next === 'errand') void loadOpenErrands()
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

// ---------- 跑腿域（项1）：进行中单浏览 + 关键词搜索待接线 ----------

/** 跑腿单标题：物品描述优先，否则服务类型词表，再不济给泛称。 */
function errandTitleOf(order: ErrandOrder): string {
  return order.itemDescription?.trim() || errandServiceLabel(order.serviceType) || t('mini.tpl.errand')
}

/** 跑腿费（long minor 分 → 元，整数省略小数），与 goodsPriceOf 同算法。 */
function errandPriceOf(order: ErrandOrder): string {
  const minor = order.rewardAmountMinor
  const yuan = Math.floor(minor / 100)
  const cents = minor % 100
  return cents === 0 ? String(yuan) : `${yuan}.${String(cents).padStart(2, '0')}`
}

/** 跑腿状态词表：与 errand-order 详情页同一枚 i18n 枚举键，不造第二套翻译。 */
function errandStateLabel(state: ErrandOrder['state']): string {
  const map: Partial<Record<ErrandOrder['state'], string>> = {
    UNPAID: t('mini.enums.data.awaiting-payment'),
    PAID: t('mini.enums.data.awaiting-acceptance'),
    ACCEPTED: t('mini.enums.data.accepted-2'),
    PICKED_UP: t('mini.enums.data.picked-up'),
    DELIVERED_AWAITING_CONFIRMATION: t('mini.enums.data.awaiting-receipt-confirmation'),
    COMPLETED_MANUAL: t('mini.enums.data.rider-completed'),
    COMPLETED_AUTO: t('mini.enums.data.auto-completed-by-system'),
    COMPLETED_ADMIN: t('mini.enums.data.completed-by-admin'),
    CANCELLED: t('mini.common.cancelled'),
    DISPUTED: t('mini.enums.data.issue-in-progress'),
    POST_COMPLETION_DISPUTE: t('mini.enums.data.after-sales-in-progress'),
  }
  return map[state] ?? state
}

/** 跑腿服务类型词表：与 errand-order 详情页同一枚 i18n 枚举键。 */
function errandServiceLabel(serviceType: ErrandOrder['serviceType']): string {
  const map: Partial<Record<NonNullable<ErrandOrder['serviceType']>, string>> = {
    PICKUP_PACKAGE: t('mini.enums.data.parcel-pickup'),
    DELIVER_PACKAGE: t('mini.enums.data.parcel-drop-off'),
    BUY_ERRAND: t('mini.enums.data.purchase-on-behalf'),
    QUEUE: t('mini.enums.data.queue-service'),
    OTHER: t('mini.enums.data.other-errand'),
  }
  return (serviceType && map[serviceType]) || ''
}

function openErrandOrder(orderId: string): void {
  // P1 修复（2026-11-06）：errand-order 只读 ?id=（此前发 ?orderId= 永远进不了详情）
  if (orderId) void Taro.navigateTo({ url: `/v2/pages-trade/errand-order/index?id=${encodeURIComponent(orderId)}` })
}

/** 浏览进行中跑腿单（真实端点 listOpenErrandOrders，无关键词）。 */
async function loadOpenErrands(): Promise<void> {
  const generation = searchGeneration
  state.value = 'loading'
  errandPending.value = false
  errandIsSearch.value = false
  try {
    const page = await listOpenErrandOrders({ limit: 20 })
    if (generation !== searchGeneration) return
    errandItems.value = page.items
    errandCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    state.value = page.items.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    if (generation !== searchGeneration) return
    const info = describePageError(cause, t('mini.tpl.search-failed-try-again-later'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

useReachBottom(() => void loadMore())

defineExpose({
  state,
  errorText,
  query,
  lastQuery,
  searched,
  items,
  history,
  hotTopics,
  clearHistory,
  handleSearch,
  onQueryInput,
  clearQuery,
  highlightSegments,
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
  // 跑腿域（项1）：供用例断言浏览进行中单 / 关键词待接线
  errandItems,
  errandPending,
  errandTitleOf,
  errandPriceOf,
  errandStateLabel,
  errandServiceLabel,
  openErrandOrder,
  loadOpenErrands,
  // 热搜词（项2）：供用例断言开关与渲染
  hotWords,
  loadHotWords,
  placeholder,
})

onMounted(() => {
  detachTokens = onTokensLifecycle(() => {
    const session = forumDraftScope().session
    if (session === activeSession) return
    activeSession = session
    errorText.value = ''
    hotTopics.value = []
    for (const key of Object.keys(goodsCovers)) delete goodsCovers[key]
    clearQuery()
  })
  // 作用域直达：?scope=goods|user|errand 决定初始 tab，非法值保持默认 content（不猜）。
  const initialScope = Taro.useRouter?.().params?.scope
  if (initialScope === 'all' || initialScope === 'goods' || initialScope === 'user' || initialScope === 'errand') {
    scope.value = initialScope
  }
  // 初始态即 empty：搜索页没有"自动加载全部"的语义
  void loadHotTopics()
  void loadHotWords()
})

onUnmounted(() => {
  suggestionRequest += 1
  topicRequest += 1
  detachTokens?.()
  searchGeneration += 1
  if (queryDebounceTimer) { clearTimeout(queryDebounceTimer); queryDebounceTimer = undefined }
})
</script>

<style lang="scss">
.v2-search {
  min-height: 100vh;
  min-height: 100dvh;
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
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__goods-thumb {
    width: 128rpx;
    height: 128rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
    flex-shrink: 0;
  }
  &__goods-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
  &__goods-title {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    color: var(--feige-text);
    line-height: 1.45;
    word-break: break-word;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden;
  }
  &__goods-seller {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  &__goods-price { flex-shrink: 0; font-size: calc(32rpx * var(--feige-font-scale, 1)); }
  /* 跑腿结果行（项1）：标题+取送地 左，价格+状态 右，发丝线分隔 */
  &__errand-row {
    display: flex; align-items: center; gap: 18rpx;
    padding: 22rpx 4rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__errand-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
  &__errand-title {
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  &__errand-meta {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  &__errand-side { flex-shrink: 0; display: flex; flex-direction: column; align-items: flex-end; gap: 6rpx; }
  &__errand-price { font-size: calc(32rpx * var(--feige-font-scale, 1)); }
  &__errand-state {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
    padding: 2rpx 12rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted);
  }
  &__errand-pending { display: flex; flex-direction: column; align-items: center; gap: 12rpx; padding: 56rpx 0; text-align: center; }
  /* 热搜词 chips（项2）：排行前三加序号 */
  &__hotwords { padding: 8rpx 28rpx 40rpx; display: flex; flex-direction: column; gap: 14rpx; }
  &__hotwords-head { display: flex; align-items: center; }
  &__hotwords-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__hotwords-chips { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__chip--hot { display: flex; align-items: center; gap: 8rpx; }
  &__hotwords-rank { color: var(--feige-primary); font-weight: 700; font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  /* 搜索栏：与公共 FeigeTopbar 同高（88rpx = 46px）——返回键 64rpx、字段 68rpx、上下各 10rpx */
  &__bar {
    position: sticky; top: 0; z-index: 20;
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: calc(env(safe-area-inset-top, 0px) + 10rpx) 28rpx 10rpx;
    background: var(--feige-bg);
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
  }
  &__back {
    width: 64rpx; height: 64rpx; flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
    margin-left: -12rpx;
  }
  &__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
  &__field {
    flex: 1;
    position: relative;
    display: flex;
    align-items: center;
    gap: 14rpx;
    height: 68rpx;
    padding: 0 26rpx;
    background: var(--feige-field-bg);
    border-radius: var(--feige-radius-full);
  }
  /* 占位叠层：跳过左侧 30rpx 图标 + 14rpx 间距，与输入文字起点对齐 */
  &__glyph { width: 30rpx; height: 30rpx; }
  &__input { flex: 1; height: 68rpx; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  /* 方向 B：输入框清空钮（与二手发现页 × 同语系） */
  &__clear {
    flex-shrink: 0;
    width: 40rpx; height: 40rpx; line-height: 40rpx; text-align: center;
    border-radius: 50%;
    background: var(--feige-border);
    color: var(--feige-text-tertiary);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
  }
  /* 方向 B：命中高亮（品牌主色加粗，Threads/小红书同口径） */
  &__hit { color: var(--feige-primary); font-weight: 700; }
  &__go {
    flex-shrink: 0;
    /* Taro H5 原生 button 默认 width:100%，在 flex 行内会吃满容器把搜索条顶出视口 */
    width: auto;
    height: 68rpx;
    line-height: 68rpx;
    padding: 0 30rpx;
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &::after { border: 0; }
    /* 禁用态不压整颗蓝底：换灰面 + 次级字，保证可读 */
    &[disabled] {
      opacity: 1;
      background: var(--feige-surface-muted);
      color: var(--feige-text-secondary);
    }
  }
  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__empty-zone { display: flex; flex-direction: column; }
  &__empty { gap: 16rpx; padding: 48rpx 0 24rpx; align-items: center; }
  &__empty-desc { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); text-align: center; }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__list { padding: 26rpx 28rpx; display: flex; flex-direction: column; }
  &__summary { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 闲置域筛选行（2026-11-15 补齐）：横向滚动 chips + 价格区间输入，与二手页筛选同一形制 */
  &__filters {
    display: block;
    width: 100%;
    overflow-x: auto;
    overflow-y: hidden;
    -webkit-overflow-scrolling: touch;
    scrollbar-width: none;
    white-space: nowrap;
    margin-bottom: 16rpx;
  }
  &__filters-track { display: flex; align-items: center; gap: 14rpx; padding-right: 12rpx; }
  &__filter-chip {
    flex-shrink: 0; padding: 8rpx 22rpx; border-radius: var(--feige-radius-full);
    border: var(--feige-divider-width) solid var(--feige-divider-color);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
    background: var(--feige-surface);
  }
  &__filter-chip--active {
    color: var(--feige-primary); border-color: var(--feige-primary); font-weight: 700;
  }
  &__filter-price { flex-shrink: 0; display: flex; align-items: center; gap: 10rpx; }
  &__filter-error {
    display: block; margin-top: 10rpx;
    font-size: calc(22rpx * var(--feige-font-scale, 1)); line-height: 1.5;
    color: var(--feige-danger-text);
  }
  &__filter-input {
    width: 132rpx; height: 56rpx; padding: 0 14rpx; box-sizing: border-box;
    border: var(--feige-divider-width) solid var(--feige-divider-color); border-radius: var(--feige-radius-md);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    background: var(--feige-surface); color: var(--feige-text);
  }
  &__filter-dash { color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  /* 用户域结果项：与内容结果卡通栏同口径，只放昵称 + 右箭头（契约只给 handle） */
  &__user-card {
    display: flex;
    align-items: center;
    gap: 18rpx;
    padding: 26rpx 4rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__user-glyph { flex: none; width: 36rpx; height: 36rpx; opacity: 0.75; }
  &__user-handle { flex: 1; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__user-arrow { flex: none; width: 26rpx; height: 26rpx; opacity: 0.45; }
  /* 结果项容器形制（Threads 式通栏 + 发丝线分隔）、标题/正文高亮段、状态 pill、
     话题 chips 已归 pages/shared/FeigePostCard.vue；页面只保留 #head meta 行样式。
     __hit 仍归本页：闲置商品结果行（goods 卡）的标题高亮不走帖子卡组件。 */
  &__card-meta {
    display: flex;
    gap: 16rpx;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
  }
  &__board { color: var(--feige-primary); font-weight: 600; }
  &__author { color: var(--feige-text-secondary); }
  &__author--link { color: var(--feige-primary); font-weight: 600; }
  &__history { padding: 8rpx 28rpx 40rpx; display: flex; flex-direction: column; gap: 18rpx; }
  &__topics { padding: 8rpx 28rpx 8rpx; display: flex; flex-direction: column; gap: 14rpx; }
  &__topics-head { display: flex; align-items: center; }
  &__topics-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  /* 热门话题：列表形式带序号（Threads/热搜口径），发丝线分隔 */
  &__hot-list { display: flex; flex-direction: column; }
  &__hot-row {
    display: flex; align-items: center; gap: 20rpx;
    padding: 20rpx 4rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__hot-rank {
    width: 36rpx; flex-shrink: 0;
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
    color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums;
    text-align: center;
    &--top { color: var(--feige-primary); }
  }
  &__hot-name {
    flex: 1; min-width: 0;
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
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
.v2-search__restriction {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  padding: 0 24rpx;
  color: var(--feige-text-secondary);
  font-size: calc(26rpx * var(--feige-font-scale, 1));
}
.v2-search__restriction-link {
  display: inline-flex;
  align-items: center;
  min-height: 80rpx;
  padding: 0 12rpx;
  color: var(--feige-text-primary);
  text-decoration: underline;
}
</style>
