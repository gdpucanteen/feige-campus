<template>
  <main
    class="lowcode-preview-v3"
    :class="{ 'is-embedded': isEmbedded, 'is-chrome-less': !editorChrome }"
    :data-editor-theme="theme"
    :style="pageStyle"
    aria-live="polite"
  >
    <header v-if="schema && !isEmbedded" class="preview-header">
      <span class="preview-eyebrow">FEIGE CAMPUS</span>
      <strong>{{ pageTitle }}</strong>
      <span class="preview-status">{{ t('mini.tpl.live-preview-v') }}{{ revision }}</span>
    </header>

    <section v-if="schema" class="preview-content">
      <div
        v-for="region in schema.regions"
        :key="region.id"
        class="preview-region"
        :data-region-id="region.id"
        :style="regionStyle(region.layout)"
        @dragover.prevent
        @drop.prevent="onRegionDrop(region.id)"
      >
        <LowcodeNode
          v-for="(node, ni) in region.nodes"
          :key="node.id"
          :node="node"
          :theme="themeTokens"
          :resolve-asset="resolveAsset"
          :editor-shell="true"
          :parent-node-id="region.id"
          :next-sibling-id="region.nodes[ni + 1] ? String(region.nodes[ni + 1].id) : null"
          :selected-id="selectedNodeId"
          @action="onAction"
          @shell-tap="(p) => onShellTap(region.id, p)"
          @shell-dragstart="(p) => onShellDragStart(p)"
          @shell-drop="(p) => onShellDrop(region.id, p)"
          @shell-resize="(p) => onShellResize(p)"
          @shell-absolute-move="(p) => onShellAbsoluteMove(p)"
        />
      </div>
    </section>

    <section v-else class="preview-empty">
      <div class="preview-empty__mark">F</div>
      <h1>{{ t('mini.editorPreview.title') }}</h1>
      <p>{{ t('mini.editorPreview.copy') }}</p>
    </section>

    <div v-if="actionMessage" class="preview-toast">{{ actionMessage }}</div>
  </main>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  createLowcodePreviewAbsoluteMoveMessage,
  createLowcodePreviewChannel,
  createLowcodePreviewInsertMessage,
  createLowcodePreviewMoveMessage,
  createLowcodePreviewResizeMessage,
  createLowcodePreviewTapMessage,
  getLowcodePreviewState,
  isLowcodePreviewArmInsertMessage,
  isLowcodePreviewSelectMessage,
  type LowcodePreviewMessageEvent,
  type LowcodePreviewTheme,
} from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { regionStyle } from '../../lowcode/render/region-style'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { resolveThemeTokens, themeCssVariables } from '../../lowcode/render/theme'
import type { LowcodeThemeTokens } from '../../lowcode/render/tokens'
import type { LowcodePageSchemaV3 } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
// P2-1 修复：H5 window 消息接收侧 origin/source 校验（BroadcastChannel 天然同源，不经过此 helper）。
import { isTrustedPreviewWindowMessage } from './preview-message-guard'

const { t } = useMiniI18n()
usePageTitle('mini.page.editorPreview')

const isH5 = typeof window !== 'undefined' && typeof document !== 'undefined'
/** ?chrome=0 关闭编辑器叠加层（选中框/拖拽/缩放手柄），用于只看发布态本身的视觉基线。 */
const editorChrome = new URLSearchParams(isH5 ? window.location.search : '').get('chrome') !== '0'
const channel = isH5 ? createLowcodePreviewChannel() : null
const schema = ref<LowcodePageSchemaV3 | null>(null)
const pageKey = ref('')
/** 预览页头标题：优先 titleI18nKey，缺词回退单语 title，再回退 pageKey。 */
const pageTitle = computed(() => {
  const meta = schema.value?.pageMeta
  if (!meta) return pageKey.value
  const key = meta.titleI18nKey
  if (key) {
    const resolved = t(key)
    if (resolved && resolved !== key) return resolved
  }
  return meta.title || pageKey.value
})
const theme = ref<LowcodePreviewTheme>('light')
const revision = ref(0)
const globalTokens = ref<Record<string, unknown>>({})
const actionMessage = ref('')
const selectedNodeId = ref<string | null>(null)
const ownSourceId = readOwnSourceId()
const isEmbedded = readEmbeddedFlag()
let actionTimer: ReturnType<typeof setTimeout> | undefined

