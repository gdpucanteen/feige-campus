<template>
  <view class="exchange-page">
    <CustomNavBar :title="t('积分兑换')" show-back />

    <!-- 积分显示 -->
    <view class="exchange-page__score">
      <view class="exchange-page__score-info">
        <text class="exchange-page__score-label">{{ t('当前积分') }}</text>
        <text class="exchange-page__score-value">{{ myScore }}</text>
      </view>
      <button class="exchange-page__records-btn" @tap="goRecords">{{ t('兑换记录') }}</button>
    </view>

    <!-- 商品列表 -->
    <view v-if="loading && itemList.length === 0" class="exchange-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else-if="!loading && itemList.length === 0" class="exchange-page__empty">
      <view class="medal medal--star"><view class="fi fi--xl fi-gift" /></view>
      <text class="exchange-page__empty-text">{{ t('暂无可兑换商品') }}</text>
    </view>

    <scroll-view v-else scroll-y class="exchange-page__list" @scrolltolower="loadMore">
      <view v-for="item in itemList" :key="item.id" class="exchange-page__card">
        <image
          class="exchange-page__card-img"
          :src="item.imageUrl || defaultImg"
          mode="aspectFill"
        />
        <view class="exchange-page__card-info">
          <text class="exchange-page__card-name">{{ item.name }}</text>
          <text v-if="item.description" class="exchange-page__card-desc">{{ item.description }}</text>
          <view class="exchange-page__card-meta">
            <text class="exchange-page__card-points">🏅 {{ item.pointsRequired }} 积分</text>
            <text class="exchange-page__card-stock">库存: {{ item.stock }}</text>
          </view>
          <button
            class="exchange-page__btn"
            :class="{ 'exchange-page__btn--disabled': item.stock <= 0 || myScore < item.pointsRequired }"
            :disabled="item.stock <= 0 || myScore < item.pointsRequired"
            @tap="handleRedeem(item)"
          >
            {{ item.stock <= 0 ? t('已兑完') : myScore < item.pointsRequired ? t('积分不足') : t('兑换') }}
          </button>
        </view>
      </view>
      <view v-if="!hasMore" class="exchange-page__end"><text>{{ t('没有更多了~') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { exchangeApi, scoreApi, type ExchangeItem } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(true)
const myScore = ref(0)
const itemList = ref<ExchangeItem[]>([])
const page = ref(1)
const pageSize = 10 // MP-EXCHANGE-03修复: 提取为变量，避免硬编码
const hasMore = ref(true)

const defaultImg = `data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><rect width="100" height="100" rx="20" fill="%23f0f0f0"/><text x="50" y="60" font-size="30" text-anchor="middle" fill="%23ccc">${t('礼品')}</text></svg>`

useLoad(async () => {
  await loadData()
})

const loadData = async (mode: boolean | 'refresh' = false) => {
  if (mode === false) {
    page.value = 1
    loading.value = true
    hasMore.value = true
  }
  try {
    // 并行加载积分和商品列表
    const [scoreRes, itemsRes] = await Promise.all([
      scoreApi.balance().catch(() => 0),
      exchangeApi.items(page.value, pageSize),
    ])
    myScore.value = typeof scoreRes === 'number' ? scoreRes : 0
    const list = itemsRes?.list || []
    if (mode === true) {
      // 加载更多：追加到列表末尾
      itemList.value = [...itemList.value, ...list]
    } else {
      // 初始加载或刷新当前页：替换列表
      itemList.value = list
    }
    hasMore.value = list.length >= pageSize
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const handleRedeem = (item: ExchangeItem) => {
  Taro.showModal({
    title: t('确认兑换'),
    content: `确认使用 ${item.pointsRequired} 积分兑换「${item.name}」？`,
    confirmText: t('确认兑换'),
    success: async (res) => {
      if (res.confirm) {
        Taro.showLoading({ title: t('兑换中...') })
        try {
          await exchangeApi.redeem(item.id)
          Taro.hideLoading()
          Taro.showToast({ title: t('兑换成功'), icon: 'success' })
          // MP-EXCHANGE-01修复: 重新拉取积分和列表，而非乐观更新
          // FIX-BUG-05修复: 保持当前页而非跳回第一页
          await loadData('refresh')
        } catch (e: unknown) {
          Taro.hideLoading()
          Taro.showToast({ title: (e as Error)?.message || t('兑换失败'), icon: 'none' })
        }
      }
    },
  })
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadData(true)
  }
}

const goRecords = () => {
  Taro.navigateTo({ url: '/package_misc/pages/exchange-records/index' })
}
</script>

<style lang="scss">
.exchange-page {
  min-height: 100vh; background: var(--bg-primary);
  &__score { display: flex; align-items: center; justify-content: space-between; padding: 32rpx 24rpx; background: linear-gradient(135deg, var(--accent), var(--secondary)); }
  &__score-info { display: flex; flex-direction: column; gap: 8rpx; }
  &__score-label { font-size: var(--fs-24); color: rgba(255,255,255,0.8); }
  &__score-value { font-size: var(--fs-48); font-weight: 700; color: #fff; }
  &__records-btn { background: rgba(255,255,255,0.2); color: #fff; border: none; font-size: var(--fs-24); padding: 8rpx 24rpx; border-radius: 24rpx; }
  &__list { height: calc(100vh - 200rpx); padding: 16rpx; }
  &__card { display: flex; background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
  &__card-img { width: 160rpx; height: 160rpx; border-radius: 12rpx; flex-shrink: 0; background: var(--bg-primary); }
  &__card-info { flex: 1; margin-left: 24rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__card-name { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
  &__card-desc { font-size: var(--fs-24); color: var(--text-tertiary); overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; }
  &__card-meta { display: flex; gap: 16rpx; align-items: center; }
  &__card-points { font-size: var(--fs-28); color: var(--price); font-weight: 600; }
  &__card-stock { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__btn { align-self: flex-start; background: var(--accent); color: #fff; border: none; font-size: var(--fs-24); padding: 0 24rpx; height: 56rpx; line-height: 56rpx; border-radius: 28rpx; }
  &__btn--disabled { background: #ccc; color: #fff; }
  &__loading, &__empty { display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 120rpx 0; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__empty-text { font-size: var(--fs-28); color: var(--text-tertiary); margin-top: 16rpx; }
  &__end { text-align: center; padding: 24rpx; font-size: var(--fs-24); color: var(--text-disabled); }
}
</style>
