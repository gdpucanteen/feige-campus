import type { LowcodePageSchemaV3 } from './page-schema-v3'
import { validateLowcodePageSchema } from './page-schema-v3'

export const LOWCODE_PREVIEW_CHANNEL_NAME = 'feige-lowcode-v3-preview'
export type LowcodePreviewTheme = 'light' | 'dark'

export interface LowcodePreviewMessage {
  type: 'lowcode-v3-document'
  schema: LowcodePageSchemaV3
  pageKey: string
  theme: LowcodePreviewTheme
  global: Record<string, unknown>
  sourceId: string
  revision: number
}

export interface LowcodePreviewMessageInput {
  schema: LowcodePageSchemaV3
  theme: LowcodePreviewTheme
  sourceId: string
  revision: number
  global?: Record<string, unknown>
}

export interface LowcodePreviewState {
  schema: LowcodePageSchemaV3
  pageKey: string
  theme: LowcodePreviewTheme
  global: Record<string, unknown>
  revision: number
}

export interface LowcodePreviewMessageEvent {
  data: unknown
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T
}

export function createLowcodePreviewMessage(input: LowcodePreviewMessageInput): LowcodePreviewMessage {
  const schema = clone(input.schema)
  return {
    type: 'lowcode-v3-document',
    schema,
    pageKey: schema.pageKey,
    theme: input.theme,
    global: clone(input.global ?? {}),
    sourceId: input.sourceId,
    revision: input.revision,
  }
}

export function isLowcodePreviewMessage(value: unknown): value is LowcodePreviewMessage {
  return readDocument(value) !== null
}

/**
 * 结构校验 + 全量 schema 校验只做一次（P2-7）。
 *
 * <p>此前 `isLowcodePreviewMessage` 校一遍、`getLowcodePreviewState` 再校一遍，接收端每条消息
 * 要对整篇文档跑两次校验。这里收敛成单次入口：两个导出函数共用，校验结果直接复用。
 */
function readDocument(value: unknown): LowcodePreviewMessage | null {
  if (!isRecord(value) || value.type !== 'lowcode-v3-document') return null
  if (!isRecord(value.global) || typeof value.pageKey !== 'string' || value.pageKey.length === 0) return null
  if (value.theme !== 'light' && value.theme !== 'dark') return null
  if (typeof value.sourceId !== 'string' || value.sourceId.length === 0) return null
  if (typeof value.revision !== 'number' || !Number.isSafeInteger(value.revision) || value.revision < 1) return null
  const validated = validateLowcodePageSchema(value.schema)
  if (!validated.ok || value.pageKey !== validated.value.pageKey) return null
  return { ...value, schema: validated.value } as LowcodePreviewMessage
}

export function getLowcodePreviewState(
  value: unknown,
  currentRevision: number,
  expectedSourceId?: string,
): LowcodePreviewState | null {
  const message = readDocument(value)
  if (!message) return null
  if (expectedSourceId !== undefined && message.sourceId !== expectedSourceId) return null
  if (message.revision <= currentRevision) return null
  // 消息由 BroadcastChannel / window.postMessage 结构化克隆送达，schema 已是独立对象，
  // 接收端不再整篇深拷贝（原先 JSON 克隆一次最多 512KB）；global 很小，仍独立一份。
  return {
    schema: message.schema,
    pageKey: message.pageKey,
    theme: message.theme,
    global: clone(message.global),
    revision: message.revision,
  }
}

export interface LowcodePreviewChannel {
  postMessage(message: unknown): void
  addEventListener(type: 'message', listener: (event: LowcodePreviewMessageEvent) => void): void
  removeEventListener(type: 'message', listener: (event: LowcodePreviewMessageEvent) => void): void
  close(): void
}

/** 编辑器 → 画布/预览：高亮当前选中节点（null = 清除高亮）。 */
export interface LowcodePreviewSelectMessage {
  type: 'lowcode-v3-select'
  sourceId: string
  nodeId: string | null
}

/** 画布 → 编辑器：用户点击了画布里的某个节点，请求编辑器选中。 */
export interface LowcodePreviewTapMessage {
  type: 'lowcode-v3-tap'
  sourceId: string
  nodeId: string
  regionId: string
  /** 画布内按住 Ctrl/Cmd/Shift 点选：要求编辑器加选而不是替换选区（AD-10）。 */
  additive?: boolean
}

/**
 * 画布 → 编辑器：用户在画布内拖拽节点到新位置，请求编辑器执行移动。
 * targetParentId 是区域 id 或容器节点 id；beforeNodeId 为目标数组内锚点（null = 追加末尾）。
 */
export interface LowcodePreviewMoveMessage {
  type: 'lowcode-v3-move'
  sourceId: string
  nodeId: string
  targetParentId: string
  beforeNodeId: string | null
}

