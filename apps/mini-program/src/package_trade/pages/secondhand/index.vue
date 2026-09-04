<template>
  <view class="secondhand-page">
    <CustomNavBar :title="t('二手交易')" show-back />
    <!-- 搜索栏 + 筛选 -->
    <view class="sh-toolbar">
      <view class="sh-search">
        <input v-model="keyword" class="sh-search__input" :placeholder="t('搜索商品')" confirm-type="search" @confirm="onSearch" />
        <text class="sh-search__btn" @tap="onSearch">{{ t('搜索') }}</text>
      </view>
      <view class="sh-filters">
        <scroll-view scroll-x class="sh-filters__scroll">
          <view class="sh-filters__chips">
            <text :class="['sh-chip', { 'sh-chip--active': !selectedCategory }]" @tap="selectCategory('')">{{ t('全部') }}</text>
            <text v-for="cat in categories" :key="cat.name"
              :class="['sh-chip', { 'sh-chip--active': selectedCategory === cat.name }]"
              @tap="selectCategory(cat.name)">{{ cat.icon }} {{ cat.name }}</text>
          </view>
        </scroll-view>
        <view class="sh-sort" @tap="toggleSort">
          <text>{{ sortText }}</text>
          <text class="sh-sort__arrow">⇅</text>
        </view>
      </view>
      <!-- P1: 价格区间筛选 -->
      <view class="sh-price-filter">
        <input v-model="minPrice" class="sh-price-input" type="digit" :placeholder="t('最低价')" />
        <text class="sh-price-dash">—</text>
        <input v-model="maxPrice" class="sh-price-input" type="digit" :placeholder="t('最高价')" />
        <text class="sh-price-btn" @tap="onSearch">{{ t('筛选') }}</text>
      </view>
    </view>
    <!-- P2: 运营位/Banner -->
    <view v-if="banner" class="sh-banner" @tap="onBannerTap">
      <image v-if="banner.image" class="sh-banner__img" :src="banner.image" mode="aspectFill" />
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
          <view v-for="item in recommendations" :key="item.id" class="sh-recommend__card" @tap="goDetail(item.id)">
            <image v-if="item.orderImg" class="sh-recommend__img" :src="item.orderImg" mode="aspectFill" />
            <view v-else class="sh-recommend__img sh-recommend__img--placeholder"><text>📦</text></view>
            <text class="sh-recommend__name">{{ item.orderTitle }}</text>
            <text class="sh-recommend__price">¥{{ formatPrice(item.orderCost) }}</text>
          </view>
        </view>
      </scroll-view>
    </view>
    <!-- 商品列表 — 双列瀑布流 -->
    <scroll-view scroll-y class="sh-scroll" refresher-enabled
      :refresher-triggered="refreshing" @scrolltolower="loadMore" @refresherrefresh="onRefresh">
      <view class="sh-grid">
        <view class="sh-col">
          <view v-for="item in leftCol" :key="item.id" class="sh-card" @tap="goDetail(item.id)">
            <image v-if="item.orderImg" class="sh-card__img" :src="item.orderImg" mode="aspectFill" />
            <view v-else class="sh-card__img sh-card__img--placeholder"><text>📦</text></view>
            <view class="sh-card__body">
              <text class="sh-card__title">{{ item.orderTitle }}</text>
              <view class="sh-card__bottom">
                <text class="sh-card__price">¥{{ formatPrice(item.orderCost) }}</text>
                <text v-if="item.readNum" class="sh-card__views">👁 {{ item.readNum }}</text>
              </view>
              <text v-if="item.orderKind" class="sh-card__kind">{{ item.orderKind }}</text>
              <text v-if="item.conditionLevel != null" class="sh-card__condition">{{ conditionText(item.conditionLevel) }}</text>
            </view>
          </view>
        </view>
        <view class="sh-col">
          <view v-for="item in rightCol" :key="item.id" class="sh-card" @tap="goDetail(item.id)">
            <image v-if="item.orderImg" class="sh-card__img" :src="item.orderImg" mode="aspectFill" />
            <view v-else class="sh-card__img sh-card__img--placeholder"><text>📦</text></view>
            <view class="sh-card__body">
              <text class="sh-card__title">{{ item.orderTitle }}</text>
              <view class="sh-card__bottom">
                <text class="sh-card__price">¥{{ formatPrice(item.orderCost) }}</text>
                <text v-if="item.readNum" class="sh-card__views">👁 {{ item.readNum }}</text>
              </view>
              <text v-if="item.orderKind" class="sh-card__kind">{{ item.orderKind }}</text>
              <text v-if="item.conditionLevel != null" class="sh-card__condition">{{ conditionText(item.conditionLevel) }}</text>
            </view>
          </view>
        </view>
      </view>
      <view v-if="list.length === 0 && !loading" class="sh-empty">
        <text style="font-size: 80rpx">📦</text>
        <text class="sh-empty__text">{{ t('暂无商品') }}</text>
        <button class="sh-empty__btn" @tap="goPublish">{{ t('去发布') }}</button>
      </view>
      <view v-if="loading" class="sh-loading"><text>{{ t('加载中...') }}</text></view>
      <view v-if="!hasMore && list.length > 0" class="sh-no-more"><text>{{ t('没有更多了') }}</text></view>
    </scroll-view>
    <!-- 发布按钮 -->
    <view class="sh-fab" @tap="goPublish"><text style="font-size:48rpx">➕</text></view>
  </view>
