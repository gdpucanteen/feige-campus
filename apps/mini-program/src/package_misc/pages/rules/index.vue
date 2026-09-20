<template>
  <view class="rules-page">
    <CustomNavBar :title="title" show-back />

    <view v-if="loading" class="rules-page__loading">{{ t('加载中...') }}</view>

    <view v-else-if="type === 1" class="rules-page__content">
      <rich-text class="rules-page__rich-text" :nodes="content" />
    </view>

    <view v-else-if="type === 2" class="rules-page__webview">
      <web-view :src="url" />
    </view>

    <view v-else class="rules-page__content">
      <text class="rules-page__default-text">{{ t('暂无内容') }}</text>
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
    // BUG-21修复: 改调 GET /v1/common/config/{configKey}（返回的 data 即 configValue 字符串）
    const res = await request<string>({ url: '/v1/common/config/textPageList', params: { schoolId: auth.schoolId } })
    const config = typeof res === 'string' ? JSON.parse(res) : res
    type TextPage = { index?: number; content?: string; url?: string; type?: number; contentName?: string }
    const textPages: TextPage[] = config?.data || []
    const page = index ? textPages.find((p) => p.index === Number(index)) : textPages[0]
    if (page) {
      content.value = page.content || ''
      url.value = page.url || ''
      type.value = page.type || 1
      title.value = page.contentName || t('规则说明')
    }
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}
</script>

<style lang="scss">
.rules-page { min-height: 100vh; background: var(--bg-card); }
.rules-page__loading { text-align: center; padding: 120rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
.rules-page__content { padding: 32rpx; }
.rules-page__rich-text { font-size: var(--fs-28); color: var(--text-primary); line-height: 1.8; }
.rules-page__default-text { display: block; text-align: center; padding: 120rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
</style>
