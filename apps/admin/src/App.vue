<template>
  <el-config-provider :locale="elementLocale" :namespace="namespace">
    <ErrorBoundary
      :title="t('admin.v2.errorBoundary.title')"
      :fallback-message="t('admin.v2.errorBoundary.message')"
      :retry-label="t('admin.v2.errorBoundary.retry')"
    >
      <router-view />
    </ErrorBoundary>
  </el-config-provider>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
// PM-UX: 全局 ErrorBoundary 组件
import { ErrorBoundary } from '@feige/ui'
// P2: 使用 Store 统一管理暗色模式状态
import { useAppStore } from '@/stores'
// M6: 全局网络断连提示（原 setupNetworkMonitor 为零调用死代码，现接线到根组件）
import { setupNetworkMonitor } from '@/utils/frontend-helpers'
// Element Plus 语言包：只静态引入默认 zh-CN，其余三份改为按需动态加载。
// 此前四份语言包全部静态 import，构建链把 dayjs 的 es / 各语言 locale 一并拉进首屏
// （dist 里 es-*.js 131.5KB 且被 index.html modulepreload）。用户基本只用一种语言，
// 另三种只在切换时才需要——改成动态 import 后首屏少拉这一整块。
import zhCn from 'element-plus/es/locale/lang/zh-cn'

type ElementLocalePack = typeof zhCn

const ELEMENT_LOCALE_LOADERS: Record<string, () => Promise<{ default: ElementLocalePack }>> = {
  'zh-TW': () => import('element-plus/es/locale/lang/zh-tw'),
  'en-US': () => import('element-plus/es/locale/lang/en'),
  'ja-JP': () => import('element-plus/es/locale/lang/ja'),
}

const { locale, t } = useI18n()
const appStore = useAppStore()

// PM-UX: 根据当前语言切换 Element Plus 语言包
const elementLocale = ref<ElementLocalePack>(zhCn)
/** 代次守卫：连续切换语言时，只有最后一次的加载结果能落地（避免慢请求回写旧语言）。 */
let localeLoadSeq = 0

watch(
  locale,
  async (next) => {
    const seq = ++localeLoadSeq
    // 同步 <html lang>：无障碍朗读与浏览器翻译口径跟随界面语言，不再停在写死的 zh-CN（CG-06）。
    document.documentElement.lang = next
    const loader = ELEMENT_LOCALE_LOADERS[next]
    if (!loader) {
      elementLocale.value = zhCn
      document.documentElement.lang = 'zh-CN'
      return
    }
    try {
      const pack = await loader()
      if (seq === localeLoadSeq) elementLocale.value = pack.default
    } catch {
      // 语言包拉取失败不阻断界面：退回默认语言，EP 内部文案仍是可读的中文而非空白。
      if (seq === localeLoadSeq) {
        elementLocale.value = zhCn
        document.documentElement.lang = 'zh-CN'
      }
    }
  },
  { immediate: true },
)

// PM-UX: 暗色模式支持
const namespace = ref('el')

// P2: 暴露切换暗色模式的方法（供 layout 组件调用）
// 通过 Store 统一管理，替代原来直接操作 localStorage
;(window as unknown as { __toggleDarkMode?: () => void }).__toggleDarkMode = () => {
  appStore.toggleDarkMode()
}

let disposeNetworkMonitor: (() => void) | undefined

onMounted(() => {
  // P2: 通过 Store 初始化暗色模式，不再直接操作 localStorage
  appStore.initTheme()
  // M6: 全局断网/恢复提示（根组件注册一次，应用生命周期常驻）
  disposeNetworkMonitor = setupNetworkMonitor()
})

onBeforeUnmount(() => {
  disposeNetworkMonitor?.()
  disposeNetworkMonitor = undefined
})
</script>
