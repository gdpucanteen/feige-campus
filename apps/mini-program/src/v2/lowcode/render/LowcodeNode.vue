<template>
  <view
    v-if="view.status === 'ok'"
    class="lowcode-node"
    :style="view.style"
    :aria-role="ariaRole"
    @tap="onRootTap"
    @longpress="onRootLongPress"
  >
    <lowcode-text
      v-if="type === 'text'"
      :content="strProp('content')"
      :lines="numProp('lines')"
      :ellipsis="boolProp('ellipsis')"
    />
    <lowcode-rich-text
      v-else-if="type === 'rich-text'"
      :markdown="richTextMarkdown"
    />
    <lowcode-image
      v-else-if="type === 'image'"
      :asset="assetProp()"
      :fit="strProp('fit') || 'cover'"
      :lazy="boolProp('lazy')"
      :resolve-asset="resolveAsset"
      @asset-failed="reportAssetFailed"
    />
    <lowcode-icon
      v-else-if="type === 'icon'"
      :icon-key="strProp('iconKey')"
      :size="numProp('size') || 32"
    />
    <lowcode-badge
      v-else-if="type === 'badge'"
      :text="strProp('text')"
      :tone="strProp('tone') || 'neutral'"
    />
    <lowcode-button
      v-else-if="type === 'button'"
      :label="strProp('label')"
      :size="strProp('size') || 'medium'"
      :tone="strProp('tone') || 'primary'"
      :disabled="boolProp('disabled')"
      :action-id="buttonActionId"
      @press="onButtonPress"
    />
    <lowcode-divider v-else-if="type === 'divider'" :orientation="strProp('orientation') || 'horizontal'" />
    <lowcode-spacer v-else-if="type === 'spacer'" />
    <view v-else-if="type === 'container'" class="lowcode-layout lowcode-layout--container" />
    <view v-else-if="type === 'stack'" class="lowcode-layout lowcode-layout--stack"><text>纵向堆叠</text></view>
    <view v-else-if="type === 'row'" class="lowcode-layout lowcode-layout--row"><text>横向排列</text></view>
    <view v-else-if="type === 'grid'" class="lowcode-layout lowcode-layout--grid"><text>{{ numProp('columns') || 1 }} 列网格</text></view>
    <view v-else-if="type === 'card'" class="lowcode-layout lowcode-layout--card">
      <text v-if="strProp('headerTitle')" class="lowcode-layout__title">{{ strProp('headerTitle') }}</text>
      <text v-else>卡片</text>
    </view>
    <view v-else-if="type === 'tabs'" class="lowcode-tabs">
      <text v-for="item in tabItems" :key="String(item.key)" class="lowcode-tabs__item">{{ String(item.label ?? item.key ?? '') }}</text>
    </view>
    <view v-else-if="type === 'collapse'" class="lowcode-collapse">
      <text class="lowcode-collapse__title">{{ strProp('title') }}</text>
      <text v-if="boolProp('defaultOpen')" class="lowcode-collapse__state">已展开</text>
    </view>
    <lowcode-swiper-banner
      v-else-if="type === 'swiper-banner'"
      :autoplay="boolProp('autoplay')"
      :interval-ms="numProp('intervalMs')"
      :height="numProp('height')"
      :slides="swiperSlides"
      :resolve-asset="resolveAsset"
      @asset-failed="reportAssetFailed"
    />
    <lowcode-data-list
      v-else-if="type === 'data-list'"
      :item-layout="dataListLayout"
      :show-divider="boolProp('showDivider')"
      :items="dataListItems"
    />
    <lowcode-data-card
      v-else-if="type === 'data-card'"
      :padded="boolProp('padded')"
      :data="dataCardData"
    />
    <view v-else-if="type === 'empty-state'" class="lowcode-state lowcode-state--empty">
      <text class="lowcode-state__title">{{ strProp('title') }}</text>
      <text v-if="strProp('description')" class="lowcode-state__description">{{ strProp('description') }}</text>
    </view>
    <view v-else-if="type === 'loading-state'" class="lowcode-state lowcode-state--loading"><text>{{ strProp('text') || '加载中…' }}</text></view>
    <view v-else-if="type === 'error-state'" class="lowcode-state lowcode-state--error">
      <text>{{ strProp('title') }}</text><text v-if="boolProp('retryable')">点击重试</text>
    </view>
    <view v-else-if="type === 'load-more'" class="lowcode-load-more"><text>{{ strProp('state') === 'exhausted' ? (strProp('exhaustedText') || '没有更多了') : (strProp('text') || '加载更多') }}</text></view>
    <view v-else-if="type === 'activity-entry'" class="lowcode-business-entry">
      <lowcode-image v-if="strProp('coverAssetId')" :asset="{ assetId: strProp('coverAssetId') }" fit="cover" :resolve-asset="resolveAsset" @asset-failed="reportAssetFailed" />
      <text class="lowcode-business-entry__title">{{ strProp('title') || '活动入口' }}</text>
    </view>
    <lowcode-activity-countdown
      v-else-if="type === 'activity-countdown'"
      :ends-at="strProp('endsAt')"
      :prefix-text="strProp('prefixText')"
    />
    <lowcode-controlled-entry
      v-else-if="type === 'login-gate'"
      variant="login"
      label="请先登录"
      :hint="strProp('hint')"
    />
    <lowcode-controlled-entry
      v-else-if="type === 'signup-entry'"
      variant="signup"
      :label="strProp('label')"
    />
    <lowcode-product-info
      v-else-if="type === 'product-info'"
      :title="strProp('title')"
      :selling-points="stringArrayProp('sellingPoints')"
      :show-selling-points="boolProp('showSellingPoints')"
      :title-lines="numProp('titleLines')"
    />
    <lowcode-product-gallery
      v-else-if="type === 'product-gallery'"
      :images="assetArrayProp('images')"
      :show-thumbs="boolProp('showThumbs')"
      :autoplay="boolProp('autoplay')"
      :resolve-asset="resolveAsset"
      @asset-failed="reportAssetFailed"
    />
    <lowcode-controlled-entry
      v-else-if="type === 'product-purchase-entry'"
      variant="purchase"
      :label="strProp('label')"
    />
    <view v-else-if="type === 'native-order-status'" class="lowcode-order-status">
      <text class="lowcode-order-status__label">{{ strProp('statusLabel') || '订单状态' }}</text>
      <text v-for="(item, index) in orderTimeline" :key="String(item.id ?? index)" class="lowcode-order-status__item">{{ String(item.label ?? item.status ?? '') }}</text>
    </view>
  </view>

  <view v-else class="lowcode-node__fallback" :data-node-id="nodeId" :data-reason="view.status">
    <text>{{ fallbackMessage }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed, watch } from 'vue'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { computeNodeView } from './node-view'
