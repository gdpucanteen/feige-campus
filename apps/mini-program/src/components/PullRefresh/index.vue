<template>
  <view class="pull-refresh" :style="{ height: height + 'rpx' }">
    <view class="pull-refresh__icon" :style="{ transform: `rotate(${rotateDeg}deg)` }">
      <text v-if="!refreshing">⬇</text>
      <text v-else class="pull-refresh__spinner">⟳</text>
    </view>
    <text class="pull-refresh__text">{{ statusText }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

const props = withDefaults(defineProps<{
  height: number
  refreshing: boolean
  threshold?: number
}>(), {
  threshold: 80,
})

const { t } = useI18n()

const rotateDeg = computed(() => {
  if (props.refreshing) return 0
  const progress = Math.min(props.height / props.threshold, 1)
  return progress * 180
})

const statusText = computed(() => {
  if (props.refreshing) return t('正在刷新...')
  if (props.height >= props.threshold) return t('松开立即刷新')
  return t('下拉刷新')
})
</script>

<style lang="scss">
.pull-refresh {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12rpx;
  overflow: hidden;
  transition: height 0.3s ease;
}
.pull-refresh__icon {
  font-size: 32rpx;
  color: #4f46e5;
  transition: transform 0.3s ease;
}
.pull-refresh__spinner {
  animation: pull-refresh-spin 0.6s linear infinite;
  display: inline-block;
}
.pull-refresh__text {
  font-size: 24rpx;
  color: #999;
}
@keyframes pull-refresh-spin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}

@media (prefers-color-scheme: dark) {
  .pull-refresh__icon { color: #818cf8; }
  .pull-refresh__text { color: #888; }
}
</style>
