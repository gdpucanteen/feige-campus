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
  </view>

  <view v-else class="lowcode-node__fallback" :data-node-id="nodeId" :data-reason="view.status">
    <text>{{ fallbackMessage }}</text>
  </view>
</template>

<script setup lang="ts">
/**
 * 低代码节点分发器（阶段二）。
 *
 * - 组件映射是显式 v-if 链，不是动态组件名（红线：任意动态组件名称禁止）；
 * - 未登记/版本不兼容/props 非法/未实现 → 受控 fallback + render-issue 上报；
 * - 事件只转发白名单事件（manifest.eventSchema ∩ node.events）；
 * - button 的按压由组件自身处理（@tap.stop 防止 root 重复触发）。
 */
import { computed, watch } from 'vue'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { computeNodeView } from './node-view'
import type { LowcodeThemeTokens } from './tokens'
import LowcodeText from './components/LowcodeText.vue'
import LowcodeImage from './components/LowcodeImage.vue'
import LowcodeIcon from './components/LowcodeIcon.vue'
import LowcodeBadge from './components/LowcodeBadge.vue'
import LowcodeButton from './components/LowcodeButton.vue'
import LowcodeDivider from './components/LowcodeDivider.vue'
import LowcodeSpacer from './components/LowcodeSpacer.vue'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

const props = defineProps<{
  node: LowcodeComponentNode
  theme?: LowcodeThemeTokens
  resolveAsset?: (assetId: string) => string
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
  return events.find((e) => e.event === 'tap')?.actionId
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

// 失败必须可见且上报：结构性问题与主题 token 缺失在出现时立即上报，不等交互。
watch(
  () => [view.value.status, view.value.styleIssues.join('|')] as const,
  ([status, styleJoined], previous) => {
    if (previous !== undefined && status === previous[0] && styleJoined === previous[1]) return
    if (status !== 'ok') {
      emit('render-issue', { nodeId: nodeId.value, kind: status, message: fallbackMessage.value })
    }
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
function assetProp(): { assetId: string; alt?: string } | undefined {
  const value = propOf('asset')
  if (value && typeof value === 'object' && typeof (value as { assetId?: unknown }).assetId === 'string') {
    const record = value as { assetId: string; alt?: string }
    return { assetId: record.assetId, alt: record.alt }
  }
  return undefined
}

function fire(actionId: string | undefined, event: 'tap' | 'long-press'): void {
  if (!actionId) return
  if (!view.value.manifest?.eventSchema.some((e) => e.event === event)) return
  emit('action', { nodeId: nodeId.value, actionId, event })
}

function onRootTap(): void {
  fire(view.value.rootTapActionId, 'tap')
}
function onRootLongPress(): void {
  fire(view.value.rootLongPressActionId, 'long-press')
}
function onButtonPress(actionId: string): void {
  fire(actionId, 'tap')
}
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
  font-size: 24rpx;
}
</style>