function readQuery(key: string): string | undefined {
  if (!isH5) return undefined
  // hash 路由下 Taro 只认 hash 里的路由与 query：编辑器画布用 path 形式地址进入时，
  // 预览服务器/网关的跳转壳会把 pathname+query 搬进 hash，所以两处都要找。
  const fromSearch = new URLSearchParams(window.location.search).get(key)
  if (fromSearch?.trim()) return fromSearch.trim()
  const hash = window.location.hash
  const queryIndex = hash.indexOf('?')
  if (queryIndex === -1) return undefined
  return new URLSearchParams(hash.slice(queryIndex + 1)).get(key)?.trim() || undefined
}

function readOwnSourceId(): string | undefined {
  return readQuery('sourceId')
}

function readEmbeddedFlag(): boolean {
  return readQuery('embed') === '1'
}

/**
 * 页面主题表。`themeRef` 为「跟随小程序皮肤」或未指定时为 undefined——此时画布不注入
 * 任何主题变量，落到下面的编辑器浅/深兜底，等于"用户没换肤"时的观感。
 */
const themeTokens = computed<LowcodeThemeTokens | undefined>(() => resolveThemeTokens(schema.value?.themeRef))
const pageStyle = computed(() => {
  // 优先级：全局设计 token 显式覆盖 > 运营手填的页面背景 > 页面主题 themeRef > 编辑器明暗兜底。
  // 页面主题排在编辑器明暗之前，是因为画布要回答"发布后长什么样"；运营在深色编辑器里
  // 编辑一个浅色主题页面时，画布必须仍是浅色——否则所见非所得。
  const pageBackground = typeof globalTokens.value.pageBackground === 'string'
    ? globalTokens.value.pageBackground
    : schema.value?.pageMeta?.pageBackground
      ?? themeTokens.value?.background
      ?? (theme.value === 'dark' ? '#09090b' : '#f5f6fa')
  return {
    // 主题变量必须先落到预览根：只改背景/正文色的话，卡片、输入仍读全局浅色变量，
    // 深色画布会出现“页面底色变了、卡面还是白的”。
    ...themeCssVariables(themeTokens.value),
    '--preview-page-bg': pageBackground,
    // 变量里的 --feige-bg 跟最终页面底色同源，避免全局 token 覆盖后页面与卡片底色分叉。
    '--feige-bg': pageBackground,
    '--preview-font': typeof globalTokens.value.fontFamily === 'string'
      ? globalTokens.value.fontFamily
      : 'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
    // 正文色与背景同源：暗色主题下未显式设色的节点若仍按编辑器明暗取色，会黑底黑字。
    // 内联 color 优先于 CSS 的 [data-editor-theme='dark'] 规则，保证页面主题说了算。
    color: themeTokens.value?.text ?? (theme.value === 'dark' ? '#f5f5f7' : '#1d2433'),
  }
})

// 深色预览时同步页面根/body 的颜色方案与背景：否则组件外边缘（body、滚动过滚区）
// 仍是浅色硬编码，深色画布四周露浅色边。卸载时恢复 body 原状——预览页是独立宿主，
// 内联残留会污染导航返回后的其它 H5 页面。
let bodyBackgroundBeforePreview: string | null = null

