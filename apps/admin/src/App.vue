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
// P2: 使用 Store 统一管理暗色模式状态
import { useAppStore } from '@/stores'
// M6: 全局网络断连提示（原 setupNetworkMonitor 为零调用死代码，现接线到根组件）
import { setupNetworkMonitor } from '@/utils/frontend-helpers'
// Element Plus 各语言包
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import zhTw from 'element-plus/es/locale/lang/zh-tw'
import enUs from 'element-plus/es/locale/lang/en'
import jaJp from 'element-plus/es/locale/lang/ja'

const { locale } = useI18n()
const appStore = useAppStore()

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

// P2: 暴露切换暗色模式的方法（供 layout 组件调用）
// 通过 Store 统一管理，替代原来直接操作 localStorage
;(window as unknown as { __toggleDarkMode?: () => void }).__toggleDarkMode = () => {
  appStore.toggleDarkMode()
}

onMounted(() => {
  // P2: 通过 Store 初始化暗色模式，不再直接操作 localStorage
  appStore.initTheme()
  // M6: 全局断网/恢复提示（根组件注册一次，应用生命周期常驻）
  setupNetworkMonitor()
})
</script>
