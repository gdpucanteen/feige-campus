<template>
  <el-config-provider :locale="elementLocale" :namespace="namespace">
    <ErrorBoundary>
      <router-view />
    </ErrorBoundary>
  </el-config-provider>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
// PM-UX: 全局 ErrorBoundary 组件
import { ErrorBoundary } from '@feige/ui'
// Element Plus 各语言包
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import zhTw from 'element-plus/es/locale/lang/zh-tw'
import enUs from 'element-plus/es/locale/lang/en'
import jaJp from 'element-plus/es/locale/lang/ja'

const { locale } = useI18n()

// PM-UX: 根据当前语言切换 Element Plus 语言包
const elementLocale = computed(() => {
  const map: Record<string, typeof zhCn> = {
    'zh-CN': zhCn,
    'zh-TW': zhTw,
    'en-US': enUs,
    'ja-JP': jaJp,
  }
  return map[locale.value] || zhCn
})

// PM-UX: 暗色模式支持
const namespace = ref('el')
const isDark = ref(false)

function applyDarkMode(dark: boolean) {
  isDark.value = dark
  const html = document.documentElement
  if (dark) {
    html.classList.add('dark')
  } else {
    html.classList.remove('dark')
  }
}

function initDarkMode() {
  // 从 localStorage 读取暗色模式偏好
  const stored = localStorage.getItem('admin_theme')
  if (stored === 'dark') {
    applyDarkMode(true)
  } else if (stored === 'light') {
    applyDarkMode(false)
  } else if (window.matchMedia?.('(prefers-color-scheme: dark)').matches) {
    // 跟随系统偏好
    applyDarkMode(true)
  }

  // 监听系统暗色模式变化
  window.matchMedia?.('(prefers-color-scheme: dark)').addEventListener('change', (e) => {
    if (localStorage.getItem('admin_theme') !== 'dark' && localStorage.getItem('admin_theme') !== 'light') {
      applyDarkMode(e.matches)
    }
  })
}

// 暴露切换暗色模式的方法（供 layout 组件调用）
;(window as unknown as { __toggleDarkMode?: () => void }).__toggleDarkMode = () => {
  const newDark = !isDark.value
  applyDarkMode(newDark)
  localStorage.setItem('admin_theme', newDark ? 'dark' : 'light')
}

onMounted(() => {
  initDarkMode()
})
</script>
