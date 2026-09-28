import { describe, expect, it, vi } from 'vitest'
import type { PreviewDocumentMessage } from '@feige/page-renderer-schema'
import { createPreviewPublisher } from './preview-sync'
import { createInitialDocument, cloneDocument } from './types'

function makePublisher(channel: { postMessage: ReturnType<typeof vi.fn> } | null = { postMessage: vi.fn() }) {
  const previewWindow = { postMessage: vi.fn() }
  const publisher = createPreviewPublisher({
    channel,
    getWindow: () => previewWindow,
    sourceId: 'editor-test',
  })
  return { publisher, channel, previewWindow }
}

describe('createPreviewPublisher', () => {
  it('publishes global tokens and the selected page key', () => {
    const { publisher, channel, previewWindow } = makePublisher()
    const document = createInitialDocument()
    document.global.pageBackground = '#111827'

    const message = publisher.publish(document, 'home', 'dark')

    expect(message).toMatchObject<Partial<PreviewDocumentMessage>>({
      type: 'document',
      pageKey: 'home',
      theme: 'dark',
      sourceId: 'editor-test',
      revision: 1,
      document: { global: { pageBackground: '#111827' } },
    })
    expect(channel?.postMessage).toHaveBeenCalledWith(message)
    expect(previewWindow.postMessage).toHaveBeenCalledWith(message, '*')
    expect(message.document).not.toBe(document)
  })

  it('increments revisions monotonically and still uses window fallback without a channel', () => {
    const { publisher, channel, previewWindow } = makePublisher(null)
    const document = createInitialDocument()

    const first = publisher.publish(document, 'home', 'light')
    const second = publisher.publish(cloneDocument(document), 'home', 'dark')

    expect(first.revision).toBe(1)
    expect(second.revision).toBe(2)
    expect(channel).toBeNull()
    expect(previewWindow.postMessage).toHaveBeenCalledTimes(2)
  })
})

