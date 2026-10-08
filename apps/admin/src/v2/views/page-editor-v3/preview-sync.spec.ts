import { describe, expect, it, vi } from 'vitest'
import { instantiateTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'
import { createLowcodePreviewPublisher } from './preview-sync'

const schema = instantiateTemplate('campus-home-v1')

describe('V3 preview publisher', () => {
  it('publishes immutable snapshots through BroadcastChannel and same-origin popup', () => {
    const channel = { postMessage: vi.fn() }
    const popup = { postMessage: vi.fn() }
    const publisher = createLowcodePreviewPublisher({
      channel,
      getWindow: () => popup,
      sourceId: 'editor-1',
      targetOrigin: 'https://admin.example.com',
    })

    const message = publisher.publish(schema, 'dark', { pageBackground: '#09090b' })

    expect(message.revision).toBe(1)
    expect(message.pageKey).toBe('home')
    expect(message.theme).toBe('dark')
    expect(channel.postMessage).toHaveBeenCalledWith(message)
    expect(popup.postMessage).toHaveBeenCalledWith(message, 'https://admin.example.com')
    schema.pageMeta.title = 'changed after publish'
    expect(message.schema.pageMeta.title).toBe('校园首页')
  })

  it('defaults the popup target origin to the current page origin, never "*"', () => {
    const popup = { postMessage: vi.fn() }
    const publisher = createLowcodePreviewPublisher({ channel: null, getWindow: () => popup, sourceId: 'editor-1' })

    publisher.publish(schema, 'light')

    expect(popup.postMessage).toHaveBeenCalledWith(expect.anything(), window.location.origin)
    expect(popup.postMessage).not.toHaveBeenCalledWith(expect.anything(), '*')
  })

  it('increments revisions for every live edit and can publish without a popup', () => {
    const channel = { postMessage: vi.fn() }
    const publisher = createLowcodePreviewPublisher({ channel, getWindow: () => null, sourceId: 'editor-1' })

    publisher.publish(schema, 'light')
    publisher.publish(schema, 'dark')

    expect(publisher.getRevision()).toBe(2)
    expect(channel.postMessage).toHaveBeenCalledTimes(2)
  })

  it('publishes selection to both transports without advancing the document revision', () => {
    const channel = { postMessage: vi.fn() }
    const popup = { postMessage: vi.fn() }
    const publisher = createLowcodePreviewPublisher({
      channel,
      getWindow: () => popup,
      sourceId: 'editor-1',
      targetOrigin: 'https://admin.example.com',
    })

    publisher.publish(schema, 'light')
    const selection = publisher.publishSelection('home-title')
    publisher.publishSelection(null)

    expect(selection).toMatchObject({ type: 'lowcode-v3-select', sourceId: 'editor-1', nodeId: 'home-title' })
    expect(publisher.getRevision()).toBe(1)
    expect(popup.postMessage).toHaveBeenLastCalledWith(
      { type: 'lowcode-v3-select', sourceId: 'editor-1', nodeId: null },
      'https://admin.example.com',
    )
    expect(channel.postMessage).toHaveBeenLastCalledWith({ type: 'lowcode-v3-select', sourceId: 'editor-1', nodeId: null })
  })
})