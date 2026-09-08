<template>
  <view class="party-detail">
    <CustomNavBar :title="t('组局详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>{{ t('加载中...') }}</text></view>
    <view v-else-if="detail" class="detail">
      <!-- BUG-5修复: 字段对齐后端 Party 实体 title/detail/address/numJoin/num/time -->
      <text class="detail__title">{{ detail.title }}</text>
      <text class="detail__content">{{ detail.detail }}</text>
      <view class="detail__meta">
        <text>📍 {{ detail.address || t('未知') }}</text>
        <text>👥 {{ detail.numJoin || 0 }}/{{ detail.num || '∞' }}</text>
        <text>⏰ {{ formatTime(detail.time) }}</text>
      </view>
      <button class="detail__btn" @tap="handleJoin">{{ t('加入组局') }}</button>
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
// BUG-5修复: 本地类型对齐后端 Party 实体字段（services 层 PartyVO 字段名与实体不符，此处不再依赖）
interface PartyDetail {
  id: string
  title?: string
  detail?: string
  address?: string
  numJoin?: number
  num?: number
  time?: string
  status?: number
  userId?: string
  createTime?: string
}

const detail = ref<PartyDetail | null>(null)
const loading = ref(true)
const id = ref('')
useLoad((options) => { id.value = options?.id || ''; loadDetail() })
const loadDetail = async () => { try { detail.value = await partyApi.detail(id.value) as unknown as PartyDetail } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false } }
const handleJoin = async () => { try { await partyApi.join(id.value); Taro.showToast({ title: t('加入成功'), icon: 'success' }); loadDetail() } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) } }
// 后端 LocalDateTime 以 ISO "T" 分隔输出，展示时转空格
const formatTime = (time?: string) => (time ? String(time).replace('T', ' ').substring(0, 16) : '')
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
