<template>
  <view class="secondhand-page">
    <CustomNavBar :title="t('二手交易')" show-back />
    <scroll-view scroll-y class="sh-scroll" @scrolltolower="loadMore">
      <view v-for="item in list" :key="item.id" class="sh-card" @tap="goDetail(item.id)">
        <image v-if="item.orderImg" class="sh-card__img" :src="item.orderImg" mode="aspectFill" />
        <view class="sh-card__body">
          <text class="sh-card__title">{{ item.orderTitle }}</text>
          <text class="sh-card__price">¥{{ item.orderCost }}</text>
          <text class="sh-card__kind">{{ item.orderKind }}</text>
        </view>
      </view>
      <view v-if="list.length === 0" class="sh-empty"><text>{{ t('暂无商品') }}</text></view>
    </scroll-view>
    <view class="sh-fab" @tap="goPublish"><text style="font-size:48rpx">➕</text></view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

interface SecondhandItem {
  id: string
  orderImg?: string
  orderTitle?: string
  orderCost?: number | string
  orderKind?: string
}

const list = ref<SecondhandItem[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)

useLoad(() => loadData(1))
const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  try { const res = await secondhandApi.list({ page: p, pageSize: 10, schoolId: auth.schoolId }) as { list: typeof list.value; hasMore: boolean }; list.value = p === 1 ? res.list : [...list.value, ...res.list]; hasMore.value = res.hasMore; page.value = p }
  catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false }
}
const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }
const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })
const goPublish = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/publish' })
</script>

<style lang="scss">
.secondhand-page { min-height: 100vh; background: #f5f5f5; }
.sh-scroll { height: calc(100vh - 140rpx); }
.sh-card { background: #fff; border-radius: 16rpx; margin: 16rpx; overflow: hidden; }
.sh-card__img { width: 100%; height: 300rpx; }
.sh-card__body { padding: 24rpx; }
.sh-card__title { font-size: 30rpx; font-weight: 600; }
.sh-card__price { display: block; font-size: 36rpx; color: #ff4d4f; font-weight: 700; margin: 8rpx 0; }
.sh-card__kind { font-size: 22rpx; color: #999; }
.sh-empty { text-align: center; padding: 48rpx; color: #ccc; }
.sh-fab { position: fixed; right: 32rpx; bottom: 64rpx; width: 100rpx; height: 100rpx; background: #4f46e5; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 8rpx 24rpx rgba(79,70,229,0.4); }
</style>