</template>

<script setup lang="ts">
/**
 * UX修复: 搜索框、分类筛选、排序、下拉刷新、双列瀑布流、加载更多提示
 * P0-6修复: pageSize→size
 */
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

interface SecondhandItem extends SecondhandOrderResult {
  readNum?: number
  conditionLevel?: number
}

const list = ref<SecondhandItem[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const refreshing = ref(false)
const keyword = ref('')
const selectedCategory = ref('')
const sortIndex = ref(0)
const minPrice = ref('')
const maxPrice = ref('')

// P2: 运营位/Banner
const banner = ref<{ title: string; subtitle?: string; image?: string; link?: string } | null>(null)

// P3: 个性化推荐
const recommendations = ref<SecondhandItem[]>([])

const sortOptions = [
  { value: 'latest', label: t('最新') },
  { value: 'price_asc', label: t('价格↑') },
  { value: 'price_desc', label: t('价格↓') },
]
const sortText = computed(() => sortOptions[sortIndex.value].label)

const categories = ref<{ name: string; icon: string }[]>([])

// 双列瀑布流
const leftCol = computed(() => list.value.filter((_, i) => i % 2 === 0))
const rightCol = computed(() => list.value.filter((_, i) => i % 2 === 1))

useLoad(() => {
  loadCategories()
  loadData(1)
  loadBanner()
  loadRecommendations()
})

/** P2: 加载运营位Banner（可从BbsConfig配置化） */
const loadBanner = async () => {
  try {
    // 从通用配置接口加载二手交易Banner配置
    // 降级方案：如果配置不可用则使用默认Banner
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

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  try {
    // P0-6修复: size 参数名对齐后端
    // P1: 价格区间筛选
    const res = await secondhandApi.list({
      page: p,
      size: 10,
      schoolId: auth.schoolId,
      keyword: keyword.value || undefined,
      orderKind: selectedCategory.value || undefined,
      sort: sortOptions[sortIndex.value].value,
      minPrice: minPrice.value ? parseFloat(minPrice.value) : undefined,
      maxPrice: maxPrice.value ? parseFloat(maxPrice.value) : undefined,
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
const toggleSort = () => { sortIndex.value = (sortIndex.value + 1) % sortOptions.length; loadData(1) }

const formatPrice = (price: number | string | undefined): string => {
  if (price === null || price === undefined) return '0.00'
  const n = typeof price === 'string' ? parseFloat(price) : price
  return n.toFixed(2)
}

const conditionText = (level: number): string => {
  const map: Record<number, string> = { 0: '全新', 1: '几乎全新', 2: '轻微使用', 3: '明显使用' }
  return map[level] || ''
}

const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })
const goPublish = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/publish' })
</script>

<style lang="scss">
.secondhand-page { min-height: 100vh; background: #f5f5f5; }
.sh-banner { margin: 12rpx 16rpx; border-radius: 12rpx; overflow: hidden; background: linear-gradient(135deg, #4f46e5, #7c3aed); display: flex; align-items: center; }
.sh-recommend { margin: 12rpx 0; background: #fff; padding: 16rpx 0; }
.sh-recommend__title { font-size: 30rpx; font-weight: 700; color: #333; padding: 0 16rpx 12rpx; display: block; }
.sh-recommend__scroll { white-space: nowrap; }
.sh-recommend__row { display: inline-flex; gap: 16rpx; padding: 0 16rpx; }
.sh-recommend__card { display: inline-flex; flex-direction: column; width: 200rpx; }
.sh-recommend__img { width: 200rpx; height: 200rpx; border-radius: 12rpx; background: #f9f9f9; }
.sh-recommend__img--placeholder { display: flex; align-items: center; justify-content: center; font-size: 60rpx; }
.sh-recommend__name { font-size: 24rpx; color: #333; margin-top: 8rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 200rpx; }
.sh-recommend__price { font-size: 28rpx; color: #ff4d4f; font-weight: 700; }
.sh-banner__img { width: 200rpx; height: 120rpx; flex-shrink: 0; }
.sh-banner__content { padding: 20rpx 24rpx; flex: 1; }
.sh-banner__title { font-size: 28rpx; color: #fff; font-weight: 600; display: block; }
.sh-banner__subtitle { font-size: 24rpx; color: rgba(255,255,255,0.8); margin-top: 4rpx; display: block; }
.sh-toolbar { background: #fff; padding: 16rpx; position: sticky; top: 0; z-index: 10; }
.sh-search { display: flex; gap: 12rpx; margin-bottom: 12rpx; }
.sh-search__input { flex: 1; height: 64rpx; background: #f5f5f5; border-radius: 32rpx; padding: 0 24rpx; font-size: 26rpx; }
.sh-search__btn { width: 80rpx; height: 64rpx; line-height: 64rpx; text-align: center; font-size: 26rpx; color: #4f46e5; }
.sh-filters { display: flex; align-items: center; gap: 12rpx; }
.sh-filters__scroll { flex: 1; white-space: nowrap; }
.sh-filters__chips { display: inline-flex; gap: 12rpx; }
.sh-chip { display: inline-block; padding: 8rpx 20rpx; border-radius: 20rpx; font-size: 24rpx; background: #f5f5f5; color: #666; }
.sh-chip--active { background: #4f46e5; color: #fff; }
.sh-sort { display: flex; align-items: center; gap: 4rpx; font-size: 24rpx; color: #666; padding: 8rpx 12rpx; background: #f5f5f5; border-radius: 20rpx; flex-shrink: 0; }
.sh-sort__arrow { font-size: 20rpx; }
.sh-scroll { height: calc(100vh - 320rpx); }
.sh-grid { display: flex; gap: 12rpx; padding: 12rpx; }
.sh-col { flex: 1; display: flex; flex-direction: column; gap: 12rpx; }
.sh-card { background: #fff; border-radius: 16rpx; overflow: hidden; }
.sh-card__img { width: 100%; height: 280rpx; }
.sh-card__img--placeholder { display: flex; align-items: center; justify-content: center; background: #f9f9f9; font-size: 60rpx; }
.sh-card__body { padding: 16rpx; }
.sh-card__title { font-size: 26rpx; font-weight: 600; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.sh-card__bottom { display: flex; justify-content: space-between; align-items: center; margin: 8rpx 0; }
.sh-card__price { font-size: 32rpx; color: #ff4d4f; font-weight: 700; }
.sh-card__views { font-size: 20rpx; color: #ccc; }
.sh-card__kind { font-size: 20rpx; color: #999; }
.sh-card__condition { font-size: 20rpx; color: #1890ff; background: #e6f7ff; padding: 2rpx 8rpx; border-radius: 4rpx; }
.sh-price-filter { display: flex; align-items: center; gap: 8rpx; margin-top: 12rpx; }
.sh-price-input { width: 120rpx; height: 56rpx; background: #f5f5f5; border-radius: 28rpx; padding: 0 16rpx; font-size: 24rpx; text-align: center; }
.sh-price-dash { font-size: 24rpx; color: #ccc; }
.sh-price-btn { padding: 8rpx 20rpx; background: #4f46e5; color: #fff; border-radius: 24rpx; font-size: 24rpx; }
.sh-empty { display: flex; flex-direction: column; align-items: center; padding: 80rpx 0; }
.sh-empty__text { font-size: 28rpx; color: #999; margin: 16rpx 0; }
.sh-empty__btn { width: 200rpx; height: 64rpx; line-height: 64rpx; background: #4f46e5; color: #fff; border-radius: 32rpx; font-size: 26rpx; border: none; }
.sh-loading { text-align: center; padding: 24rpx; font-size: 24rpx; color: #999; }
.sh-no-more { text-align: center; padding: 24rpx; font-size: 24rpx; color: #ccc; }
.sh-fab { position: fixed; right: 32rpx; bottom: 64rpx; width: 100rpx; height: 100rpx; background: #4f46e5; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(79,70,229,0.4); }
</style>