watch(theme, (next) => {
  if (!isH5) return
  const dark = next === 'dark'
  document.documentElement.style.colorScheme = dark ? 'dark' : 'light'
  if (dark && bodyBackgroundBeforePreview === null) {
    bodyBackgroundBeforePreview = document.body.style.background || ''
  }
  document.body.style.background = dark ? '#09090b' : bodyBackgroundBeforePreview || ''
})

function acceptMessage(value: unknown): void {
  const next = getLowcodePreviewState(value, revision.value, ownSourceId)
  if (!next) return
  schema.value = next.schema
  pageKey.value = next.pageKey
  theme.value = next.theme
  revision.value = next.revision
  globalTokens.value = next.global
}

function acceptSelection(value: unknown): void {
  if (!isLowcodePreviewSelectMessage(value)) return
  if (ownSourceId !== undefined && value.sourceId !== ownSourceId) return
  selectedNodeId.value = value.nodeId
}

/** 画布点击：把节点回传给绑定会话的编辑器（弹窗打开时才有会话 sourceId）。 */
function onNodeTap(regionId: string, nodeId: string, additive = false): void {
  if (!ownSourceId) return
  const message = createLowcodePreviewTapMessage({ sourceId: ownSourceId, nodeId, regionId, additive })
  channel?.postMessage(message)
  if (isH5 && window.opener) window.opener.postMessage(message, window.location.origin)
}

// ---------- 画布可视化拖排：壳层 dragstart/drop 组装 move 消息（拖拽交互全部在本文档内） ----------
let draggedNodeId: string | null = null

/**
 * 编辑器侧正往画布里拖的组件（父侧 arm-insert 预备）。
 * 拖拽负载不跨文档：本文档收得到 dragover/drop 与坐标，却读不到父文档的 dataTransfer，
 * 所以落点在这里算，"拖的是什么"由预备消息带进来；没有它时 drop 只可能是本文档内的移动。
 */
let armedInsert: { componentType: string; componentVersion: string } | null = null

function acceptArmInsert(value: unknown): void {
  if (!isLowcodePreviewArmInsertMessage(value)) return
  if (ownSourceId !== undefined && value.sourceId !== ownSourceId) return
  armedInsert = value.componentType && value.componentVersion
    ? { componentType: value.componentType, componentVersion: value.componentVersion }
    : null
}

/** 把拖入的组件落到 targetParentId/beforeNodeId：回传给编辑器，由文档核心真正插入。 */
function emitInsert(targetParentId: string, beforeNodeId: string | null): void {
  const pending = armedInsert
  armedInsert = null
  if (!pending || !ownSourceId) return
  const message = createLowcodePreviewInsertMessage({
    sourceId: ownSourceId,
    componentType: pending.componentType,
    componentVersion: pending.componentVersion,
    targetParentId,
    beforeNodeId,
  })
  channel?.postMessage(message)
  if (isH5 && window.opener) window.opener.postMessage(message, window.location.origin)
}

function onShellTap(regionId: string, payload: { nodeId: string; parentNodeId: string | null; additive?: boolean }): void {
  selectedNodeId.value = payload.nodeId
  onNodeTap(regionId, payload.nodeId, payload.additive === true)
}

function onShellDragStart(payload: { nodeId: string }): void {
  draggedNodeId = payload.nodeId
}

function onShellDrop(regionId: string, payload: {
  nodeId: string
  targetParentId: string
  beforeNodeId: string | null
}): void {
  void regionId
  const moved = draggedNodeId
  draggedNodeId = null
  // 本文档没有发起过拖拽（moved 为空）而父侧预备了组件 = 从调色板拖进来 → 插入
  if (!moved) {
    emitInsert(payload.targetParentId, payload.beforeNodeId)
    return
  }
  if (moved === payload.nodeId) return
  if (!ownSourceId) return
  const message = createLowcodePreviewMoveMessage({
    sourceId: ownSourceId,
    nodeId: moved,
    targetParentId: payload.targetParentId,
    beforeNodeId: payload.beforeNodeId,
  })
  channel?.postMessage(message)
  if (isH5 && window.opener) window.opener.postMessage(message, window.location.origin)
}

