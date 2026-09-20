<template>
  <view class="maintenance-page">
    <view class="maintenance-page__container">
      <text class="maintenance-page__icon">🔧</text>
      <text class="maintenance-page__message">{{ message }}</text>
      <text v-if="maintenanceStart && maintenanceEnd" class="maintenance-page__time">
        维护时间：{{ maintenanceStart }} - {{ maintenanceEnd }}
      </text>
      <text class="maintenance-page__sub-message">{{ t('给您带来的不便敬请谅解') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useLoad } from '@tarojs/taro'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const message = ref('系统维护中，请稍后再试。')
const maintenanceStart = ref('')
const maintenanceEnd = ref('')

useLoad((options) => {
  if (options?.message) {
    try {
      message.value = decodeURIComponent(options.message)
    } catch {
      message.value = options.message
    }
  }
  if (options?.maintenanceStart) maintenanceStart.value = options.maintenanceStart
  if (options?.maintenanceEnd) maintenanceEnd.value = options.maintenanceEnd
})
</script>

<style lang="scss">
.maintenance-page { min-height: 100vh; background: var(--bg-hover); display: flex; align-items: center; justify-content: center; }
.maintenance-page__container { display: flex; flex-direction: column; align-items: center; padding: 64rpx; }
.maintenance-page__icon { font-size: var(--fs-120); margin-bottom: 32rpx; }
.maintenance-page__message { font-size: var(--fs-36); color: var(--text-primary); text-align: center; margin-bottom: 16rpx; }
.maintenance-page__time { font-size: var(--fs-28); color: var(--text-secondary); text-align: center; margin-bottom: 16rpx; }
.maintenance-page__sub-message { font-size: var(--fs-26); color: var(--text-tertiary); text-align: center; }
</style>
