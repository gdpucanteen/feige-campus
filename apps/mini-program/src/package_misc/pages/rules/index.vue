<template>
  <view class="rules-page">
    <CustomNavBar :title="title" show-back />

    <view v-if="loading" class="rules-page__loading">加载中...</view>

    <view v-else-if="type === 1" class="rules-page__content">
      <rich-text class="rules-page__rich-text" :nodes="content" />
    </view>

    <view v-else-if="type === 2" class="rules-page__webview">
      <web-view :src="url" />
    </view>

    <view v-else class="rules-page__content">
      <text class="rules-page__default-text">暂无内容</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { commonApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const loading = ref(true)
const title = ref('规则说明')
const content = ref('')
const url = ref('')
const type = ref(0)

useLoad(async (options) => {
  const index = options?.index
  await loadTextPage(index)
  Taro.setNavigationBarTitle({ title: title.value })
})

const loadTextPage = async (index?: string) => {
  loading.value = true
  try {
    const res: any = await commonApi.getConfig(auth.schoolId, 'textPageList')
    if (res?.configJson) {
      const config = JSON.parse(res.configJson)
      const textPages = config.data || []
      const page = index ? textPages.find((p: any) => p.index === Number(index)) : textPages[0]
      if (page) {
        content.value = page.content || ''
        url.value = page.url || ''
        type.value = page.type || 1
        title.value = page.contentName || '规则说明'
      }
    }
  } catch (e: any) {
    Taro.showToast({ title: e?.message || '加载失败', icon: 'none' })
  } finally {
    loading.value = false
  }
}
</script>

<style lang="scss">
.rules-page { min-height: 100vh; background: #fff; }
.rules-page__loading { text-align: center; padding: 120rpx; color: #999; font-size: 28rpx; }
.rules-page__content { padding: 32rpx; }
.rules-page__rich-text { font-size: 28rpx; color: #333; line-height: 1.8; }
.rules-page__default-text { display: block; text-align: center; padding: 120rpx; color: #999; font-size: 28rpx; }
</style>
