<template>
  <view class="party-detail">
    <CustomNavBar :title="t('组局详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>{{ t('加载中...') }}</text></view>
    <view v-else-if="detail" class="detail">
      <text class="detail__title">{{ detail.partyTitle || detail.title }}</text>
      <text class="detail__content">{{ detail.partyContent || detail.content }}</text>
      <view class="detail__meta">
        <text>📍 {{ detail.partyPlace || detail.place || t('未知') }}</text>
        <text>👥 {{ detail.joinNum || 0 }}/{{ detail.maxNum || '∞' }}</text>
        <text>⏰ {{ detail.partyTime || detail.createTime }}</text>
      </view>
      <button class="detail__btn" @tap="handleJoin">{{ detail.joined ? t('已加入') : t('加入组局') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { partyApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const detail = ref<Record<string, unknown> | null>(null)
const loading = ref(true)
const id = ref('')
useLoad((options) => { id.value = options?.id || ''; loadDetail() })
const loadDetail = async () => { try { detail.value = await partyApi.detail(id.value) } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false } }
const handleJoin = async () => { try { await partyApi.join(id.value); Taro.showToast({ title: t('加入成功'), icon: 'success' }); loadDetail() } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) } }
</script>

<style lang="scss">
.party-detail { min-height: 100vh; background: #f5f5f5; }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; font-size: 28rpx; }
.detail { background: #fff; margin: 16rpx; border-radius: 16rpx; padding: 32rpx; }
.detail__title { font-size: 36rpx; font-weight: 700; }
.detail__content { display: block; font-size: 28rpx; color: #333; line-height: 1.8; margin: 16rpx 0; }
.detail__meta { display: flex; flex-direction: column; gap: 12rpx; font-size: 24rpx; color: #999; margin: 24rpx 0; }
.detail__btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; }
</style>
