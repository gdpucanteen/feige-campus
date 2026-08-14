<template>
  <view class="errand-detail-page">
    <CustomNavBar :title="t('跑腿详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>{{ t('加载中...') }}</text></view>
    <view v-else-if="detail" class="detail">
      <text class="detail__title">{{ detail.orderTitle }}</text>
      <view class="detail__info">
        <text class="detail__price">¥{{ detail.orderCost }}</text>
        <text class="detail__state">{{ stateText(detail.orderState) }}</text>
      </view>
      <text class="detail__content">{{ detail.orderContent }}</text>
      <view class="detail__meta">
        <text>📍 {{ detail.orderStartPlace }} → {{ detail.orderEndPlace }}</text>
        <text>👤 {{ detail.orderContact }}</text>
        <text>⏰ {{ t('截止') }}: {{ detail.orderDeadline }}</text>
      </view>
      <button v-if="detail.orderState === 0" class="detail__btn" @tap="handleAccept">{{ t('接单') }}</button>
      <button v-if="detail.orderState === 1" class="detail__btn" @tap="handleFinish">{{ t('完成') }}</button>
    </view>
    <!-- M8修复: 添加空状态分支，API 返回 null 时显示提示 -->
    <view v-else class="detail-empty">
      <text style="font-size: 80rpx">📦</text>
      <text class="detail-empty__text">{{ t('订单不存在或已被删除') }}</text>
      <button class="detail-empty__btn" @tap="goBack">{{ t('返回列表') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

interface ErrandDetail {
  orderId: string
  orderTitle: string
  orderCost: number
  orderState: number
  orderContent: string
  orderStartPlace: string
  orderEndPlace: string
  orderContact: string
  orderDeadline: string
}

const { t } = useI18n()
const detail = ref<ErrandDetail | null>(null)
const loading = ref(true)
const orderId = ref('')

useLoad((options) => { orderId.value = options?.id || ''; if (orderId.value) loadDetail(); else { Taro.showToast({ title: t('参数错误'), icon: 'none' }); loading.value = false } })
const loadDetail = async () => { if (!orderId.value) return; try { detail.value = await errandApi.detail(orderId.value) as unknown as ErrandDetail } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false } }
const stateText = (s: number) => ({ 0: t('待接单'), 1: t('已接单'), 2: t('进行中'), 3: t('已完成'), 4: t('已取消') }[s] || t('未知'))
const handleAccept = async () => { try { await errandApi.accept(orderId.value); Taro.showToast({ title: t('接单成功'), icon: 'success' }); loadDetail() } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) } }
const handleFinish = async () => { try { await errandApi.finish(orderId.value); Taro.showToast({ title: t('已完成'), icon: 'success' }); loadDetail() } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) } }
// M8修复: 添加返回函数
const goBack = () => Taro.navigateBack({ delta: 1 })
</script>

<style lang="scss">
.errand-detail-page { min-height: 100vh; background: #f5f5f5; }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; font-size: 28rpx; }
.detail { background: #fff; margin: 16rpx; border-radius: 16rpx; padding: 32rpx; }
.detail__title { font-size: 36rpx; font-weight: 700; }
.detail__info { display: flex; justify-content: space-between; align-items: center; margin: 16rpx 0; }
.detail__price { font-size: 40rpx; color: #ff4d4f; font-weight: 700; }
.detail__state { font-size: 26rpx; color: #4f46e5; }
.detail__content { display: block; font-size: 28rpx; color: #333; line-height: 1.8; margin: 16rpx 0; }
.detail__meta { display: flex; flex-direction: column; gap: 12rpx; font-size: 24rpx; color: #999; }
.detail__btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; margin-top: 32rpx; }
/* M8修复: 空状态样式 */
.detail-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; gap: 16rpx; }
.detail-empty__text { font-size: 28rpx; color: #999; }
.detail-empty__btn { margin-top: 24rpx; width: 240rpx; height: 72rpx; background: #4f46e5; color: #fff; border-radius: 36rpx; font-size: 28rpx; border: none; }
</style>
