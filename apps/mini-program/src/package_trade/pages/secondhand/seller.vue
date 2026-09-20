<template>
  <view class="seller-page">
    <CustomNavBar :title="headName ? headName : t('卖家在售')" show-back />
    <!-- 卖家名片头（契约 §四.1 sellerProfile；未就绪时回退用户资料接口，仅头像/昵称） -->
    <view v-if="seller" class="seller-head">
      <image v-if="seller.avatar" class="seller-head__avatar" :src="seller.avatar" mode="aspectFill" />
      <view v-else class="seller-head__avatar seller-head__avatar--placeholder">
        <text>{{ (seller.nickname || t('卖'))[0] }}</text>
      </view>
      <view class="seller-head__info">
        <text class="seller-head__name">{{ seller.nickname || t('卖家') }}</text>
        <text v-if="seller.creditText" class="seller-head__credit">{{ seller.creditText }}</text>
      </view>
      <view v-if="seller.onSaleCount != null" class="seller-head__onsale">
        <text class="seller-head__onsale-num">{{ seller.onSaleCount }}</text>
        <text class="seller-head__onsale-label">{{ t('在售') }}</text>
      </view>
    </view>
    <!-- 在售商品列表（契约 §四.1 sellerItems） -->
    <scroll-view scroll-y class="seller-scroll" refresher-enabled
      :refresher-triggered="refreshing" @scrolltolower="loadMore" @refresherrefresh="onRefresh">
      <view v-if="list.length > 0" class="seller-grid">
        <view class="seller-col">
          <view v-for="item in leftCol" :key="item.id" class="seller-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
            <image v-if="itemImg(item)" class="seller-card__img" :src="itemImg(item)" mode="widthFix" />
            <view v-else class="seller-card__img seller-card__img--placeholder"><view class="fi fi--md fi-box" /></view>
            <view class="seller-card__body">
              <text class="seller-card__title">{{ item.orderTitle }}</text>
              <text class="seller-card__price">¥{{ formatPrice(item.orderCost) }}</text>
            </view>
          </view>
        </view>
        <view class="seller-col">
          <view v-for="item in rightCol" :key="item.id" class="seller-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
            <image v-if="itemImg(item)" class="seller-card__img" :src="itemImg(item)" mode="widthFix" />
            <view v-else class="seller-card__img seller-card__img--placeholder"><view class="fi fi--md fi-box" /></view>
            <view class="seller-card__body">
              <text class="seller-card__title">{{ item.orderTitle }}</text>
              <text class="seller-card__price">¥{{ formatPrice(item.orderCost) }}</text>
            </view>
          </view>
        </view>
      </view>
      <!-- 接口未就绪/无数据兜底 -->
      <EmptyState v-if="!loading && list.length === 0" type="collect" :text="t('暂无在售商品')" :hint="itemsFailed ? t('卖家商品暂时无法查看') : t('TA还没有发布闲置')" />
      <view v-if="loading" class="seller-loading"><text>{{ t('加载中...') }}</text></view>
      <view v-if="!hasMore && list.length > 0" class="seller-no-more"><text>{{ t('没有更多了') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
/**
 * P1-4: 卖家在售列表（进店）— 详情页卖家卡片点击进入
 * 数据源（契约 §四.1，后端就绪前 404 优雅降级）:
 * - GET /v1/secondhand/seller/{sellerId}/profile → 头像/昵称/信用摘要/在售数
 * - GET /v1/secondhand/seller/{sellerId}/items → 在售商品分页
 * 降级链路：profile 失败 → userApi.getProfile（头像/昵称）；items 失败 → 空态提示
 */
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import EmptyState from '@/components/EmptyState.vue'
import { secondhandApi, userApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { useI18n } from 'vue-i18n'
import { firstOrderImg, formatPrice } from './shared'

const { t } = useI18n()

type SecondhandItem = SecondhandOrderResult

const sellerId = ref('')
const seller = ref<{ nickname: string; avatar: string; onSaleCount: number | null; creditText: string } | null>(null)
const list = ref<SecondhandItem[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const refreshing = ref(false)
const itemsFailed = ref(false)

const headName = ref('')

useLoad((options) => {
  sellerId.value = options?.id || ''
  if (options?.name) headName.value = decodeName(options.name)
  if (!sellerId.value) {
    Taro.showToast({ title: t('参数错误'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1000)
    return
  }
  loadProfile()
  loadData(1)
})

/** D27 同款安全解码，防止畸形 URL 参数导致崩溃 */
const decodeName = (str: string): string => {
  try { return decodeURIComponent(str) } catch { return str }
}

const loadProfile = async () => {
  try {
    const profile = await secondhandApi.sellerProfile(sellerId.value)
    const parts: string[] = []
    if (typeof profile?.goodRate === 'number') parts.push(`${t('好评率')} ${profile.goodRate}%`)
    if (typeof profile?.creditTotal === 'number') parts.push(`${t('成交')} ${profile.creditTotal} ${t('单')}`)
    // P2: 卖家响应率（getSellerResponseRate 聚合，占比%）
    if (typeof profile?.rate === 'number') parts.push(`${t('响应率')} ${profile.rate}%`)
    seller.value = {
      nickname: profile?.nickname || '',
      avatar: profile?.avatar || '',
      onSaleCount: typeof profile?.onSaleCount === 'number' ? profile.onSaleCount : null,
      creditText: parts.join(' · '),
    }
    if (profile?.nickname) headName.value = profile.nickname
  } catch {
    // 契约接口未就绪：回退现有用户资料接口
    try {
      const profile = await userApi.getProfile(sellerId.value) as unknown as { headimgUrl?: string; nickName?: string }
      seller.value = { nickname: profile?.nickName || '', avatar: profile?.headimgUrl || '', onSaleCount: null, creditText: '' }
      if (profile?.nickName) headName.value = profile.nickName
    } catch { /* 保持头部隐藏 */ }
  }
}

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  try {
    const res = await secondhandApi.sellerItems(sellerId.value, p, 10) as unknown as { list?: SecondhandItem[]; records?: SecondhandItem[]; hasMore?: boolean }
    const items = res?.list || (res as { records?: SecondhandItem[] })?.records || (Array.isArray(res) ? res : [])
    list.value = p === 1 ? items : [...list.value, ...items]
    hasMore.value = typeof res?.hasMore === 'boolean' ? res.hasMore : items.length >= 10
    page.value = p
    itemsFailed.value = false
  } catch {
    itemsFailed.value = true
    if (p === 1) list.value = []
  } finally {
    loading.value = false
  }
}

const onRefresh = async () => {
  refreshing.value = true
  await Promise.all([loadProfile(), loadData(1)])
  refreshing.value = false
}

const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }

// 双列分列（widthFix 自然高，奇偶分配）
const leftCol = computed(() => list.value.filter((_, i) => i % 2 === 0))
const rightCol = computed(() => list.value.filter((_, i) => i % 2 === 1))

const itemImg = (item: SecondhandItem) => firstOrderImg(item.orderImg)
const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })
</script>

<style lang="scss">
.seller-page { min-height: 100vh; background: var(--bg-primary); display: flex; flex-direction: column; }
.seller-scroll { flex: 1; height: calc(100vh - 240rpx); }

/* 卖家名片头 */
.seller-head {
  display: flex; align-items: center; gap: var(--space-md);
  background: var(--bg-card); padding: var(--space-md) var(--space-lg);
  margin-bottom: var(--space-xs);
}
.seller-head__avatar { width: 96rpx; height: 96rpx; border-radius: 50%; flex-shrink: 0; background: var(--bg-hover); }
.seller-head__avatar--placeholder {
  display: flex; align-items: center; justify-content: center;
  font-size: var(--font-lg); font-weight: 600; color: var(--text-inverse);
  background: linear-gradient(135deg, var(--accent), var(--secondary));
}
.seller-head__info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
.seller-head__name { font-size: var(--font-lg); font-weight: 600; color: var(--text-primary); }
.seller-head__credit { font-size: var(--font-xs); color: var(--text-tertiary); }
.seller-head__onsale { display: flex; flex-direction: column; align-items: center; flex-shrink: 0; }
.seller-head__onsale-num { font-size: var(--font-lg); font-weight: 700; color: var(--text-primary); }
.seller-head__onsale-label { font-size: var(--font-xs); color: var(--text-tertiary); }

/* 在售商品双列 */
.seller-grid { display: flex; gap: var(--space-sm); padding: var(--space-sm); }
.seller-col { flex: 1; display: flex; flex-direction: column; gap: var(--space-sm); min-width: 0; }
.seller-card { background: var(--bg-card); border-radius: var(--radius-lg); overflow: hidden; box-shadow: var(--shadow-sm); }
.seller-card__img { width: 100%; display: block; min-height: 160rpx; background: var(--bg-hover); }
.seller-card__img--placeholder { display: flex; align-items: center; justify-content: center; font-size: var(--fs-60); height: 280rpx; }
.seller-card__body { padding: var(--space-sm); }
.seller-card__title { font-size: var(--fs-26); font-weight: 500; color: var(--text-primary); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; line-height: 1.4; }
.seller-card__price { display: block; font-size: var(--font-md); color: var(--price, var(--price)); font-weight: 700; margin-top: var(--space-xs); }
.seller-loading { text-align: center; padding: var(--space-md); font-size: var(--font-xs); color: var(--text-tertiary); }
.seller-no-more { text-align: center; padding: var(--space-md); font-size: var(--font-xs); color: var(--text-disabled); }
</style>
