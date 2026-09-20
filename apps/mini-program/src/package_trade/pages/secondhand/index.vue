<template>
  <view class="secondhand-page">
    <CustomNavBar :title="t('二手交易')" show-back />
    <!-- 搜索栏 + 分类 chips + 筛选入口（UI专项 3.2：toolbar 压缩为两行） -->
    <view class="sh-toolbar">
      <view class="sh-search">
        <input v-model="keyword" class="sh-search__input" :placeholder="t('搜索商品')" confirm-type="search" @confirm="onSearch" />
        <text class="sh-search__btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="onSearch">{{ t('搜索') }}</text>
      </view>
      <view class="sh-filters">
        <scroll-view scroll-x class="sh-filters__scroll">
          <view class="sh-filters__chips">
            <text :class="['sh-chip', { 'sh-chip--active': !selectedCategory }]" class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="selectCategory('')">{{ t('全部') }}</text>
            <text v-for="cat in categories" :key="cat.name"
              :class="['sh-chip', { 'sh-chip--active': selectedCategory === cat.name }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="selectCategory(cat.name)">{{ cat.icon }} {{ cat.name }}</text>
          </view>
        </scroll-view>
        <view class="sh-filter-entry t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="openFilter">
          <text>{{ filterEntryText }}</text>
          <view class="sh-filter-entry__icon fi fi--md fi-gear" />
        </view>
      </view>
    </view>
    <!-- P2: 运营位/Banner -->
    <view v-if="banner" class="sh-banner t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="onBannerTap">
      <image v-if="banner.image" class="sh-banner__img" :src="ossImage(banner.image, 750)" mode="aspectFill" lazy-load />
      <view class="sh-banner__content">
        <text class="sh-banner__title">{{ banner.title }}</text>
        <text v-if="banner.subtitle" class="sh-banner__subtitle">{{ banner.subtitle }}</text>
      </view>
    </view>
    <!-- P3: 个性化推荐 -->
    <view v-if="recommendations.length > 0" class="sh-recommend">
      <text class="sh-recommend__title">{{ t('🔥 热门推荐') }}</text>
      <scroll-view scroll-x class="sh-recommend__scroll">
        <view class="sh-recommend__row">
          <view v-for="item in recommendations" :key="item.id" class="sh-recommend__card t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
            <image v-if="itemImg(item)" class="sh-recommend__img" :src="itemImg(item)" mode="aspectFill" lazy-load />
            <view v-else class="sh-recommend__img sh-recommend__img--placeholder"><view class="fi fi--md fi-box" /></view>
            <text class="sh-recommend__name">{{ item.orderTitle }}</text>
            <text class="sh-recommend__price">¥{{ formatPrice(item.orderCost) }}</text>
          </view>
        </view>
      </scroll-view>
    </view>
    <!-- 商品列表 — P1-16 真瀑布流（双列按累计高度分配 + 图片 widthFix 自然高） -->
    <scroll-view scroll-y class="sh-scroll" refresher-enabled
      :refresher-triggered="refreshing" @scrolltolower="loadMore" @refresherrefresh="onRefresh">
      <!-- 首屏骨架屏（对齐项目 Skeleton 组件 shimmer 风格，双列卡片占位） -->
      <view v-if="firstLoading" class="sh-grid">
        <view class="sh-col">
          <view v-for="i in 2" :key="`sl-${i}`" class="sh-skel-card">
            <view class="skeleton sh-skel-card__img" :style="{ height: i === 1 ? '280rpx' : '200rpx' }" />
            <view class="skeleton sh-skel-card__line" style="width: 90%" />
            <view class="skeleton sh-skel-card__line" style="width: 50%" />
          </view>
        </view>
        <view class="sh-col">
          <view v-for="i in 2" :key="`sr-${i}`" class="sh-skel-card">
            <view class="skeleton sh-skel-card__img" :style="{ height: i === 1 ? '200rpx' : '280rpx' }" />
            <view class="skeleton sh-skel-card__line" style="width: 90%" />
            <view class="skeleton sh-skel-card__line" style="width: 50%" />
          </view>
        </view>
      </view>
      <view v-else class="sh-grid">
        <view class="sh-col">
          <view v-for="item in leftCol" :key="item.id" class="sh-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
            <view class="sh-card__imgwrap">
              <image v-if="itemImg(item)" class="sh-card__img" :src="itemImg(item)" mode="widthFix" lazy-load @load="onImgLoad(item.id, $event)" />
              <view v-else class="sh-card__img sh-card__img--placeholder"><view class="fi fi--md fi-box" /></view>
              <!-- 收藏角标（favCount 后端就绪后展示） -->
              <view v-if="item.favCount" class="sh-card__fav">♡ {{ item.favCount }}</view>
              <view v-if="item.orderState !== 0" :class="['sh-card__state', { 'sh-card__state--sold': item.orderState === 2 }]">{{ stateText(item.orderState) }}</view>
            </view>
            <view class="sh-card__body">
              <text class="sh-card__title">{{ item.orderTitle }}</text>
              <view class="sh-card__price-row">
                <text class="sh-card__price">¥{{ formatPrice(item.orderCost) }}</text>
                <text v-if="item.originalPrice" class="sh-card__origin">¥{{ formatPrice(item.originalPrice) }}</text>
                <text v-if="item.negotiable === 1" class="sh-card__nego">{{ t('可小刀') }}</text>
              </view>
              <view class="sh-card__meta">
                <text v-if="item.conditionLevel != null" class="sh-card__condition">{{ conditionText(item.conditionLevel) }}</text>
                <text v-if="item.schoolAreaName" class="sh-card__area">{{ item.schoolAreaName }}</text>
                <text v-if="item.wantCount" class="sh-card__want-num">{{ t('想要') }} {{ item.wantCount }}</text>
                <text v-else-if="item.readNum" class="sh-card__views">👁 {{ item.readNum }}</text>
              </view>
              <view class="sh-card__footer">
                <text v-if="relativeTime(item)" class="sh-card__time">{{ relativeTime(item) }}</text>
                <text v-else class="sh-card__time"></text>
                <view class="sh-card__want t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleWant(item)">{{ t('我想要') }}</view>
              </view>
            </view>
          </view>
        </view>
        <view class="sh-col">
          <view v-for="item in rightCol" :key="item.id" class="sh-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
            <view class="sh-card__imgwrap">
              <image v-if="itemImg(item)" class="sh-card__img" :src="itemImg(item)" mode="widthFix" lazy-load @load="onImgLoad(item.id, $event)" />
              <view v-else class="sh-card__img sh-card__img--placeholder"><view class="fi fi--md fi-box" /></view>
              <view v-if="item.favCount" class="sh-card__fav">♡ {{ item.favCount }}</view>
              <view v-if="item.orderState !== 0" :class="['sh-card__state', { 'sh-card__state--sold': item.orderState === 2 }]">{{ stateText(item.orderState) }}</view>
            </view>
            <view class="sh-card__body">
              <text class="sh-card__title">{{ item.orderTitle }}</text>
              <view class="sh-card__price-row">
                <text class="sh-card__price">¥{{ formatPrice(item.orderCost) }}</text>
                <text v-if="item.originalPrice" class="sh-card__origin">¥{{ formatPrice(item.originalPrice) }}</text>
                <text v-if="item.negotiable === 1" class="sh-card__nego">{{ t('可小刀') }}</text>
              </view>
              <view class="sh-card__meta">
                <text v-if="item.conditionLevel != null" class="sh-card__condition">{{ conditionText(item.conditionLevel) }}</text>
                <text v-if="item.schoolAreaName" class="sh-card__area">{{ item.schoolAreaName }}</text>
                <text v-if="item.wantCount" class="sh-card__want-num">{{ t('想要') }} {{ item.wantCount }}</text>
                <text v-else-if="item.readNum" class="sh-card__views">👁 {{ item.readNum }}</text>
              </view>
              <view class="sh-card__footer">
                <text v-if="relativeTime(item)" class="sh-card__time">{{ relativeTime(item) }}</text>
                <text v-else class="sh-card__time"></text>
                <view class="sh-card__want t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleWant(item)">{{ t('我想要') }}</view>
              </view>
            </view>
          </view>
        </view>
      </view>
      <EmptyState v-if="!firstLoading && list.length === 0 && !loading" type="search" :text="t('暂无商品')" :hint="t('换个筛选条件试试，或发布你的闲置')" :action-text="t('去发布')" @action="goPublish" />
      <view v-if="loading && !firstLoading" class="sh-loading"><text>{{ t('加载中...') }}</text></view>
      <view v-if="!hasMore && list.length > 0" class="sh-no-more"><text>{{ t('没有更多了') }}</text></view>
    </scroll-view>
    <!-- P1-3: 筛选面板（排序/成色/价格区间，半屏弹层） -->
    <view v-if="filterVisible" class="sh-mask t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="closeFilter">
      <view class="sh-panel t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="sh-panel__block">
          <text class="sh-panel__label">{{ t('排序') }}</text>
          <view class="sh-panel__chips">
            <text v-for="opt in sortOptions" :key="opt.value"
              :class="['sh-chip', { 'sh-chip--active': draftSort === opt.value }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="draftSort = opt.value">{{ opt.label }}</text>
          </view>
        </view>
        <view class="sh-panel__block">
          <text class="sh-panel__label">{{ t('成色') }}</text>
          <view class="sh-panel__chips">
            <text :class="['sh-chip', { 'sh-chip--active': draftCondition === null }]" class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="draftCondition = null">{{ t('全部') }}</text>
            <text v-for="(label, level) in conditionMap" :key="level"
              :class="['sh-chip', { 'sh-chip--active': draftCondition === Number(level) }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="draftCondition = Number(level)">{{ t(label) }}</text>
          </view>
        </view>
        <view class="sh-panel__block">
          <text class="sh-panel__label">{{ t('价格区间') }}</text>
          <view class="sh-panel__price">
            <input v-model="draftMin" class="sh-panel__price-input" type="digit" :placeholder="t('最低价')" />
            <text class="sh-panel__price-dash">—</text>
            <input v-model="draftMax" class="sh-panel__price-input" type="digit" :placeholder="t('最高价')" />
          </view>
        </view>
        <view class="sh-panel__actions">
          <button class="sh-panel__btn sh-panel__btn--ghost" @tap="resetFilter">{{ t('重置') }}</button>
          <button class="sh-panel__btn sh-panel__btn--primary" @tap="applyFilter">{{ t('确定') }}</button>
        </view>
      </view>
    </view>
    <!-- FAB：闲鱼式"＋ 卖闲置"胶囊（UI专项 3.2） -->
    <view class="sh-fab t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goPublish">
      <text class="sh-fab__icon">＋</text>
      <text class="sh-fab__text">{{ t('卖闲置') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * P0 升级（对标闲鱼列表页）:
 * - P0-1: orderImg 经 parseOrderImgs 解析，取首图渲染（多图商品不再裂图）
 * - P1-16: 真瀑布流 — 图片 widthFix 自然高 + onLoad 记录宽高比，双列按累计高度分配
 * - P1-3: 排序/成色/价格区间合并为筛选面板（sort=hot 后端就绪前自动退化为默认排序）
 * - P0-3: 卡片"我想要"快捷入口 — 发送商品卡片 → 跳转二手聊天
 * - 收藏角标/想要数 + 骨架屏 + EmptyState
 * - UI: 硬编码颜色替换为 app.scss 设计 token
 */
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import EmptyState from '@/components/EmptyState.vue'
import { ossImage } from '@/utils/ossImage'
import { secondhandApi, secondhandChatApi, request } from '@/services/api'
import { useAnalytics } from '@/composables/useAnalytics'
import type { SecondhandOrderResult } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { firstOrderImg, formatPrice, formatRelativeTime, conditionLabel } from './shared'

const { t } = useI18n()
const auth = useAuthStore()

type SecondhandItem = SecondhandOrderResult

const list = ref<SecondhandItem[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const refreshing = ref(false)
const keyword = ref('')
const selectedCategory = ref('')
const minPrice = ref('')
const maxPrice = ref('')

// P1-3: 筛选状态（sortValue 为生效值，draft 为面板编辑值）
type SortValue = 'latest' | 'hot' | 'price_asc' | 'price_desc'
const sortValue = ref<SortValue>('latest')
const conditionLevel = ref<number | null>(null)
const filterVisible = ref(false)
const draftSort = ref<SortValue>('latest')
const draftCondition = ref<number | null>(null)
const draftMin = ref('')
const draftMax = ref('')

const sortOptions: Array<{ value: SortValue; label: string }> = [
  { value: 'latest', label: t('最新') },
  { value: 'hot', label: t('最热') },
  { value: 'price_asc', label: t('价格↑') },
  { value: 'price_desc', label: t('价格↓') },
]
const sortLabel = computed(() => sortOptions.find(o => o.value === sortValue.value)?.label || t('最新'))
const filterEntryText = computed(() => {
  if (sortValue.value !== 'latest') return sortLabel.value
  if (conditionLevel.value !== null) return conditionLabel(conditionLevel.value)
  if (minPrice.value || maxPrice.value) return t('价格区间')
  return t('筛选')
})

const conditionMap: Record<number, string> = { 0: '全新', 1: '几乎全新', 2: '轻微使用', 3: '明显使用' }

// P2: 运营位/Banner
const banner = ref<{ title: string; subtitle?: string; image?: string; link?: string } | null>(null)

// P3: 个性化推荐
const recommendations = ref<SecondhandItem[]>([])

const categories = ref<{ name: string; icon: string }[]>([])

// ---- P1-16: 真瀑布流（图片宽高比测量 + 贪心按累计高度分配左右列） ----
const CARD_WIDTH_RPX = 343 // (750 - 2*12 - 12) / 2
const imgRatios = ref<Record<string, number>>({})
/** Taro image onLoad（$event 为泛型 Event，内部安全取 detail.width/height） */
const onImgLoad = (id: string, e: unknown) => {
  const detail = (e as { detail?: { width?: number; height?: number } } | null)?.detail
  if (!detail?.width || !detail?.height) return
  const ratio = detail.height / detail.width
  if (Math.abs((imgRatios.value[id] ?? -1) - ratio) > 0.01) {
    imgRatios.value = { ...imgRatios.value, [id]: ratio }
  }
}
const estimateHeight = (item: SecondhandItem): number => {
  const ratio = imgRatios.value[item.id] ?? 1
  const clamped = Math.min(Math.max(ratio, 0.7), 1.4)
  const imgH = CARD_WIDTH_RPX * clamped
  const titleLines = Math.min(Math.ceil((item.orderTitle?.length || 0) / 13), 2)
  const bodyH = 16 + titleLines * 36 + 48 + 36 + 40
  return imgH + bodyH
}
const colAssignment = computed(() => {
  const heights = [0, 0]
  const left: SecondhandItem[] = []
  const right: SecondhandItem[] = []
  for (const item of list.value) {
    const target = heights[0] <= heights[1] ? 0 : 1
    ;(target === 0 ? left : right).push(item)
    heights[target] += estimateHeight(item)
  }
  return { left, right }
})
const leftCol = computed(() => colAssignment.value.left)
const rightCol = computed(() => colAssignment.value.right)

useLoad(() => {
  loadCategories()
  loadData(1)
  loadBanner()
  loadRecommendations()
  // P2-9.8: 二手漏斗埋点 —— 曝光节点
  const { trackPageView } = useAnalytics()
  trackPageView('secondhand_index')
})

/** P2: 加载运营位Banner —— 已接口化：运营后台广告位 showPosition=secondhand_banner 投放；无广告回退静态文案 */
const loadBanner = async () => {
  try {
    const res = await request<unknown[]>({ url: '/v1/operation/adv/list', params: { showPosition: 'secondhand_banner' } })
    const first = Array.isArray(res) && res.length > 0 ? (res[0] as Record<string, unknown>) : null
    if (first) {
      let image = String(first.imageUrl ?? '')
      if (!image) {
        try {
          const imgs = JSON.parse(String(first.imageUrls ?? '[]')) as string[]
          image = Array.isArray(imgs) && imgs.length > 0 ? imgs[0] : ''
        } catch { /* ignore */ }
      }
      banner.value = {
        title: String(first.title ?? t('平台担保交易，安心买卖')),
        subtitle: first.content ? String(first.content) : undefined,
        image: image || undefined,
        link: first.linkUrl ? String(first.linkUrl) : undefined,
      }
      return
    }
    banner.value = {
      title: t('🔒 平台担保交易，安心买卖'),
      subtitle: t('立即发布你的闲置物品'),
      image: '',
      link: '',
    }
  } catch { /* ignore */ }
}

/** P2: 点击Banner */
const onBannerTap = () => {
  if (banner.value?.link) {
    Taro.navigateTo({ url: banner.value.link })
  } else {
    goPublish()
  }
}

/** P3: 加载个性化推荐 */
const loadRecommendations = async () => {
  try {
    const data = await secondhandApi.recommend(undefined, 10)
    recommendations.value = (data || []) as SecondhandItem[]
  } catch { /* ignore */ }
}

const loadCategories = async () => {
  try {
    categories.value = await secondhandApi.categories() || []
  } catch { /* ignore */ }
}

const firstLoading = computed(() => loading.value && list.value.length === 0)

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  try {
    const res = await secondhandApi.list({
      page: p,
      size: 10,
      schoolId: auth.schoolId,
      keyword: keyword.value || undefined,
      orderKind: selectedCategory.value || undefined,
      sort: sortValue.value,
      minPrice: minPrice.value ? parseFloat(minPrice.value) : undefined,
      maxPrice: maxPrice.value ? parseFloat(maxPrice.value) : undefined,
      conditionLevel: conditionLevel.value ?? undefined,
    }) as { list: SecondhandItem[]; hasMore: boolean }
    list.value = p === 1 ? res.list : [...list.value, ...res.list]
    hasMore.value = res.hasMore
    page.value = p
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false }
}

const onRefresh = async () => {
  refreshing.value = true
  await loadData(1)
  refreshing.value = false
}

const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }

const onSearch = () => { loadData(1) }
const selectCategory = (cat: string) => { selectedCategory.value = cat; loadData(1) }

// ---- P1-3: 筛选面板 ----
const openFilter = () => {
  draftSort.value = sortValue.value
  draftCondition.value = conditionLevel.value
  draftMin.value = minPrice.value
  draftMax.value = maxPrice.value
  filterVisible.value = true
}
const closeFilter = () => { filterVisible.value = false }
const applyFilter = () => {
  sortValue.value = draftSort.value
  conditionLevel.value = draftCondition.value
  minPrice.value = draftMin.value
  maxPrice.value = draftMax.value
  filterVisible.value = false
  loadData(1)
}
const resetFilter = () => {
  draftSort.value = 'latest'
  draftCondition.value = null
  draftMin.value = ''
  draftMax.value = ''
}

// ---- 渲染工具 ----
const itemImg = (item: SecondhandItem) => firstOrderImg(item.orderImg)
const relativeTime = (item: SecondhandItem) => formatRelativeTime(item.createTime || item.updateTime, t)
const conditionText = (level: number): string => conditionLabel(level)
const stateText = (state: number): string => {
  if (state === 1) return t('已预订')
  if (state === 2) return t('已售出')
  if (state === 3) return t('已下架')
  return t('不可购买')
}

/** P0-3: 卡片"我想要"快捷入口 — 发送商品卡片 → 跳转二手聊天 */
const wantingId = ref('')
const handleWant = async (item: SecondhandItem) => {
  if (wantingId.value) return
  if (!item.publisherId) {
    Taro.showToast({ title: t('暂时联系不上卖家'), icon: 'none' })
    return
  }
  if (item.publisherId === auth.user?.id) {
    Taro.showToast({ title: t('这是你自己的商品'), icon: 'none' })
    return
  }
  wantingId.value = item.id
  try {
    try {
      await secondhandChatApi.sendItemCard(item.publisherId, item.id)
    } catch { /* 商品卡片失败不阻断进入聊天 */ }
    try {
      const res = await secondhandApi.want(item.id)
      item.wantCount = typeof res?.wantCount === 'number' ? res.wantCount : (item.wantCount ?? 0) + 1
    } catch { Taro.showToast({ title: t('想要人数暂未更新'), icon: 'none' }) }
    Taro.navigateTo({ url: `/pages/chat/index?userId=${item.publisherId}&source=secondhand&itemId=${item.id}` })
  } finally {
    wantingId.value = ''
  }
}

const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })
const goPublish = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/publish' })
</script>