import type { LowcodeThemeTokens } from './tokens'
import LowcodeText from './components/LowcodeText.vue'
import LowcodeRichText from './components/LowcodeRichText.vue'
import LowcodeImage from './components/LowcodeImage.vue'
import LowcodeIcon from './components/LowcodeIcon.vue'
import LowcodeBadge from './components/LowcodeBadge.vue'
import LowcodeButton from './components/LowcodeButton.vue'
import LowcodeDivider from './components/LowcodeDivider.vue'
import LowcodeSpacer from './components/LowcodeSpacer.vue'
import LowcodeSwiperBanner from './components/LowcodeSwiperBanner.vue'
import LowcodeDataList from './components/LowcodeDataList.vue'
import LowcodeDataCard from './components/LowcodeDataCard.vue'
import LowcodeActivityCountdown from './components/LowcodeActivityCountdown.vue'
import LowcodeControlledEntry from './components/LowcodeControlledEntry.vue'
import LowcodeProductInfo from './components/LowcodeProductInfo.vue'
import LowcodeProductGallery from './components/LowcodeProductGallery.vue'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']
type Asset = { assetId: string; alt?: string }
type DataItem = Record<string, unknown>

const props = defineProps<{
  node: LowcodeComponentNode
  theme?: LowcodeThemeTokens
  resolveAsset?: (assetId: string) => string | Promise<string>
}>()

const emit = defineEmits<{
  (e: 'action', payload: { nodeId: string; actionId: string; event: 'tap' | 'long-press' }): void
  (e: 'render-issue', payload: { nodeId: string; kind: string; message: string }): void
}>()

const type = computed(() => String(props.node.componentType))
const nodeId = computed(() => String(props.node.id))
const view = computed(() => computeNodeView(props.node, props.theme))
const buttonActionId = computed(() => {
  const events = (props.node.events ?? []) as readonly { event: string; actionId: string }[]
  return events.find((event) => event.event === 'tap')?.actionId
})

const FALLBACK_BY_STATUS: Record<string, string> = {
  'unknown-type': '暂不支持的组件',
  'version-incompatible': '组件版本不受支持，请更新客户端',
  'invalid-props': '组件配置不合法',
  'not-implemented': '该组件在此版本暂未开放',
  'page-safe-fallback': '页面暂时无法加载',
}

