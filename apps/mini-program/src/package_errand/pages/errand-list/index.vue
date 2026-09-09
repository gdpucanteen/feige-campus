<template>
  <view class="errand-list-page">
    <CustomNavBar :title="t('跑腿大厅')" show-back />
    <!-- P1-2: 筛选面板 — 分类 chips + 排序 chips + 金额区间 -->
    <view class="hall-filters">
      <scroll-view scroll-x class="hall-filters__row" enhanced :show-scrollbar="false">
        <view class="hall-filters__chips">
          <text
            v-for="kind in HALL_KINDS"
            :key="kind.value"
            :class="['hall-chip', { 'hall-chip--active': filters.orderKind === kind.value }]"
            @tap="setKind(kind.value)"
          >{{ t(kind.label) }}</text>
        </view>
      </scroll-view>
      <view class="hall-filters__row hall-filters__row--fixed">
        <view class="hall-filters__chips">
          <text
            v-for="s in HALL_SORTS"
            :key="s.value"
            :class="['hall-chip', 'hall-chip--sort', { 'hall-chip--active': filters.sort === s.value }]"
            @tap="setSort(s.value)"
          >{{ t(s.label) }}</text>
        </view>
        <view class="hall-cost-range">
          <input
            v-model="filters.minCost"
            class="hall-cost-input"
            type="digit"
            :placeholder="t('最低')"
            placeholder-class="hall-cost-input__ph"
            @confirm="applyFilters"
          />
          <text class="hall-cost-range__sep">-</text>
          <input
            v-model="filters.maxCost"
            class="hall-cost-input"
            type="digit"
            :placeholder="t('最高')"
            placeholder-class="hall-cost-input__ph"
            @confirm="applyFilters"
          />
        </view>
      </view>
    </view>
    <scroll-view scroll-y class="errand-scroll" @scrolltolower="loadMore">
      <view v-for="item in list" :key="item.id" class="errand-card" @tap="goDetail(item.id)">
        <view class="errand-card__header">
          <text class="errand-card__title">{{ item.orderTitle }}</text>
          <text class="errand-card__price">¥{{ item.orderCost }}</text>
        </view>
        <text class="errand-card__content">{{ item.orderContent }}</text>
        <view class="errand-card__footer">
          <text class="errand-card__route">📍 {{ item.orderStartPlace }} → {{ item.orderEndPlace }}</text>
          <text class="errand-card__state">{{ stateText(item.orderState) }}</text>
        </view>
      </view>
      <view v-if="list.length === 0" class="errand-empty"><text>{{ t('暂无跑腿订单') }}</text></view>
      <view v-if="hasMore && list.length > 0" class="errand-more"><text>{{ t('加载更多...') }}</text></view>
    </scroll-view>
    <view class="errand-fab" @tap="goPublish"><text style="font-size:48rpx">➕</text></view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad, usePullDownRefresh, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import {
  HALL_KINDS,
  HALL_SORTS,
  DEFAULT_HALL_FILTERS,
  buildHallListParams,
  buildHallShareTitle,
  type HallFilterState,
  type HallSort,
} from './filters'

interface ErrandListItem {
  // BUG-1修复: 后端 ErrandOrder 实体主键序列化为 id（非 orderId）
  id: string
  orderTitle: string
  orderCost: number
  orderContent: string
  orderStartPlace: string
  orderEndPlace: string
  orderState: number
}

const { t } = useI18n()
const auth = useAuthStore()

const list = ref<ErrandListItem[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
// P1-2: 筛选状态（分类/排序/金额区间）
const filters = reactive<HallFilterState>({ ...DEFAULT_HALL_FILTERS })
const shareSample = ref<ErrandListItem | null>(null)

useLoad(() => loadData(1))
// BUG-15修复: 页面已开启 enablePullDownRefresh，必须注册处理器并停止动画
usePullDownRefresh(() => { loadData(1).finally(() => Taro.stopPullDownRefresh()) })

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  try {
    const res = await errandApi.list(buildHallListParams({ page: p, pageSize: 10, schoolId: auth.schoolId, filters })) as unknown as { list: ErrandListItem[]; hasMore: boolean }
    list.value = p === 1 ? res.list : [...list.value, ...res.list]
    hasMore.value = res.hasMore; page.value = p
    if (p === 1) shareSample.value = res.list[0] || null
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false }
}
const loadMore = () => { if (hasMore.value) loadData(page.value + 1) }

