/**
 * 内置回退画布（预览服务不可达时的编辑器内置渲染）纯函数集。
 *
 * 背景：画布主体是同源 iframe（/editor-preview-v3，由小程序 H5 预览服务器承载）。
 * 预览服务未启动时 iframe 空白，编辑器不可用（右侧属性无法选中）。本模块支撑：
 *  - 存活探测：超时无画布回传消息且 DOM 探针未命中 → 切换内置画布；
 *  - 内置画布：schema 树的结构化渲染 + 点选/拖放/增删，复用文档核心与选中链路。
 *
 * 边界：内置画布只保证"结构可视化 + 编辑动线可用"，不承诺小程序端像素级保真；
 * 预览服务恢复后仍以 iframe 渲染为主（见 index.vue 的 markCanvasAlive 自动回切）。
 * 纯函数集中在此便于单测（样式映射/落点解析/预览文案），组件只是薄壳。
 */
import type { InjectionKey } from 'vue'
import type { components } from '@api-schema'
import { resolveComponent } from '../../../../../../packages/api-contract/src/lowcode/component-registry'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

/** iframe 就绪判定窗口：超时无回传消息且 DOM 探针未命中即切换内置画布。 */
export const CANVAS_READY_TIMEOUT_MS = 3500

/** 预览宿主页根节点类名（apps/mini-program/src/v2/pages/editor-preview-v3）——DOM 探针锚点。 */
export const PREVIEW_ROOT_SELECTOR = '.lowcode-preview-v3'

/** 画布 → 编辑器的生命周期消息类型：收到任一即视为预览服务存活（握手信号）。 */
export const CANVAS_LIVENESS_MESSAGE_TYPES: ReadonlySet<string> = new Set([
  'lowcode-v3-tap', 'lowcode-v3-move', 'lowcode-v3-resize', 'lowcode-v3-absolute-move', 'lowcode-v3-insert',
])

/** 是否为画布回传消息（不做 sourceId 会话校验，那由 acceptCanvasTap 负责）。 */
export function isCanvasLivenessMessage(data: unknown): boolean {
  if (typeof data !== 'object' || data === null) return false
  return CANVAS_LIVENESS_MESSAGE_TYPES.has(String((data as { type?: unknown }).type ?? ''))
}

export interface FallbackRegion {
  id: string
  layoutType: string
  nodes: LowcodeComponentNode[]
}

export interface FallbackDropTarget {
  /** 目标父级：区域 id 或容器节点 id。 */
  parentId: string
  /** 目标数组内的锚点（null = 追加末尾）。 */
  beforeNodeId: string | null
}

export interface FallbackDragPayload {
  kind: 'move' | 'insert'
  value: string
}

/** 内置画布节点 → 画布/编辑器的动作面（provide/inject 注入，免递归逐层转发）。 */
export interface FallbackCanvasActions {
  select(regionId: string, nodeId: string): void
  duplicate(nodeId: string): void
  remove(nodeId: string): void
  dropAt(target: FallbackDropTarget): void
  dragStart(nodeId: string): void
  dragEnd(): void
  /** 当前拖拽负载（null = 无进行中的编辑器内拖拽）；getter 保持响应式。 */
  dragPayload(): FallbackDragPayload | null
}

export const FALLBACK_CANVAS_ACTIONS_KEY: InjectionKey<FallbackCanvasActions> = Symbol('fallback-canvas-actions')

/** 注册表展示名；未登记类型回退原始 type（编辑器不允许静默吞掉未知组件）。 */
export function fallbackDisplayName(componentType: string): string {
  const resolution = resolveComponent(componentType)
  return resolution.status === 'ok' ? resolution.manifest.displayName : componentType
}

/** 该节点是否按容器渲染子树：文档已带 nodes 或 registry supportsChildren 放行的布局族。 */
export function fallbackHasChildren(node: LowcodeComponentNode): boolean {
  if (Array.isArray(node.nodes)) return true
  const resolution = resolveComponent(String(node.componentType))
  return resolution.status === 'ok' && resolution.manifest.supportsChildren === true
}

function lengthToCss(value: unknown): string | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) return `${value}px`
  if (typeof value === 'object' && value !== null) {
    const { value: v, unit } = value as { value?: unknown; unit?: unknown }
    if (typeof v === 'number' && Number.isFinite(v)) return unit === 'percent' ? `${v}%` : `${v}${String(unit ?? 'px')}`
  }
  return typeof value === 'string' && value.trim() ? value.trim() : undefined
}

function tokenToCss(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined
}

