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
  if (!isRecord(value) || value.type !== 'lowcode-v3-document') return false
  if (!isRecord(value.global) || typeof value.pageKey !== 'string' || value.pageKey.length === 0) return false
  if (value.theme !== 'light' && value.theme !== 'dark') return false
  if (typeof value.sourceId !== 'string' || value.sourceId.length === 0) return false
  if (typeof value.revision !== 'number' || !Number.isSafeInteger(value.revision) || value.revision < 1) return false
  const validated = validateLowcodePageSchema(value.schema)
  return validated.ok && value.pageKey === validated.value.pageKey
}

export function getLowcodePreviewState(
  value: unknown,
  currentRevision: number,
  expectedSourceId?: string,
): LowcodePreviewState | null {
  if (!isLowcodePreviewMessage(value)) return null
  if (expectedSourceId !== undefined && value.sourceId !== expectedSourceId) return null
  if (value.revision <= currentRevision) return null
  const validated = validateLowcodePageSchema(value.schema)
  if (!validated.ok) return null
  return {
    schema: clone(validated.value),
    pageKey: value.pageKey,
    theme: value.theme,
    global: clone(value.global),
    revision: value.revision,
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

export function createLowcodePreviewTapMessage(input: { sourceId: string; nodeId: string; regionId: string }): LowcodePreviewTapMessage {
  return { type: 'lowcode-v3-tap', sourceId: input.sourceId, nodeId: input.nodeId, regionId: input.regionId }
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