export function createLowcodePreviewSelectMessage(input: { sourceId: string; nodeId: string | null }): LowcodePreviewSelectMessage {
  return { type: 'lowcode-v3-select', sourceId: input.sourceId, nodeId: input.nodeId }
}

export function createLowcodePreviewTapMessage(input: { sourceId: string; nodeId: string; regionId: string; additive?: boolean }): LowcodePreviewTapMessage {
  // additive 只在为真时携带：普通点选消息保持既有形状，老编辑器与既有断言无需跟着改。
  return input.additive
    ? { type: 'lowcode-v3-tap', sourceId: input.sourceId, nodeId: input.nodeId, regionId: input.regionId, additive: true }
    : { type: 'lowcode-v3-tap', sourceId: input.sourceId, nodeId: input.nodeId, regionId: input.regionId }
}

/**
 * 画布 → 编辑器：用户在画布内拖拽缩放节点，请求写入 style.width/height（px 字符串）。
 * 仅当组件 styleSchema 允许对应字段时渲染端才会出现缩放手柄；值合法性由编辑器校验链兜底。
 */
export interface LowcodePreviewResizeMessage {
  type: 'lowcode-v3-resize'
  sourceId: string
  nodeId: string
  /** px 字符串；null = 该维度未改动 */
  width: string | null
  height: string | null
}

export function createLowcodePreviewMoveMessage(input: {
  sourceId: string
  nodeId: string
  targetParentId: string
  beforeNodeId: string | null
}): LowcodePreviewMoveMessage {
  return {
    type: 'lowcode-v3-move',
    sourceId: input.sourceId,
    nodeId: input.nodeId,
    targetParentId: input.targetParentId,
    beforeNodeId: input.beforeNodeId,
  }
}

export function createLowcodePreviewResizeMessage(input: {
  sourceId: string
  nodeId: string
  width: string | null
  height: string | null
}): LowcodePreviewResizeMessage {
  return {
    type: 'lowcode-v3-resize',
    sourceId: input.sourceId,
    nodeId: input.nodeId,
    width: input.width,
    height: input.height,
  }
}

/**
 * 画布 → 编辑器：用户在 direction:absolute 容器内拖拽移动节点，请求写入 style.left/top（px 字符串）。
 * 仅当组件 styleSchema 允许对应字段时渲染端才会出现移动手柄；值合法性由编辑器校验链兜底。
 */
export interface LowcodePreviewAbsoluteMoveMessage {
  type: 'lowcode-v3-absolute-move'
  sourceId: string
  nodeId: string
  /** px 字符串；null = 该维度未改动 */
  left: string | null
  top: string | null
}

export function createLowcodePreviewAbsoluteMoveMessage(input: {
  sourceId: string
  nodeId: string
  left: string | null
  top: string | null
}): LowcodePreviewAbsoluteMoveMessage {
  return {
    type: 'lowcode-v3-absolute-move',
    sourceId: input.sourceId,
    nodeId: input.nodeId,
    left: input.left,
    top: input.top,
  }
}

export function isLowcodePreviewSelectMessage(value: unknown): value is LowcodePreviewSelectMessage {
  return isRecord(value) && value.type === 'lowcode-v3-select'
    && typeof value.sourceId === 'string' && value.sourceId.length > 0
    && (value.nodeId === null || typeof value.nodeId === 'string')
}

export function isLowcodePreviewTapMessage(value: unknown): value is LowcodePreviewTapMessage {
  return isRecord(value) && value.type === 'lowcode-v3-tap'
    && typeof value.sourceId === 'string' && value.sourceId.length > 0
    && typeof value.nodeId === 'string' && value.nodeId.length > 0
    && typeof value.regionId === 'string' && value.regionId.length > 0
    && (value.additive === undefined || typeof value.additive === 'boolean')
}
export function isLowcodePreviewMoveMessage(value: unknown): value is LowcodePreviewMoveMessage {
  return isRecord(value) && value.type === 'lowcode-v3-move'
    && typeof value.sourceId === 'string' && value.sourceId.length > 0
    && typeof value.nodeId === 'string' && value.nodeId.length > 0
    && typeof value.targetParentId === 'string' && value.targetParentId.length > 0
    && (value.beforeNodeId === null || (typeof value.beforeNodeId === 'string' && value.beforeNodeId.length > 0))
}

const PX_VALUE = /^\d{1,5}px$/

export function isLowcodePreviewResizeMessage(value: unknown): value is LowcodePreviewResizeMessage {
  if (!isRecord(value) || value.type !== 'lowcode-v3-resize'
    || typeof value.sourceId !== 'string' || value.sourceId.length === 0
    || typeof value.nodeId !== 'string' || value.nodeId.length === 0) return false
  const widthOk = value.width === null || (typeof value.width === 'string' && PX_VALUE.test(value.width))
  const heightOk = value.height === null || (typeof value.height === 'string' && PX_VALUE.test(value.height))
  // 至少改动一个维度
  return widthOk && heightOk && (value.width !== null || value.height !== null)
}

