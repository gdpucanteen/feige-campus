<template>
  <view class="plate-page">
    <CustomNavBar :title="t('选择板块')" show-back />
    <!-- AK1: 搜索栏 -->
    <view class="plate-page__search">
      <view class="plate-page__search-icon fi fi--md fi-search" />
      <input
        v-model="searchKey"
        class="plate-page__search-input"
        :placeholder="t('搜索板块...')"
      />
    </view>
    <view class="plate-list">
      <view
        v-for="plate in filteredPlates"
        :key="plate.plateId"
        class="plate-item t-press"
        hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="handleSelect(plate)">
        <view class="plate-item__icon">
          <image v-if="plate.portraitUrl" class="plate-item__portrait" :src="plate.portraitUrl" mode="aspectFill" />
          <view v-else class="fi fi--xl fi-folder" />
        </view>
        <view class="plate-item__info">
          <!-- BUG-11修复: 后端 Plate 实体字段为 name/introduction（无 plateName/plateDesc） -->
          <text class="plate-item__name">{{ plate.name }}</text>
          <text class="plate-item__desc">{{ plate.introduction || t('暂无描述') }}</text>
          <!-- AK1: 帖子数 -->
          <view v-if="plate.contentNum !== undefined" class="plate-item__count"><view class="fi fi--2xs fi-pen" /><text>{{ plate.contentNum }}{{ t('帖子') }}</text></view>
        </view>
        <text class="plate-item__arrow">›</text>
      </view>
      <!-- AK1: 空状态 -->
      <view v-if="filteredPlates.length === 0" class="plate-page__empty">
        <text>{{ t('未找到相关板块') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
// BUG-11修复: 后端 Plate 实体字段为 plateId/name/introduction/portraitUrl/contentNum/userNum
interface PlateItem {
  plateId: string
  name?: string
  introduction?: string
  portraitUrl?: string
  contentNum?: number
}

const plates = ref<PlateItem[]>([])
const searchKey = ref('')

// AK1: 搜索过滤
const filteredPlates = computed(() => {
  if (!searchKey.value.trim()) return plates.value
  const key = searchKey.value.toLowerCase()
  return plates.value.filter(p =>
    (p.name || '').toLowerCase().includes(key) ||
    (p.introduction || '').toLowerCase().includes(key)
  )
})

useLoad(async () => {
  try { plates.value = (await contentApi.getPlates(auth.schoolId)) as PlateItem[] } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
})

// BUG-11修复: 回传 name 字段（后端 Plate 实体字段），publish 页按 name 读取
const handleSelect = (plate: { plateId: string; name?: string }) => {
  Taro.eventCenter.trigger('choosePlate', plate)
  Taro.navigateBack()
}
</script>

<style lang="scss">
.plate-page { min-height: 100vh; background: var(--bg-primary); }
.plate-page__search { display: flex; align-items: center; gap: 8rpx; margin: 16rpx 24rpx; height: 64rpx; background: var(--bg-card); border-radius: 32rpx; padding: 0 24rpx; }
.plate-page__search-icon { font-size: var(--fs-28); }
.plate-page__search-input { flex: 1; font-size: var(--fs-26); }
.plate-page__empty { text-align: center; padding: 80rpx 0; color: var(--text-disabled); font-size: var(--fs-26); }
.plate-list { padding: 24rpx; }
.plate-item { display: flex; align-items: center; background: var(--bg-card); border-radius: 12rpx; padding: 24rpx; margin-bottom: 16rpx; }
.plate-item__icon { width: 64rpx; height: 64rpx; display: flex; align-items: center; justify-content: center; color: var(--text-tertiary); }
.plate-item__portrait { width: 100%; height: 100%; border-radius: var(--radius-md); }
.plate-item__info { flex: 1; margin-left: 16rpx; }
.plate-item__name { font-size: var(--fs-30); font-weight: 600; }
.plate-item__desc { display: block; font-size: var(--fs-24); color: var(--text-tertiary); margin-top: 4rpx; }
.plate-item__count { display: flex; align-items: center; gap: 6rpx; font-size: var(--fs-22); color: var(--text-tertiary); margin-top: 8rpx; }
.plate-item__arrow { font-size: var(--fs-32); color: var(--text-disabled); }
</style>
