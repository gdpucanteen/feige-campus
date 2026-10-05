import { describe, expect, it, vi } from 'vitest'
import { instantiateTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'
import { createLowcodePreviewPublisher } from './preview-sync'

const schema = instantiateTemplate('campus-home-v1')

describe('V3 preview publisher', () => {
  it('publishes immutable snapshots through BroadcastChannel and popup window', () => {
    const channel = { postMessage: vi.fn() }
    const popup = { postMessage: vi.fn() }
    const publisher = createLowcodePreviewPublisher({ channel, getWindow: () => popup, sourceId: 'editor-1' })

    const message = publisher.publish(schema, 'dark', { pageBackground: '#09090b' })

    expect(message.revision).toBe(1)
    expect(message.pageKey).toBe('home')
    expect(message.theme).toBe('dark')
    expect(channel.postMessage).toHaveBeenCalledWith(message)
    expect(popup.postMessage).toHaveBeenCalledWith(message, '*')
    schema.pageMeta.title = 'changed after publish'
    expect(message.schema.pageMeta.title).toBe('校园首页')
  })

  it('increments revisions for every live edit and can publish without a popup', () => {
    const channel = { postMessage: vi.fn() }
    const publisher = createLowcodePreviewPublisher({ channel, getWindow: () => null, sourceId: 'editor-1' })

    publisher.publish(schema, 'light')
    publisher.publish(schema, 'dark')

    expect(publisher.getRevision()).toBe(2)
    expect(channel.postMessage).toHaveBeenCalledTimes(2)
  })
})