export function isLowcodePreviewAbsoluteMoveMessage(value: unknown): value is LowcodePreviewAbsoluteMoveMessage {
  if (!isRecord(value) || value.type !== 'lowcode-v3-absolute-move'
    || typeof value.sourceId !== 'string' || value.sourceId.length === 0
    || typeof value.nodeId !== 'string' || value.nodeId.length === 0) return false
  const leftOk = value.left === null || (typeof value.left === 'string' && PX_VALUE.test(value.left))
  const topOk = value.top === null || (typeof value.top === 'string' && PX_VALUE.test(value.top))
  // 至少改动一个维度
  return leftOk && topOk && (value.left !== null || value.top !== null)
}

/**
 * 编辑器 → 画布：调色板正拖着一个组件进画布（null = 拖拽已取消/结束）。
 *
 * 为什么需要这一枚：HTML5 拖拽的 dataTransfer 不跨文档——拖拽由顶层文档发起时，
 * iframe 内的文档只收得到几何事件（dragover/drop 与 clientY），读不到被拖的东西是什么。
 * 所以父侧在 dragstart 时把"正在拖哪个组件"显式交给画布，画布据它决定 drop 是
 * 插入新节点还是移动既有节点（见 lowcode-v3-insert）。
 */
export interface LowcodePreviewArmInsertMessage {
  type: 'lowcode-v3-arm-insert'
  sourceId: string
  componentType: string | null
  componentVersion: string | null
}

/**
 * 画布 → 编辑器：拖入的组件落在这里，请在 targetParentId（区域 id 或容器节点 id）
 * 的 beforeNodeId 前插入该组件（null = 追加末尾）。目标语义与 lowcode-v3-move 同一套。
 */
export interface LowcodePreviewInsertMessage {
  type: 'lowcode-v3-insert'
  sourceId: string
  componentType: string
  componentVersion: string
  targetParentId: string
  beforeNodeId: string | null
}

export function createLowcodePreviewArmInsertMessage(input: {
  sourceId: string
  componentType: string | null
  componentVersion: string | null
}): LowcodePreviewArmInsertMessage {
  return {
    type: 'lowcode-v3-arm-insert',
    sourceId: input.sourceId,
    componentType: input.componentType,
    componentVersion: input.componentVersion,
  }
}

export function createLowcodePreviewInsertMessage(input: {
  sourceId: string
  componentType: string
  componentVersion: string
  targetParentId: string
  beforeNodeId: string | null
}): LowcodePreviewInsertMessage {
  return {
    type: 'lowcode-v3-insert',
    sourceId: input.sourceId,
    componentType: input.componentType,
    componentVersion: input.componentVersion,
    targetParentId: input.targetParentId,
    beforeNodeId: input.beforeNodeId,
  }
}

export function isLowcodePreviewArmInsertMessage(value: unknown): value is LowcodePreviewArmInsertMessage {
  if (!isRecord(value) || value.type !== 'lowcode-v3-arm-insert') return false
  if (typeof value.sourceId !== 'string' || value.sourceId.length === 0) return false
  // 解除预备 = 两个字段同时为 null；只清一个是半 setState，不接受
  if (value.componentType === null || value.componentVersion === null) {
    return value.componentType === null && value.componentVersion === null
  }
  return typeof value.componentType === 'string'
    && value.componentType.length > 0
    && typeof value.componentVersion === 'string'
    && value.componentVersion.length > 0
}

export function isLowcodePreviewInsertMessage(value: unknown): value is LowcodePreviewInsertMessage {
  return isRecord(value) && value.type === 'lowcode-v3-insert'
    && typeof value.sourceId === 'string' && value.sourceId.length > 0
    && typeof value.componentType === 'string' && value.componentType.length > 0
    && typeof value.componentVersion === 'string' && value.componentVersion.length > 0
    && typeof value.targetParentId === 'string' && value.targetParentId.length > 0
    && (value.beforeNodeId === null || (typeof value.beforeNodeId === 'string' && value.beforeNodeId.length > 0))
}

type BroadcastChannelConstructor = new (name: string) => LowcodePreviewChannel

function getBroadcastChannelConstructor(): BroadcastChannelConstructor | undefined {
  const runtime = globalThis as typeof globalThis & { BroadcastChannel?: BroadcastChannelConstructor }
  return runtime.BroadcastChannel
}

export function canUseLowcodePreviewChannel(): boolean {
  return typeof getBroadcastChannelConstructor() === 'function'
}

export function createLowcodePreviewChannel(): LowcodePreviewChannel | null {
  const BroadcastChannelCtor = getBroadcastChannelConstructor()
  return BroadcastChannelCtor ? new BroadcastChannelCtor(LOWCODE_PREVIEW_CHANNEL_NAME) : null
}