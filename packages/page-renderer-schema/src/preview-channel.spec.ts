import { describe, expect, it } from 'vitest'
import {
  PREVIEW_CHANNEL_NAME,
  isPreviewDocumentMessage,
  type PreviewDocumentMessage,
} from './preview-channel'

describe('preview channel contract', () => {
  const validMessage: PreviewDocumentMessage = {
    type: 'document',
    document: { pages: { home: { blocks: [] } } },
    pageKey: 'home',
    theme: 'dark',
    sourceId: 'editor-1',
    revision: 3,
  }

  it('exposes a dedicated channel and accepts a valid document message', () => {
    expect(PREVIEW_CHANNEL_NAME).toBe('feige-page-editor-preview')
    expect(isPreviewDocumentMessage(validMessage)).toBe(true)
  })

  it.each([
    ['missing page key', { ...validMessage, pageKey: '' }],
    ['missing source id', { ...validMessage, sourceId: '' }],
    ['invalid theme', { ...validMessage, theme: 'system' }],
    ['invalid revision', { ...validMessage, revision: 1.5 }],
    ['unknown type', { ...validMessage, type: 'snapshot' }],
    ['null payload', null],
    ['array payload', []],
  ])('rejects %s', (_, candidate) => {
    expect(isPreviewDocumentMessage(candidate)).toBe(false)
  })

  it('rejects messages with an unsafe document payload', () => {
    expect(isPreviewDocumentMessage({ ...validMessage, document: null })).toBe(false)
    expect(isPreviewDocumentMessage({ ...validMessage, document: [] })).toBe(false)
    expect(isPreviewDocumentMessage({ ...validMessage, document: { blocks: [] } })).toBe(false)
  })

  it('does not mutate the candidate while validating it', () => {
    const candidate = structuredClone(validMessage)
    expect(isPreviewDocumentMessage(candidate)).toBe(true)
    expect(candidate).toEqual(validMessage)
  })
})
