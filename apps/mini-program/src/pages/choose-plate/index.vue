<template>
  <view class="plate-page">
    <CustomNavBar :title="t('选择板块')" show-back />
    <view class="plate-list">
      <view v-for="plate in plates" :key="plate.plateId" class="plate-item" @tap="handleSelect(plate)">
        <text class="plate-item__icon">{{ plate.icon || '📋' }}</text>
        <view class="plate-item__info">
          <text class="plate-item__name">{{ plate.plateName }}</text>
          <text class="plate-item__desc">{{ plate.plateDesc || t('暂无描述') }}</text>
        </view>
        <text class="plate-item__arrow">›</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const plates = ref<any[]>([])

useLoad(async () => {
  try { plates.value = await contentApi.getPlates(auth.schoolId) } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
})

const handleSelect = (plate: { plateId: string; plateName?: string }) => {
  Taro.eventCenter.trigger('choosePlate', plate)
  Taro.navigateBack()
}
</script>

<style lang="scss">
.plate-page { min-height: 100vh; background: #f5f5f5; }
.plate-list { padding: 24rpx; }
.plate-item { display: flex; align-items: center; background: #fff; border-radius: 12rpx; padding: 24rpx; margin-bottom: 16rpx; }
.plate-item__icon { font-size: 48rpx; }
.plate-item__info { flex: 1; margin-left: 16rpx; }
.plate-item__name { font-size: 30rpx; font-weight: 600; }
.plate-item__desc { display: block; font-size: 24rpx; color: #999; margin-top: 4rpx; }
.plate-item__arrow { font-size: 32rpx; color: #ccc; }
</style>