// P1-2: 筛选动作 — 切换分类/排序立即重查；金额区间在 input confirm 时生效
const setKind = (kind: string) => { if (filters.orderKind !== kind) { filters.orderKind = kind; loadData(1) } }
const setSort = (sort: HallSort) => { if (filters.sort !== sort) { filters.sort = sort; loadData(1) } }
const applyFilters = () => { loadData(1) }

// BUG-3修复: 状态码对齐后端 ErrandOrderState（0/1/2/5/7/10）
const stateText = (s: number) => ({ 0: t('待接单'), 1: t('已支付'), 2: t('已接单'), 5: t('已完成'), 7: t('申诉中'), 10: t('已取消') }[s] || t('未知'))
const goDetail = (id: string) => Taro.navigateTo({ url: `/package_errand/pages/errand-detail/index?id=${id}` })
const goPublish = () => Taro.navigateTo({ url: '/package_errand/pages/errand-publish/index' })

// P1-5: 分享 — 大厅入口卡片（标题带在售单摘要，落地页即本页，无需参数）
useShareAppMessage(() => ({
  title: buildHallShareTitle(shareSample.value),
  path: '/package_errand/pages/errand-list/index',
}))
useShareTimeline(() => ({
  title: buildHallShareTitle(shareSample.value),
  query: '',
}))
</script>

<style lang="scss">
.errand-list-page { min-height: 100vh; background: #f5f5f5; }
/* P1-2: 筛选面板 */
.hall-filters { background: #fff; padding: 12rpx 16rpx 16rpx; }
.hall-filters__row { white-space: nowrap; }
.hall-filters__row--fixed { display: flex; align-items: center; justify-content: space-between; margin-top: 12rpx; }
.hall-filters__chips { display: inline-flex; gap: 12rpx; }
.hall-chip {
  display: inline-block; padding: 8rpx 24rpx; border-radius: 24rpx;
  font-size: 24rpx; color: #666; background: #f5f5f5; margin-right: 4rpx;
}
.hall-chip--sort { background: #fff; border: 1rpx solid #e5e5e5; }
.hall-chip--active { background: #4f46e5; color: #fff; border-color: #4f46e5; }
.hall-cost-range { display: flex; align-items: center; gap: 8rpx; flex-shrink: 0; margin-left: 16rpx; }
.hall-cost-range__sep { font-size: 24rpx; color: #999; }
.hall-cost-input {
  width: 96rpx; height: 52rpx; border: 1rpx solid #e5e5e5; border-radius: 10rpx;
  font-size: 22rpx; padding: 0 12rpx; text-align: center;
}
.hall-cost-input__ph { color: #ccc; }
.errand-scroll { height: calc(100vh - 300rpx); }
.errand-card { background: #fff; border-radius: 16rpx; padding: 24rpx; margin: 16rpx; }
.errand-card__header { display: flex; justify-content: space-between; align-items: center; }
.errand-card__title { font-size: 30rpx; font-weight: 600; flex: 1; }
.errand-card__price { font-size: 36rpx; color: #ff4d4f; font-weight: 700; }
.errand-card__content { display: block; font-size: 26rpx; color: #666; margin: 12rpx 0; }
.errand-card__footer { display: flex; justify-content: space-between; align-items: center; }
.errand-card__route { font-size: 22rpx; color: #999; }
.errand-card__state { font-size: 22rpx; color: #4f46e5; }
.errand-empty, .errand-more { text-align: center; padding: 48rpx; color: #ccc; font-size: 26rpx; }
.errand-fab { position: fixed; right: 32rpx; bottom: 64rpx; width: 100rpx; height: 100rpx; background: #4f46e5; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(79,70,229,0.4); }
</style>
