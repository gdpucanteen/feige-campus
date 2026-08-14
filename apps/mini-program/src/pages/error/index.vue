<template>
  <view class="error-page">
    <view class="error-page__illustration">
      <text class="error-page__code">{{ errorCode }}</text>
    </view>
    <text class="error-page__title">{{ errorTitle }}</text>
    <text class="error-page__desc">{{ errorDesc }}</text>
    <view class="error-page__actions">
      <button class="error-page__btn error-page__btn--primary" @tap="handleRetry">{{ t('重试') }}</button>
      <button class="error-page__btn error-page__btn--secondary" @tap="goHome">{{ t('返回首页') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const errorCode = ref('404')

useLoad((options) => {
  if (options?.code) errorCode.value = options.code
})

const errorTitle = computed(() => {
  const titles: Record<string, string> = {
    '404': t('页面不存在'),
    '500': t('服务器开小差了'),
    '403': t('没有权限'),
    'network': t('网络连接失败'),
  }
  return titles[errorCode.value] || t('出错了')
})

const errorDesc = computed(() => {
  const descs: Record<string, string> = {
    '404': t('您访问的页面可能已被删除或暂时不可用'),
    '500': t('服务器遇到了一些问题，请稍后重试'),
    '403': t('您没有权限访问此页面'),
    'network': t('请检查网络连接后重试'),
  }
  return descs[errorCode.value] || t('请稍后重试')
})

const handleRetry = () => {
  Taro.redirectTo({ url: '/pages/index/index' })
}

const goHome = () => {
  Taro.switchTab({ url: '/pages/index/index' })
}
</script>

<style lang="scss">
.error-page {
  min-height: 100vh; background: #f5f5f5;
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  padding: 0 48rpx;

  &__illustration {
    width: 200rpx; height: 200rpx;
    display: flex; align-items: center; justify-content: center;
    border-radius: 50%; background: linear-gradient(135deg, #eef2ff, #e0e7ff);
    margin-bottom: 48rpx;
  }

  &__code {
    font-size: 64rpx; font-weight: 700; color: #4f46e5;
  }

  &__title {
    font-size: 36rpx; font-weight: 600; color: #333; margin-bottom: 16rpx;
  }

  &__desc {
    font-size: 26rpx; color: #999; text-align: center; line-height: 1.6; margin-bottom: 48rpx;
  }

  &__actions {
    display: flex; gap: 24rpx;
  }

  &__btn {
    height: 80rpx; line-height: 80rpx; padding: 0 48rpx;
    font-size: 28rpx; border-radius: 40rpx; border: none;

    &--primary {
      background: #4f46e5; color: #fff;
    }

    &--secondary {
      background: #fff; color: #666; border: 2rpx solid #e5e7eb;
    }
  }
}
</style>