<style lang="scss">
.secondhand-page { min-height: 100vh; background: var(--bg-primary); }
.sh-banner { margin: var(--space-sm) var(--space-md); border-radius: var(--radius-md); overflow: hidden; background: linear-gradient(135deg, var(--accent), var(--secondary)); display: flex; align-items: center; }
.sh-recommend { margin: var(--space-sm) 0; background: var(--bg-card); padding: var(--space-sm) 0; }
.sh-recommend__title { font-size: var(--font-md); font-weight: 700; color: var(--text-primary); padding: 0 var(--space-md) var(--space-sm); display: block; }
.sh-recommend__scroll { white-space: nowrap; }
.sh-recommend__row { display: inline-flex; gap: var(--space-sm); padding: 0 var(--space-md); }
.sh-recommend__card { display: inline-flex; flex-direction: column; width: 200rpx; }
.sh-recommend__img { width: 200rpx; height: 200rpx; border-radius: var(--radius-md); background: var(--bg-hover); }
.sh-recommend__img--placeholder { display: flex; align-items: center; justify-content: center; font-size: var(--fs-60); }
.sh-recommend__name { font-size: var(--font-xs); color: var(--text-primary); margin-top: var(--space-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 200rpx; }
.sh-recommend__price { font-size: var(--font-sm); color: var(--price, var(--price)); font-weight: 700; }
.sh-banner__img { width: 200rpx; height: 120rpx; flex-shrink: 0; }
.sh-banner__content { padding: var(--space-md); flex: 1; }
.sh-banner__title { font-size: var(--font-sm); color: var(--text-inverse); font-weight: 600; display: block; }
.sh-banner__subtitle { font-size: var(--font-xs); color: rgba(255,255,255,0.8); margin-top: 4rpx; display: block; }
.sh-toolbar { background: var(--bg-card); padding: var(--space-sm); position: sticky; top: 0; z-index: 10; }
.sh-search { display: flex; gap: var(--space-sm); margin-bottom: var(--space-sm); }
.sh-search__input { flex: 1; height: 64rpx; background: var(--bg-primary); border-radius: var(--radius-full); padding: 0 var(--space-md); font-size: var(--font-sm); color: var(--text-primary); }
.sh-search__btn { width: 80rpx; height: 64rpx; line-height: 64rpx; text-align: center; font-size: var(--font-sm); color: var(--accent); }
.sh-filters { display: flex; align-items: center; gap: var(--space-sm); }
.sh-filters__scroll { flex: 1; white-space: nowrap; }
.sh-filters__chips { display: inline-flex; gap: var(--space-sm); }
.sh-chip { display: inline-block; padding: 8rpx 20rpx; border-radius: var(--radius-full); font-size: var(--font-xs); background: var(--bg-primary); color: var(--text-secondary); }
.sh-chip--active { background: var(--accent); color: var(--accent-contrast); }
.sh-filter-entry {
  display: flex; align-items: center; gap: 4rpx; font-size: var(--font-xs); color: var(--text-secondary);
  padding: 8rpx 16rpx; background: var(--bg-primary); border-radius: var(--radius-full); flex-shrink: 0;
}
.sh-filter-entry__icon { font-size: var(--font-xs); }
.sh-scroll { height: calc(100vh - 260rpx); }
.sh-grid { display: flex; gap: var(--space-sm); padding: var(--space-sm); }
.sh-col { flex: 1; display: flex; flex-direction: column; gap: var(--space-sm); min-width: 0; }

/* 骨架屏卡片（复用全局 .skeleton shimmer） */
.sh-skel-card { background: var(--bg-card); border-radius: var(--radius-lg); overflow: hidden; padding-bottom: var(--space-sm); }
.sh-skel-card__img { width: 100%; border-radius: 0; }
.sh-skel-card__line { height: 24rpx; margin: var(--space-xs) var(--space-sm) 0; }

/* 商品卡（闲鱼式五层结构） */
.sh-card { background: var(--bg-card); border-radius: var(--radius-lg); overflow: hidden; box-shadow: var(--shadow-sm); }
.sh-card__imgwrap { position: relative; width: 100%; }
.sh-card__img { width: 100%; display: block; min-height: 120rpx; }
.sh-card__img--placeholder { display: flex; align-items: center; justify-content: center; background: var(--bg-hover); font-size: var(--fs-60); height: 280rpx; }
.sh-card__fav {
  position: absolute; top: var(--space-xs); left: var(--space-xs);
  padding: 2rpx 12rpx; border-radius: var(--radius-full);
  background: var(--bg-overlay); color: var(--text-inverse); font-size: var(--fs-20);
}
.sh-card__state {
  position: absolute; top: var(--space-xs); right: var(--space-xs);
  padding: 2rpx 12rpx; border-radius: var(--radius-full);
  background: var(--warning); color: var(--text-inverse); font-size: var(--fs-20);
}
.sh-card__state--sold { background: var(--text-tertiary); }
.sh-card__body { padding: var(--space-sm); }
.sh-card__title { font-size: var(--fs-26); font-weight: 600; color: var(--text-primary); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; line-height: 1.4; }
.sh-card__price-row { display: flex; align-items: baseline; gap: var(--space-xs); margin: var(--space-xs) 0; flex-wrap: wrap; }
.sh-card__price { font-size: var(--fs-32); color: var(--price, var(--price)); font-weight: 700; }
.sh-card__origin { font-size: var(--fs-22); color: var(--price-stroke, var(--price-stroke)); text-decoration: line-through; }
.sh-card__nego { font-size: var(--fs-20); padding: 0 8rpx; border-radius: var(--radius-xs); background: rgba(255, 214, 2, 0.25); color: #b8860b; }
.sh-card__meta { display: flex; align-items: center; gap: var(--space-xs); flex-wrap: wrap; }
.sh-card__condition { font-size: var(--fs-20); color: var(--info); background: var(--info-bg); padding: 2rpx 8rpx; border-radius: var(--radius-xs); }
.sh-card__area { font-size: var(--fs-20); color: var(--text-tertiary); }
.sh-card__want-num { font-size: var(--fs-20); color: var(--text-tertiary); }
.sh-card__views { font-size: var(--fs-20); color: var(--text-disabled); }
.sh-card__footer { display: flex; justify-content: space-between; align-items: center; margin-top: var(--space-xs); }
.sh-card__time { font-size: var(--fs-20); color: var(--text-disabled); }
.sh-card__want {
  padding: 6rpx 20rpx; border-radius: var(--radius-full);
  border: 1rpx solid var(--accent); color: var(--accent); font-size: var(--fs-22);
  background: var(--accent-bg);
}
.sh-empty { display: flex; flex-direction: column; align-items: center; padding: 80rpx 0; }
.sh-empty__text { font-size: var(--font-md); color: var(--text-tertiary); margin: var(--space-sm) 0; }
.sh-empty__btn { width: 200rpx; height: 64rpx; line-height: 64rpx; background: var(--accent); color: var(--accent-contrast); border-radius: var(--radius-full); font-size: var(--font-sm); border: none; }
.sh-loading { text-align: center; padding: var(--space-md); font-size: var(--font-xs); color: var(--text-tertiary); }
.sh-no-more { text-align: center; padding: var(--space-md); font-size: var(--font-xs); color: var(--text-disabled); }

/* P1-3: 筛选面板（半屏弹层） */
.sh-mask {
  position: fixed; inset: 0; background: var(--bg-overlay); z-index: 100;
  display: flex; align-items: flex-end;
}
.sh-panel {
  width: 100%; background: var(--bg-card);
  border-radius: var(--radius-xl) var(--radius-xl) 0 0;
  padding: var(--space-lg) var(--space-lg) calc(var(--space-lg) + var(--safe-bottom));
  animation: fadeInUp 200ms ease both;
}
.sh-panel__block { margin-bottom: var(--space-lg); }
.sh-panel__label { font-size: var(--font-sm); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: var(--space-sm); }
.sh-panel__chips { display: flex; flex-wrap: wrap; gap: var(--space-sm); }
.sh-panel__price { display: flex; align-items: center; gap: var(--space-sm); }
.sh-panel__price-input { flex: 1; height: 64rpx; background: var(--bg-primary); border-radius: var(--radius-full); padding: 0 var(--space-md); font-size: var(--font-sm); text-align: center; color: var(--text-primary); }
.sh-panel__price-dash { font-size: var(--font-sm); color: var(--text-disabled); }
.sh-panel__actions { display: flex; gap: var(--space-sm); }
.sh-panel__btn { flex: 1; height: 80rpx; border-radius: var(--radius-full); font-size: var(--font-md); border: none; display: flex; align-items: center; justify-content: center; }
.sh-panel__btn--ghost { background: var(--bg-card); color: var(--text-secondary); border: 1rpx solid var(--border-color); }
.sh-panel__btn--primary { background: var(--accent); color: var(--accent-contrast); font-weight: 600; }

/* FAB：闲鱼式胶囊按钮 */
.sh-fab {
  position: fixed; right: var(--space-lg); bottom: calc(64rpx + var(--safe-bottom));
  height: 80rpx; padding: 0 32rpx;
  background: var(--accent); border-radius: var(--radius-full);
  display: flex; align-items: center; gap: 4rpx;
  box-shadow: var(--shadow-fab);
  z-index: 90;
}
.sh-fab__icon { font-size: var(--fs-36); color: var(--accent-contrast); line-height: 1; }
.sh-fab__text { font-size: var(--font-md); color: var(--accent-contrast); font-weight: 600; }
</style>
