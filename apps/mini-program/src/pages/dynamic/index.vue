<template>
  <view
    class="dynamic-page"
    :style="pageThemeStyle"
  >
    <CustomNavBar :title="navTitle || pageName || t('加载中...')" show-back />
    <view v-if="loading" class="dynamic-skeleton">
      <Skeleton :loading="true" type="post-list" :count="3" />
    </view>
    <view v-else-if="loadError" class="dynamic-error">
      <text style="font-size: 80rpx">😵</text>
      <text class="dynamic-error__text">{{ t('页面加载失败') }}</text>
      <text class="dynamic-error__retry" @tap="loadPage">{{ t('点击重试') }}</text>
    </view>

    <template v-else-if="visibleBlocks.length > 0">
      <view
        v-for="block in visibleBlocks"
        :key="block.id"
        class="dynamic-block"
        :style="getWrapperStyle(block.props)"
      >
        <LayoutRenderer
          :block="block"
          :post-list="getPostList(block.id)"
          :active-tabs="activeTabs"
          :countdown-map="countdownMap"
          @tab-change="onTabChange"
        />
      </view>
    </template>

    <!-- 空状态 -->
    <view v-else-if="!loading" class="dynamic-empty">
      <text style="font-size: 80rpx">📄</text>
      <text style="font-size: 28rpx; color: #999; margin-top: 16rpx">{{ t('页面内容为空') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onUnmounted } from 'vue'
import { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { pageBuilderApi, contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { parsePageSchema, type BlockData } from '@feige/page-renderer-schema'
import type { ContentVO } from '@feige/shared-types'
import { useI18n } from 'vue-i18n'
import { getWrapperStyle, clearParseCache } from './renderers/composables'
import LayoutRenderer from './renderers/LayoutRenderer.vue'
import { createCountdownTicker, type CountdownViewModel } from './countdown-ticker'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const loadError = ref(false)
const blocks = ref<BlockData[]>([])
const pageName = ref('')
// P0-4/E1: 页面级设置（schema.settings），旧数据无该字段时全部回退默认行为
const pageSettings = ref<{ bgColor?: string; navTitle?: string; accentColor?: string }>({})
const pageBgColor = computed(() => pageSettings.value.bgColor || '')
const navTitle = computed(() => pageSettings.value.navTitle || '')
// V58 DIY: 页面主题色 → 覆盖页面根节点 --accent 系列变量，token 化渲染器全局跟随
const pageAccentColor = computed(() => pageSettings.value.accentColor || '')
/** hex → "r, g, b" 通道串（用于 rgba 组合），非法输入返回空串 */
const hexToRgbChannels = (hex: string): string => {
  const m = /^#?([0-9a-fA-F]{6})$/.exec(hex.trim())
  if (!m) return ''
  const n = parseInt(m[1], 16)
  return `${(n >> 16) & 255}, ${(n >> 8) & 255}, ${n & 255}`
}
const pageThemeStyle = computed(() => {
  const style: Record<string, string> = {}
  if (pageBgColor.value) style.background = pageBgColor.value
  if (pageAccentColor.value) {
    const c = pageAccentColor.value
    style['--accent'] = c
    // 派生亮/暗变体与透明通道 — 不支持 color-mix 的渲染器忽略，回退全局默认
    style['--accent-light'] = `color-mix(in srgb, ${c}, white 30%)`
    style['--accent-dark'] = `color-mix(in srgb, ${c}, black 15%)`
    const rgb = hexToRgbChannels(c)
    if (rgb) {
      style['--accent-rgb'] = rgb
      style['--accent-bg'] = `rgba(${rgb}, 0.08)`
      style['--accent-soft'] = `rgba(${rgb}, 0.10)`
    }
  }
  return Object.keys(style).length > 0 ? style : undefined
})
const activeTabs = reactive<Record<string, number>>({})
const postListMap = reactive<Record<string, ContentVO[]>>({})
const countdownMap = reactive<Record<string, CountdownViewModel>>({})

const visibleBlocks = computed(() => blocks.value.filter(b => !b.props?._hidden))
const getPostList = (blockId: string) => postListMap[blockId] || []
const onTabChange = (blockId: string, tabIndex: number) => { activeTabs[blockId] = tabIndex }

const pageKey = ref('home')
const postRequestCache = new Map<string, Promise<ContentVO[]>>()
const countdownTicker = createCountdownTicker(
  () => blocks.value
    .filter(block => block.type === 'countdown' && Boolean(block.props.endTime))
    .map(block => ({ id: block.id, endTime: block.props.endTime as string | number })),
  (id, value) => { countdownMap[id] = value },
  undefined,
  t('已结束'),
)

// 修复: 请求 ID 追踪，防止快速切换页面时旧请求覆盖新数据
let loadRequestId = 0

useLoad((options) => {
  pageKey.value = options?.key || 'home'
  loadPage()
})

const loadPage = async () => {
  // 修复P7: loadPage 前先清除旧定时器，防止重复调用时定时器堆积
  countdownTicker.stop()
  clearParseCache()
  postRequestCache.clear()
  Object.keys(postListMap).forEach(key => delete postListMap[key])
  Object.keys(countdownMap).forEach(key => delete countdownMap[key])
  Object.keys(activeTabs).forEach(key => delete activeTabs[key])
  pageSettings.value = {}
  // 修复: 获取唯一请求 ID，用于竞态条件防护
  const currentRequestId = ++loadRequestId
  loading.value = true
  loadError.value = false
  try {
    const res = await pageBuilderApi.getPublished(pageKey.value) as { pageName?: string; schema?: string }
    // 修复: 如果已有新请求发出，放弃当前结果
    if (currentRequestId !== loadRequestId) return
    pageName.value = res.pageName || t('页面')
    const parsed = parsePageSchema(res.schema || '[]')
    if (!parsed.ok) {
      blocks.value = []
      loadError.value = true
      return
    }
    blocks.value = parsed.schema!.blocks
    pageSettings.value = parsed.schema!.settings ? { ...parsed.schema!.settings } : {}

    // MP-DYNAMIC-01修复: 将串行加载改为 Promise.all 并行加载，减少白屏时间
    const postListBlocks = blocks.value.filter(b => b.type === 'post-list')
    await Promise.all(postListBlocks.map(async (block) => {
      let requestKey = ''
      try {
        const params: Record<string, string | number | boolean | undefined> = {
          page: 1,
          pageSize: block.props.pageSize || 10,
          schoolId: auth.schoolId,
        }
        if (block.props.sortType === 'hot') params.requestType = 'hot'
        if (block.props.plateId) params.plateId = block.props.plateId
        requestKey = JSON.stringify(params)
        let request = postRequestCache.get(requestKey)
        if (!request) {
          request = contentApi.getHome(params).then(result => result.list || [])
          postRequestCache.set(requestKey, request)
        }
        const list = await request
        // 修复: 检查请求是否已过期
        if (currentRequestId !== loadRequestId) return
        postListMap[block.id] = list
      } catch {
        if (requestKey) postRequestCache.delete(requestKey)
        if (currentRequestId !== loadRequestId) return
        postListMap[block.id] = []
      }
    }))

    // 修复: 最终检查请求是否已过期
    if (currentRequestId !== loadRequestId) return

    // 初始化标签页状态和倒计时
    blocks.value.forEach(block => {
      if (block.type === 'tabs') activeTabs[block.id] = 0
    })
    countdownTicker.start()
  } catch {
    if (currentRequestId !== loadRequestId) return
    loadError.value = true
  } finally {
    // 修复: 仅当当前请求是最新请求时才更新 loading 状态
    if (currentRequestId === loadRequestId) {
      loading.value = false
    }
  }
}

onUnmounted(() => {
  countdownTicker.stop()
})
</script>

<style lang="scss">
.dynamic-page { min-height: 100vh; background: var(--bg-primary); }
.dynamic-skeleton { padding: 16rpx; }
.dynamic-error { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; gap: 16rpx; }
.dynamic-error__text { font-size: 28rpx; color: var(--text-tertiary); }
.dynamic-error__retry { font-size: 28rpx; color: var(--accent); padding: 16rpx 48rpx; border: 2rpx solid var(--accent); border-radius: 32rpx; }
.dynamic-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; }
.dynamic-block { position: relative; }
.notice-scroll {
  display: inline-block;
  white-space: nowrap;
  animation: scroll-left linear infinite;
}
@keyframes scroll-left {
  from { transform: translateX(100%); }
  to { transform: translateX(-100%); }
}

@media (prefers-color-scheme: dark) {
  .dynamic-page { background: #121212; }
  .dynamic-error__text { color: #888; }
  .dynamic-error__retry { color: #818cf8; border-color: #818cf8; }
}
</style>
