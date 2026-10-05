import {
  createLowcodePreviewMessage,
  type LowcodePreviewMessage,
  type LowcodePreviewTheme,
} from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'
import type { LowcodePageSchemaV3 } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'

export interface LowcodePreviewPublisherOptions {
  channel: { postMessage(message: unknown): void } | null
  getWindow?: () => { postMessage(message: unknown, targetOrigin: string): void } | null
  sourceId: string
}

export interface LowcodePreviewPublisher {
  publish(schema: LowcodePageSchemaV3, theme: LowcodePreviewTheme, global?: Record<string, unknown>): LowcodePreviewMessage
  getRevision(): number
}

export function createLowcodePreviewPublisher(options: LowcodePreviewPublisherOptions): LowcodePreviewPublisher {
  let revision = 0

  function publish(schema: LowcodePageSchemaV3, theme: LowcodePreviewTheme, global?: Record<string, unknown>): LowcodePreviewMessage {
    revision += 1
    const message = createLowcodePreviewMessage({ schema, theme, global, sourceId: options.sourceId, revision })
    options.channel?.postMessage(message)
    options.getWindow?.()?.postMessage(message, '*')
    return message
  }

  return { publish, getRevision: () => revision }
}