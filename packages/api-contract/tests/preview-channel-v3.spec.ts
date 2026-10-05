import { describe, expect, it } from 'vitest'
import { instantiateTemplate } from '../src/lowcode/templates'
import {
  LOWCODE_PREVIEW_CHANNEL_NAME,
  createLowcodePreviewMessage,
  getLowcodePreviewState,
  isLowcodePreviewMessage,
  type LowcodePreviewMessage,
} from '../src/lowcode/preview-channel-v3'

const schema = instantiateTemplate('campus-home-v1')
const validMessage: LowcodePreviewMessage = createLowcodePreviewMessage({
  schema,
  theme: 'dark',
  sourceId: 'editor-1',
  revision: 4,
  global: { pageBackground: '#09090b', fontFamily: 'Inter' },
})

describe('V3 lowcode preview channel', () => {
  it('validates and normalizes a complete schema snapshot', () => {
    expect(LOWCODE_PREVIEW_CHANNEL_NAME).toBe('feige-lowcode-v3-preview')
    expect(isLowcodePreviewMessage(validMessage)).toBe(true)
    expect(getLowcodePreviewState(validMessage, 3, 'editor-1')).toMatchObject({
      pageKey: 'home',
      theme: 'dark',
      revision: 4,
      global: { pageBackground: '#09090b', fontFamily: 'Inter' },
    })
  })

  it.each([
    ['stale revision', validMessage, 4, 'editor-1'],
    ['wrong source', validMessage, 3, 'editor-2'],
  ])('rejects %s at the session boundary', (_, message, currentRevision, sourceId) => {
    expect(isLowcodePreviewMessage(message)).toBe(true)
    expect(getLowcodePreviewState(message, currentRevision, sourceId)).toBeNull()
  })

  it.each([
    ['wrong page key', { ...validMessage, pageKey: 'missing' }],
    ['invalid theme', { ...validMessage, theme: 'system' }],
    ['unsafe schema', { ...validMessage, schema: { ...schema, pageKey: '' } }],
  ])('rejects %s as malformed', (_, message) => {
    expect(isLowcodePreviewMessage(message)).toBe(false)
    expect(getLowcodePreviewState(message, 0, 'editor-1')).toBeNull()
  })

  it('creates an immutable snapshot rather than sharing editor state', () => {
    const snapshot = createLowcodePreviewMessage({ schema, theme: 'light', sourceId: 'editor-1', revision: 1 })
    schema.pageMeta.title = 'changed after publish'
    expect(snapshot.schema.pageMeta.title).toBe('校园首页')
  })
})