function onRegionDrop(regionId: string): void {
  const moved = draggedNodeId
  draggedNodeId = null
  if (!moved) {
    // 空区域/区域空白处落下：追加到该区域末尾
    emitInsert(regionId, null)
    return
  }
  if (!ownSourceId) return
  const message = createLowcodePreviewMoveMessage({
    sourceId: ownSourceId,
    nodeId: moved,
    targetParentId: regionId,
    beforeNodeId: null,
  })
  channel?.postMessage(message)
  if (isH5 && window.opener) window.opener.postMessage(message, window.location.origin)
}

function onShellResize(payload: { nodeId: string; width: string | null; height: string | null }): void {
  if (!ownSourceId) return
  const message = createLowcodePreviewResizeMessage({ sourceId: ownSourceId, ...payload })
  channel?.postMessage(message)
  if (isH5 && window.opener) window.opener.postMessage(message, window.location.origin)
}

/** 3.2 自由坐标：absolute 容器内拖拽 → 写 style.left/top（而非树序重排）。 */
function onShellAbsoluteMove(payload: { nodeId: string; left: string | null; top: string | null }): void {
  if (!ownSourceId) return
  const message = createLowcodePreviewAbsoluteMoveMessage({ sourceId: ownSourceId, ...payload })
  channel?.postMessage(message)
  if (isH5 && window.opener) window.opener.postMessage(message, window.location.origin)
}

function onMessage(event: LowcodePreviewMessageEvent): void {
  acceptMessage(event.data)
  acceptSelection(event.data)
  acceptArmInsert(event.data)
}
function onWindowMessage(event: MessageEvent<unknown>): void {
  // P2-1 修复：只接受同源宿主（iframe parent / popup opener 部署同源）的消息；
  // opener 可用时再校验 source。不可信来源丢弃，不进入 lowcode schema 接受逻辑。
  if (!isTrustedPreviewWindowMessage(event, {
    expectedOrigin: window.location.origin,
    expectedSource: window.opener,
  })) return
  acceptMessage(event.data)
  acceptSelection(event.data)
  acceptArmInsert(event.data)
}
function onAction(payload: { actionId: string }): void {
  actionMessage.value = t('mini.tpl.preview-action-p1', { p1: (payload.actionId) })
  if (actionTimer) clearTimeout(actionTimer)
  actionTimer = setTimeout(() => { actionMessage.value = '' }, 1800)
}
function resolveAsset(assetId: string): string | Promise<string> { return resolveLowcodeAsset(assetId) }

onMounted(() => {
  channel?.addEventListener('message', onMessage)
  if (isH5) window.addEventListener('message', onWindowMessage)
})

onBeforeUnmount(() => {
  channel?.removeEventListener('message', onMessage)
  if (isH5) {
    window.removeEventListener('message', onWindowMessage)
    document.documentElement.style.colorScheme = ''
    document.body.style.background = bodyBackgroundBeforePreview ?? ''
    bodyBackgroundBeforePreview = null
  }
  channel?.close()
  if (actionTimer) clearTimeout(actionTimer)
})
</script>

