import type { PageSchema } from './types'

export const PREVIEW_CHANNEL_NAME = 'feige-page-editor-preview'

export type PreviewTheme = 'light' | 'dark'

export interface PreviewDocumentMessage {
  type: 'document'
  document: { pages: Record<string, PageSchema>; global?: Record<string, unknown> }
  pageKey: string
  theme: PreviewTheme
  sourceId: string
  revision: number
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isPageSchema(value: unknown): value is PageSchema {
  if (!isRecord(value) || !Array.isArray(value.blocks)) return false
  return value.blocks.every((block) => {
    if (!isRecord(block)) return false
    return typeof block.id === 'string' && block.id.length > 0
      && typeof block.type === 'string' && block.type.length > 0
      && isRecord(block.props)
  })
}

function isPreviewDocument(value: unknown): value is PreviewDocumentMessage['document'] {
  if (!isRecord(value) || !isRecord(value.pages)) return false
  const entries = Object.entries(value.pages)
  return entries.length > 0 && entries.every(([key, page]) => key.length > 0 && isPageSchema(page))
}

export function isPreviewDocumentMessage(value: unknown): value is PreviewDocumentMessage {
  if (!isRecord(value)) return false
  return value.type === 'document'
    && isPreviewDocument(value.document)
    && typeof value.pageKey === 'string'
    && value.pageKey.length > 0
    && Object.prototype.hasOwnProperty.call(value.document.pages, value.pageKey)
    && (value.theme === 'light' || value.theme === 'dark')
    && typeof value.sourceId === 'string'
    && value.sourceId.length > 0
    && typeof value.revision === 'number'
    && Number.isSafeInteger(value.revision)
    && value.revision >= 0
}

export function canUsePreviewChannel(): boolean {
  return typeof window !== 'undefined' && typeof window.BroadcastChannel === 'function'
}

export function createPreviewChannel(): BroadcastChannel | null {
  return canUsePreviewChannel() ? new window.BroadcastChannel(PREVIEW_CHANNEL_NAME) : null
}
