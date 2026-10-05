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