<style>
:root { color-scheme: light; background: #f5f6fa; }
html, body, #app { min-height: 100%; margin: 0; }
body { background: var(--preview-page-bg, #f5f6fa); font-family: var(--preview-font, Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif); }
.lowcode-preview-v3 {
  /* H5 构建把组件里的 rpx 编译成 rem（20px 根字号下 1rpx=0.5px，固定不随视口变），
     而历史上这里用 100vw/750 会让行内 rpx 在 768/1024 宽下比组件 CSS 大 2~2.7 倍。
     实测 settings-v1 1024 宽开关滑块因此越界 9px；统一按 0.5px 换算才是同一把尺子。 */
  --feige-rpx: 0.5px;
  min-height: 100vh;
  min-height: 100dvh;
  color: #1d2433;
  background: var(--preview-page-bg, #f5f6fa);
  transition: background-color 180ms ease, color 180ms ease;
}
.lowcode-preview-v3[data-editor-theme='dark'] { color: #f5f5f7; }
.preview-header { position: sticky; top: 0; z-index: 10; display: flex; align-items: center; gap: 12px; min-height: 56px; padding: 0 24px; color: inherit; background: color-mix(in srgb, var(--preview-page-bg, #f5f6fa) 86%, transparent); border-bottom: 1px solid color-mix(in srgb, currentColor 12%, transparent); backdrop-filter: blur(18px); }
.preview-eyebrow { color: var(--feige-primary); font-size: 10px; font-weight: 800; letter-spacing: .14em; } /* a11y:fixed: 编辑器预览固定 px */
.preview-header strong { font-size: 15px; } /* a11y:fixed: 编辑器预览固定 px */
.preview-status { margin-left: auto; color: color-mix(in srgb, currentColor 55%, transparent); font-size: 11px; } /* a11y:fixed: 编辑器预览固定 px */
.preview-content { box-sizing: border-box; width: min(100%, 920px); margin: 0 auto; padding: 24px 20px 72px; }
.preview-region { width: 100%; }
.preview-node-shell { border-radius: 6px; }
/* ?chrome=0 仅保留发布态渲染：去掉缩放手柄/移动手柄，避免右缘 8px 蓝块进入视觉基线。 */
.is-chrome-less .preview-node-resize, .is-chrome-less .preview-node-move { display: none !important; }
.preview-node-shell.is-editor-selected { outline: 2px dashed var(--feige-primary-light); outline-offset: 3px; }
@media (hover: hover) { .preview-node-shell { cursor: pointer; } .preview-node-shell:hover { outline: 2px dashed color-mix(in srgb, var(--feige-primary-light) 45%, transparent); outline-offset: 3px; } }
.is-embedded .preview-content { width: min(100%, 480px); max-width: 480px; margin: 0 auto; padding: 14px 10px 48px; }
.preview-empty { display: grid; min-height: 100vh; min-height: 100dvh; place-content: center; justify-items: center; gap: 10px; padding: 32px; text-align: center; }
.preview-empty__mark { display: grid; width: 96px; height: 96px; place-items: center; border-radius: 28px; color: var(--feige-text-tertiary); font-size: 40px; font-weight: 800; background: var(--feige-surface-muted); } /* a11y:fixed: 编辑器预览固定 px */
.preview-empty h1 { max-width: 520px; margin: 10px 0 0; font-size: 18px; font-weight: 700; } /* a11y:fixed: 编辑器预览固定 px */
.preview-empty p { max-width: 520px; margin: 0; color: var(--feige-text-tertiary); font-size: 13px; line-height: 1.6; } /* a11y:fixed: 编辑器预览固定 px */
.preview-toast { position: fixed; right: 18px; bottom: 18px; z-index: 30; padding: 10px 14px; border: 1px solid var(--feige-hairline); border-radius: 12px; color: var(--feige-text); background: var(--feige-surface-muted); box-shadow: var(--feige-shadow-hover); font-size: 12px; } /* a11y:fixed: 编辑器预览固定 px */
@media (max-width: 640px) { .preview-header { padding: 0 16px; } .preview-status { display: none; } .preview-content { padding: 16px 12px 48px; } }
/* G6：系统请求减少动效时，预览内所有过渡/动画立即结束，保留状态变化但不做位移与缩放。 */
@media (prefers-reduced-motion: reduce) {
  .lowcode-preview-v3 *, .lowcode-preview-v3 *::before, .lowcode-preview-v3 *::after {
    animation-duration: 0.01ms !important;
    animation-iteration-count: 1 !important;
    transition-duration: 0.01ms !important;
    scroll-behavior: auto !important;
  }
}
</style>
