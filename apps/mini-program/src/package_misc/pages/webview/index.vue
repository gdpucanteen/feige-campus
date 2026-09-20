<template>
  <view class="webview-page">
    <web-view v-if="url && isAllowed" :src="url" />
    <view v-else class="webview-page__error">
      <view class="medal medal--warning"><view class="fi fi--xl fi-alert" /></view>
      <text class="webview-page__error-text">{{ t('不安全的链接，无法打开') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useLoad } from '@tarojs/taro'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const url = ref('')
const isAllowed = ref(false)

// D26修复: 域名白名单，防止任意URL加载
const ALLOWED_DOMAINS = [
  'feige-campus.com',
  'feige.cn',
  'mp.weixin.qq.com',
  'open.weixin.qq.com',
  'support.weixin.qq.com',
]

useLoad((options) => {
  if (options?.url) {
    // D27修复: decodeURIComponent 加 try-catch
    let decodedUrl = ''
    try {
      decodedUrl = decodeURIComponent(options.url)
    } catch (e) {
      console.warn('URL解码失败', e)
      return
    }

    // D26修复: 检查域名是否在白名单中
    try {
      const parsed = new URL(decodedUrl)
      const hostname = parsed.hostname
      isAllowed.value = ALLOWED_DOMAINS.some(domain =>
        hostname === domain || hostname.endsWith('.' + domain)
      )
      if (isAllowed.value) {
        url.value = decodedUrl
      } else {
        console.warn('域名不在白名单中:', hostname)
      }
    } catch {
      // 非标准URL格式，可能是内部路径
      // 允许以 / 开头的内部路径
      if (decodedUrl.startsWith('/')) {
        url.value = decodedUrl
        isAllowed.value = true
      } else {
        console.warn('无效的URL格式:', decodedUrl)
      }
    }
  }
})
</script>

<style lang="scss">
.webview-page {
  width: 100%;
  height: 100vh;

  &__error {
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    height: 100vh;
    gap: 16rpx;
  }

  &__error-text {
    font-size: var(--fs-28);
    color: var(--text-tertiary);
  }
}
</style>
