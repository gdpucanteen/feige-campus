<template>
  <view
    class="dynamic-page"
    :style="pageBgColor ? { background: pageBgColor } : undefined"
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
import { useI18n } from 'vue-i18n'
import { getWrapperStyle, clearParseCache } from './renderers/composables'
import LayoutRenderer from './renderers/LayoutRenderer.vue'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const loadError = ref(false)
const blocks = ref<BlockData[]>([])
const pageName = ref('')
// P0-4/E1: 页面级设置（schema.settings），旧数据无该字段时全部回退默认行为
const pageSettings = ref<{ bgColor?: string; navTitle?: string }>({})
const pageBgColor = computed(() => pageSettings.value.bgColor || '')
const navTitle = computed(() => pageSettings.value.navTitle || '')
const activeTabs = reactive<Record<string, number>>({})
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const postListMap = reactive<Record<string, any[]>>({})
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const countdownMap = reactive<Record<string, any>>({})

const visibleBlocks = computed(() => blocks.value.filter(b => !b.props?._hidden))
const getPostList = (blockId: string) => postListMap[blockId] || []
const onTabChange = (blockId: string, tabIndex: number) => { activeTabs[blockId] = tabIndex }

const countdownTimers: ReturnType<typeof setInterval>[] = []
const pageKey = ref('home')
const postRequestCache = new Map<string, Promise<unknown[]>>()

// 修复: 请求 ID 追踪，防止快速切换页面时旧请求覆盖新数据
let loadRequestId = 0

useLoad((options) => {
  pageKey.value = options?.key || 'home'
  loadPage()
})

const loadPage = async () => {
  // 修复P7: loadPage 前先清除旧定时器，防止重复调用时定时器堆积
  countdownTimers.forEach(timer => clearInterval(timer))
  countdownTimers.length = 0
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
      if (block.type === 'countdown' && block.props.endTime) startCountdown(block)
    })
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

const startCountdown = (block: BlockData) => {
  const update = () => {
    const end = new Date(block.props.endTime).getTime()
    const now = Date.now()
    const diff = end - now
    if (diff <= 0) {
      countdownMap[block.id] = { days: '00', hours: '00', minutes: '00', seconds: '00', text: t('已结束') }
      return
    }
    const d = Math.floor(diff / 86400000)
    const h = Math.floor((diff % 86400000) / 3600000)
    const m = Math.floor((diff % 3600000) / 60000)
    const s = Math.floor((diff % 60000) / 1000)
    countdownMap[block.id] = {
      days: String(d).padStart(2, '0'),
      hours: String(h).padStart(2, '0'),
      minutes: String(m).padStart(2, '0'),
      seconds: String(s).padStart(2, '0'),
      text: (d > 0 ? d + t('天') + ' ' : '') + String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0') + ':' + String(s).padStart(2, '0'),
    }
  }
  update()
  const timer = setInterval(update, 1000)
  countdownTimers.push(timer)
}

onUnmounted(() => {
  countdownTimers.forEach(timer => clearInterval(timer))
})
</script>

<style lang="scss">
.dynamic-page { min-height: 100vh; background: #f5f5f5; }
.dynamic-skeleton { padding: 16rpx; }
.dynamic-error { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; gap: 16rpx; }
.dynamic-error__text { font-size: 28rpx; color: #999; }
.dynamic-error__retry { font-size: 28rpx; color: #4f46e5; padding: 16rpx 48rpx; border: 2rpx solid #4f46e5; border-radius: 32rpx; }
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
