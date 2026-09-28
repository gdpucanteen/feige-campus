import {
  isPreviewDocumentMessage,
  parsePageSchema,
  type PageSchema,
  type PreviewTheme,
} from '@feige/page-renderer-schema'

export interface PreviewPageState {
  pageKey: string
  page: PageSchema & { schemaVersion: number }
  global: Record<string, unknown>
  theme: PreviewTheme
  revision: number
}

/**
 * Validate and normalize the data received by the real H5 preview.
 *
 * The renderer deliberately accepts no implicit fallback document: the preview
 * must only show a page explicitly sent by the editor and newer revisions must
 * win over stale BroadcastChannel deliveries.
 *
 * `expectedSourceId`（来自预览 URL 参数）提供时，只接受同一编辑器会话的广播——
 * 多个 Admin 标签页各自 revision 独立递增，不做 sourceId 匹配会互相覆盖预览内容。
 */
export function getPreviewPage(message: unknown, currentRevision: number, expectedSourceId?: string): PreviewPageState | null {
  if (!isPreviewDocumentMessage(message)) return null
  if (expectedSourceId !== undefined && message.sourceId !== expectedSourceId) return null
  if (message.revision <= currentRevision) return null

  const rawPage = message.document.pages[message.pageKey]
  const parsed = parsePageSchema(rawPage)
  if (!parsed.ok || !parsed.schema) return null

  return {
    pageKey: message.pageKey,
    page: parsed.schema,
    global: message.document.global ?? {},
    theme: message.theme,
    revision: message.revision,
  }
}
