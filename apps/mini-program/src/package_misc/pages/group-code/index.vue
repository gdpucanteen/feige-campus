<template>
  <view class="group-code-page">
    <CustomNavBar :title="t('社群二维码')" show-back />

    <view v-if="loading" class="group-code-page__loading">{{ t('加载中...') }}</view>
    <view v-else-if="qrCodeList.length === 0" class="group-code-page__empty">{{ t('暂无社群二维码') }}</view>
    <view v-else class="group-code-page__content">
      <view v-for="(item, i) in qrCodeList" :key="i" class="group-code-page__card">
        <text class="group-code-page__title">{{ item.name || t('社群二维码') }}</text>
        <image
          class="group-code-page__img"
          :src="item.url"
          mode="widthFix"
          :show-menu-by-longpress="true"
          @tap="previewImage(item.url)"
        />
        <text class="group-code-page__tip">{{ t('长按图片可保存到相册') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { request } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const qrCodeList = ref<Record<string, string>[]>([])

useLoad(async () => {
  await loadQRCode()
})

const loadQRCode = async () => {
  loading.value = true
  try {
    // BUG-21修复: 改调 GET /v1/common/config/{configKey}（返回的 data 即 configValue 字符串）
    const res = await request<string>({ url: '/v1/common/config/QRCodeConfig', params: { schoolId: auth.schoolId } })
    const config = typeof res === 'string' ? JSON.parse(res) : res
    qrCodeList.value = (config?.data || []) as Record<string, string>[]
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const previewImage = (url: string) => {
  Taro.previewImage({ urls: [url] })
}
</script>

<style lang="scss">
.group-code-page { min-height: 100vh; background: var(--bg-primary); }
.group-code-page__loading, .group-code-page__empty { text-align: center; padding: 120rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
.group-code-page__content { padding: 24rpx; }
.group-code-page__card { background: var(--bg-card); border-radius: 24rpx; padding: 32rpx; margin-bottom: 24rpx; text-align: center; }
.group-code-page__title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); display: block; margin-bottom: 24rpx; }
.group-code-page__img { width: 80%; border-radius: 16rpx; }
.group-code-page__tip { font-size: var(--fs-24); color: var(--text-tertiary); display: block; margin-top: 16rpx; }
</style>
