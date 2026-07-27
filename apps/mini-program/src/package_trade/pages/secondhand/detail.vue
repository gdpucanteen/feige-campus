<template>
  <view class="sh-detail">
    <CustomNavBar :title="t('商品详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>加载中...</text></view>
    <view v-else-if="detail" class="detail">
      <image v-if="detail.orderImg" class="detail__img" :src="detail.orderImg" mode="aspectFill" />
      <view class="detail__body">
        <text class="detail__price">¥{{ detail.orderCost }}</text>
        <text class="detail__title">{{ detail.orderTitle }}</text>
        <text class="detail__content">{{ detail.orderContent }}</text>
        <view class="detail__meta"><text>分类: {{ detail.orderKind }}</text><text>联系方式: {{ detail.orderContact }}</text></view>
        <button class="detail__btn" @tap="handleBuy">{{ t('联系卖家') }}</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const detail = ref<any>(null)
const loading = ref(true)
const id = ref('')
useLoad((options) => { id.value = options?.id || ''; loadDetail() })
const loadDetail = async () => { try { detail.value = await secondhandApi.detail(id.value) } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false } }
const handleBuy = () => Taro.showToast({ title: t('聊天功能开发中'), icon: 'none' })
</script>

<style lang="scss">
.sh-detail { min-height: 100vh; background: #f5f5f5; }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; font-size: 28rpx; }
.detail { background: #fff; }
.detail__img { width: 100%; height: 500rpx; }
.detail__body { padding: 32rpx; }
.detail__price { font-size: 48rpx; color: #ff4d4f; font-weight: 700; }
.detail__title { display: block; font-size: 34rpx; font-weight: 600; margin: 16rpx 0; }
.detail__content { display: block; font-size: 28rpx; color: #666; line-height: 1.8; }
.detail__meta { display: flex; flex-direction: column; gap: 8rpx; margin: 24rpx 0; font-size: 24rpx; color: #999; }
.detail__btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; }
</style>
