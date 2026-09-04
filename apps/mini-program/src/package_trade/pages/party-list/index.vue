<template>
  <view class="party-page">
    <CustomNavBar :title="t('组局')" show-back />
    <scroll-view scroll-y class="party-scroll" @scrolltolower="loadMore">
      <view v-for="item in list" :key="item.id" class="party-card" @tap="goDetail(item.id)">
        <text class="party-card__title">{{ item.partyTitle || item.title }}</text>
        <text class="party-card__content">{{ item.partyContent || item.content }}</text>
        <view class="party-card__footer">
          <text>📍 {{ item.partyPlace || item.place || t('未知') }}</text>
          <text>👥 {{ item.joinNum || 0 }}/{{ item.maxNum || '∞' }}</text>
        </view>
      </view>
      <view v-if="list.length === 0" class="party-empty"><text>{{ t('暂无组局') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { partyApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

interface PartyItem {
  id: string
  partyTitle?: string
  title?: string
  partyContent?: string
  content?: string
  partyPlace?: string
  place?: string
  joinNum?: number
  maxNum?: number | string
}

const list = ref<PartyItem[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)

useLoad(() => loadData(1))
const loadData = async (p: number) => { if (loading.value) return; loading.value = true; try { const res = await partyApi.list({ page: p, pageSize: 10, schoolId: auth.schoolId }) as { list: typeof list.value; hasMore: boolean }; const items = res?.list || []; list.value = p === 1 ? items : [...list.value, ...items]; hasMore.value = res?.hasMore ?? false; page.value = p } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false } }
const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }
const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/party-detail/index?id=${id}` })
</script>

<style lang="scss">
.party-page { min-height: 100vh; background: #f5f5f5; }
.party-scroll { height: calc(100vh - 140rpx); }
.party-card { background: #fff; border-radius: 16rpx; padding: 24rpx; margin: 16rpx; }
.party-card__title { font-size: 30rpx; font-weight: 600; }
.party-card__content { display: block; font-size: 26rpx; color: #666; margin: 12rpx 0; }
.party-card__footer { display: flex; justify-content: space-between; font-size: 22rpx; color: #999; }
.party-empty { text-align: center; padding: 48rpx; color: #ccc; }
</style>
