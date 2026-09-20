<template>
  <view class="party-page">
    <CustomNavBar :title="t('组局')" show-back />
    <scroll-view scroll-y class="party-scroll" @scrolltolower="loadMore">
      <view v-for="item in list" :key="item.id" class="party-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
        <!-- BUG-5修复: 字段对齐后端 Party 实体 title/detail/address/numJoin/num -->
        <text class="party-card__title">{{ item.title }}</text>
        <text class="party-card__content">{{ item.detail }}</text>
        <view class="party-card__footer">
          <view class="u-inline-row"><view class="fi fi--xs fi-location" /><text>{{ item.address || t('未知') }}</text></view>
          <view class="u-inline-row"><view class="fi fi--xs fi-users" /><text>{{ item.numJoin || 0 }}/{{ item.num || '∞' }}</text></view>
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

// BUG-5修复: 本地类型对齐后端 Party 实体字段
interface PartyItem {
  id: string
  title?: string
  detail?: string
  address?: string
  numJoin?: number
  num?: number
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
.party-page { min-height: 100vh; background: var(--bg-primary); }
.party-scroll { height: calc(100vh - 140rpx); }
.party-card { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin: 16rpx; }
.party-card__title { font-size: var(--fs-30); font-weight: 600; }
.party-card__content { display: block; font-size: var(--fs-26); color: var(--text-secondary); margin: 12rpx 0; }
.party-card__footer { display: flex; justify-content: space-between; font-size: var(--fs-22); color: var(--text-tertiary); }
.party-empty { text-align: center; padding: 48rpx; color: var(--text-disabled); }
</style>
