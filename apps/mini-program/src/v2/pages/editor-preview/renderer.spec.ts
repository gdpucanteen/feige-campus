import type { PageSchema } from '@feige/page-renderer-schema'
import { describe, expect, it } from 'vitest'
import { getPreviewPage } from './renderer'

function message(overrides: Record<string, unknown> = {}) {
  return {
    type: 'document',
    document: {
      global: {},
      pages: {
        home: {
          schemaVersion: 1,
          settings: { navTitle: '首页' },
          blocks: [{ id: 'title', type: 'title', props: { content: 'Hello' } }],
        } satisfies PageSchema,
      },
    },
    pageKey: 'home',
    theme: 'dark',
    sourceId: 'editor-1',
    revision: 2,
    ...overrides,
  }
}

describe('getPreviewPage', () => {
  it('returns the selected page from a valid preview message', () => {
    const result = getPreviewPage(message(), 1)

    expect(result).toMatchObject({
      pageKey: 'home',
      global: {},
      theme: 'dark',
      revision: 2,
    })
    expect(result?.page.blocks[0]?.type).toBe('title')
    expect(result?.page.schemaVersion).toBe(1)
    expect(result?.global).toEqual({})
  })

  it('returns global design tokens for the H5 renderer', () => {
    const result = getPreviewPage(message({ document: { global: { pageBackground: '#101114' }, pages: (message() as any).document.pages } }), 0)

    expect(result?.global).toEqual({ pageBackground: '#101114' })
  })

  it('rejects malformed preview messages', () => {
    expect(getPreviewPage({ ...message(), pageKey: 'missing' }, 1)).toBeNull()
    expect(getPreviewPage({ type: 'preview' }, 1)).toBeNull()
  })

  it('does not allow an older revision to replace the current preview', () => {
    expect(getPreviewPage(message({ revision: 1 }), 1)).toBeNull()
  })

  it('normalizes legacy page schemas and keeps only supported themes', () => {
    const legacy = message({
      theme: 'light',
      document: {
        pages: {
          home: { blocks: [{ id: 'text', type: 'text', props: { content: 'Legacy' } }] },
        },
      },
    })

    expect(getPreviewPage(legacy, 0)?.page.schemaVersion).toBe(1)
    expect(getPreviewPage({ ...message(), theme: 'system' }, 0)).toBeNull()
  })

  it('returns null when a page cannot be parsed', () => {
    const invalid = message({
      document: {
        pages: {
          home: { blocks: [{ id: 'broken', type: 'title', props: 'not-an-object' }] },
        },
      },
    })

    expect(getPreviewPage(invalid, 0)).toBeNull()
  })
})