const fallbackMessage = computed(() => {
  if (view.value.manifest?.fallback?.mode === 'message' && view.value.manifest.fallback.message) {
    return view.value.manifest.fallback.message
  }
  return FALLBACK_BY_STATUS[view.value.status] ?? '组件暂时无法显示'
})

watch(
  () => [view.value.status, view.value.styleIssues.join('|')] as const,
  ([status, styleJoined], previous) => {
    if (previous !== undefined && status === previous[0] && styleJoined === previous[1]) return
    if (status !== 'ok') emit('render-issue', { nodeId: nodeId.value, kind: status, message: fallbackMessage.value })
    if (styleJoined !== '') {
      for (const message of styleJoined.split('|')) {
        emit('render-issue', { nodeId: nodeId.value, kind: 'style-token', message })
      }
    }
  },
  { immediate: true },
)

defineExpose({ view })

const ariaRole = computed(() => (view.value.rootTapActionId ? 'button' : undefined))

function propOf(key: string): unknown {
  const record = props.node.props as Record<string, unknown> | undefined
  return record?.[key]
}
function strProp(key: string): string {
  const value = propOf(key)
  return typeof value === 'string' ? value : ''
}
function numProp(key: string): number | undefined {
  const value = propOf(key)
  return typeof value === 'number' ? value : undefined
}
function boolProp(key: string): boolean {
  return propOf(key) === true
}
function arrayProp(key: string): unknown[] {
  const value = propOf(key)
  return Array.isArray(value) ? value : []
}
function stringArrayProp(key: string): string[] {
  return arrayProp(key).filter((value): value is string => typeof value === 'string')
}
function assetArrayProp(key: string): Asset[] {
  return arrayProp(key).filter((value): value is Asset => Boolean(value && typeof value === 'object' && typeof (value as Asset).assetId === 'string'))
}
function assetProp(): Asset | undefined {
  const value = propOf('asset')
  return value && typeof value === 'object' && typeof (value as Asset).assetId === 'string'
    ? { assetId: (value as Asset).assetId, alt: (value as Asset).alt }
    : undefined
}

const richTextMarkdown = computed(() => strProp('markdown'))
const swiperSlides = computed(() => assetArrayProp('slides'))
const dataListLayout = computed<'plain' | 'card'>(() => strProp('itemLayout') === 'card' ? 'card' : 'plain')
const dataListItems = computed<DataItem[]>(() => arrayProp('items').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
const tabItems = computed<DataItem[]>(() => arrayProp('items').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
const orderTimeline = computed<DataItem[]>(() => arrayProp('timeline').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
const dataCardData = computed<DataItem>(() => {
  const value = propOf('data')
  return value && typeof value === 'object' && !Array.isArray(value) ? value as DataItem : {}
})

function fire(actionId: string | undefined, event: 'tap' | 'long-press'): void {
  if (!actionId) return
  if (!view.value.manifest?.eventSchema.some((item) => item.event === event)) return
  emit('action', { nodeId: nodeId.value, actionId, event })
}
function onRootTap(): void { fire(view.value.rootTapActionId, 'tap') }
function onRootLongPress(): void { fire(view.value.rootLongPressActionId, 'long-press') }
function onButtonPress(actionId: string): void { fire(actionId, 'tap') }
function reportAssetFailed(message: string): void {
  emit('render-issue', { nodeId: nodeId.value, kind: 'asset', message })
}
</script>

<style>
.lowcode-node__fallback {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 64rpx;
  padding: 16rpx;
  border: 1rpx dashed #c0c4cc;
  border-radius: 8rpx;
  color: #909399;
  font-size: calc(24rpx * var(--feige-font-scale, 1));
}

.lowcode-layout, .lowcode-state, .lowcode-load-more, .lowcode-business-entry, .lowcode-order-status { display: flex; flex-direction: column; gap: 8rpx; padding: 20rpx; border-radius: 12rpx; background: #fff; }
.lowcode-layout--row { flex-direction: row; justify-content: space-between; }
.lowcode-layout--grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.lowcode-layout--card { box-shadow: 0 4rpx 18rpx rgba(0,0,0,.06); }
.lowcode-tabs { display: flex; gap: 24rpx; padding: 16rpx 0; }
.lowcode-tabs__item { color: #606266; }
.lowcode-tabs__item:first-child { color: #1677ff; font-weight: 600; }
.lowcode-state--empty, .lowcode-load-more { align-items: center; color: #909399; }
.lowcode-state__title, .lowcode-business-entry__title, .lowcode-order-status__label { font-weight: 600; }
.lowcode-state__description, .lowcode-order-status__item { color: #606266; }
.lowcode-state--error { color: #f56c6c; }

</style>