/**
 * node.style → 内联 CSS（键集与属性面板可编辑样式键同源）。
 * 编辑器画布是 DOM 环境：数值按 px 兜底；{value,unit}（rpx/percent）按单位直出；
 * left/top 出现即注入 position:absolute（与运行时 normalize-style 同语义）。
 */
export function fallbackStyleToCss(style: unknown): Record<string, string> {
  const out: Record<string, string> = {}
  if (typeof style !== 'object' || style === null) return out
  const record = style as Record<string, unknown>
  const set = (key: string, value: string | undefined): void => {
    if (value !== undefined) out[key] = value
  }
  set('width', lengthToCss(record.width))
  set('height', lengthToCss(record.height))
  const left = lengthToCss(record.left)
  const top = lengthToCss(record.top)
  set('left', left)
  set('top', top)
  if (left !== undefined || top !== undefined) out.position = 'absolute'
  set('padding', lengthToCss(record.padding))
  set('margin', lengthToCss(record.margin))
  set('background', tokenToCss(record.backgroundColor))
  set('color', tokenToCss(record.color))
  const borderWidth = typeof record.borderWidth === 'number' && record.borderWidth > 0
    ? `${record.borderWidth}px` : undefined
  const borderColor = tokenToCss(record.borderColor)
  const borderStyle = tokenToCss(record.borderStyle) ?? 'solid'
  if (borderWidth !== undefined && borderColor) out.border = `${borderWidth} ${borderStyle} ${borderColor}`
  else set('border-color', borderColor)
  // 逐边边框与运行时同语义：逐向覆盖简写，width=0 拆掉该边。
  for (const side of [
    { widthKey: 'borderTopWidth', colorKey: 'borderTopColor', css: 'top' },
    { widthKey: 'borderRightWidth', colorKey: 'borderRightColor', css: 'right' },
    { widthKey: 'borderBottomWidth', colorKey: 'borderBottomColor', css: 'bottom' },
    { widthKey: 'borderLeftWidth', colorKey: 'borderLeftColor', css: 'left' },
  ] as const) {
    const width = record[side.widthKey]
    const color = tokenToCss(record[side.colorKey]) ?? borderColor
    if (typeof width === 'number' && Number.isFinite(width)) {
      if (width === 0) {
        out[`border-${side.css}-width`] = '0'
        out[`border-${side.css}-style`] = 'none'
      } else if (color) {
        out[`border-${side.css}`] = `${width}px ${borderStyle} ${color}`
      }
    } else if (color) {
      out[`border-${side.css}-color`] = color
    }
  }
  set('font-size', lengthToCss(record.fontSize))
  set('font-weight', tokenToCss(record.fontWeight))
  set('text-align', tokenToCss(record.textAlign))
  set('border-radius', lengthToCss(record.borderRadius))
  set('box-shadow', tokenToCss(record.boxShadow))
  set('opacity', typeof record.opacity === 'number' ? String(record.opacity) : undefined)
  set('overflow', tokenToCss(record.overflow))
  return out
}

/** 节点主文案预览：text/rich-text/button/badge 的主字段（与属性面板引导补齐的字段一致）。 */
export function fallbackPreviewText(node: LowcodeComponentNode): string {
  const props = (node.props ?? {}) as Record<string, unknown>
  const read = (key: string): string => (typeof props[key] === 'string' ? props[key] as string : '')
  switch (String(node.componentType)) {
    case 'text': return read('content')
    case 'rich-text': return (read('markdown').split('\n')[0] ?? '').trim()
    case 'button': return read('label')
    case 'badge': return read('text')
    default: return ''
  }
}

/** image 组件的素材 ID（内置画布只做占位展示，不真实加载图片）。 */
export function fallbackAssetId(node: LowcodeComponentNode): string {
  const asset = (node.props as Record<string, unknown> | undefined)?.asset
  if (typeof asset !== 'object' || asset === null) return ''
  const assetId = (asset as { assetId?: unknown }).assetId
  return typeof assetId === 'string' ? assetId : ''
}

/**
 * 落点解析（与页面树同规则）：上半 = 插到自身之前；下半叶子 = 之后；下半容器 = 追加进容器末尾。
 * 坐标外置为纯函数：jsdom 零尺寸矩形下行为确定可测。
 */
export function resolveFallbackDropTarget(options: {
  clientY: number
  rectTop: number
  rectHeight: number
  nodeId: string
  parentId: string
  isContainer: boolean
  nextSiblingId: string | null
}): FallbackDropTarget {
  const after = options.clientY > options.rectTop + options.rectHeight / 2
  if (after && options.isContainer) return { parentId: options.nodeId, beforeNodeId: null }
  if (after) return { parentId: options.parentId, beforeNodeId: options.nextSiblingId }
  return { parentId: options.parentId, beforeNodeId: options.nodeId }
}
