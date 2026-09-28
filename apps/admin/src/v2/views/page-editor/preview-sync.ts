import type { PreviewDocumentMessage, PreviewTheme } from '@feige/page-renderer-schema'
import { cloneDocument, type EditorDocument } from './types'

export interface PreviewPublisherOptions {
  channel: Pick<BroadcastChannel, 'postMessage'> | null
  getWindow?: () => Pick<Window, 'postMessage'> | null
  sourceId: string
}

export interface PreviewPublisher {
  publish(document: EditorDocument, pageKey: string, theme: PreviewTheme): PreviewDocumentMessage
  getRevision(): number
}

/**
 * Publishes immutable editor snapshots to both the same-origin channel and a
 * popup window. The two transports are intentionally independent so H5 still
 * works when BroadcastChannel is unavailable (or blocked by the browser).
 */
export function createPreviewPublisher(options: PreviewPublisherOptions): PreviewPublisher {
  let revision = 0

  function publish(document: EditorDocument, pageKey: string, theme: PreviewTheme): PreviewDocumentMessage {
    const snapshot = cloneDocument(document)
    revision += 1

    const message: PreviewDocumentMessage = {
      type: 'document',
      document: {
        global: { ...snapshot.global },
        pages: snapshot.pages,
      },
      pageKey,
      theme,
      sourceId: options.sourceId,
      revision,
    }

    options.channel?.postMessage(message)
    options.getWindow?.()?.postMessage(message, '*')

    return message
  }

  return {
    publish,
    getRevision: () => revision,
  }
}
