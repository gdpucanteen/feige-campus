import { describe, expect, it } from 'vitest'
import type { BlockData } from '@feige/page-renderer-schema'
import {
  DEFAULT_GLOBAL_TOKENS,
  DEFAULT_PAGE_KEY,
  createBlock,
  createInitialDocument,
  editableProps,
  normalizeDocument,
  snapshotKey,
} from './types'

describe('page editor document model', () => {
  it('creates a polished Chinese starter document', () => {
    const document = createInitialDocument()
    const home = document.pages[DEFAULT_PAGE_KEY]

    expect(home.settings?.navTitle).toBe('校园首页')
    expect(home.blocks[0]?.props.content).toBe('连接校园生活')
    expect(home.blocks[1]?.props.title).toBe('校园动态')
    expect(home.blocks[2]?.props.title).toBe('快捷服务')
    expect(document.global).toEqual(DEFAULT_GLOBAL_TOKENS)
  })

  it('normalizes malformed input without losing valid pages or global tokens', () => {
    const normalized = normalizeDocument({
      global: { primaryColor: '#123456', radius: 20 },
      pages: {
        home: { schemaVersion: 1, settings: { navTitle: '首页' }, blocks: [] },
        invalid: { blocks: [{ type: 'unknown' }] },
      },
    })

    expect(normalized.global.primaryColor).toBe('#123456')
    expect(normalized.global.radius).toBe(20)
    expect(normalized.global.accentColor).toBe(DEFAULT_GLOBAL_TOKENS.accentColor)
    expect(Object.keys(normalized.pages)).toEqual(['home'])
  })

  it('creates a unique block with safe defaults', () => {
    const first = createBlock('text')
    const second = createBlock('text')

    expect(first.id).not.toBe(second.id)
    expect(first.type).toBe('text')
    expect(first.props.content).toBe('请输入文本内容')
  })

  it('infers editable controls and excludes nested collection props', () => {
    const block = {
      id: 'grid-1',
      type: 'grid',
      props: {
        title: '快捷服务',
        columns: 4,
        bgColor: '#fff',
        showTitle: true,
        items: [{ text: '二手' }],
      },
    } as unknown as BlockData

    expect(editableProps(block)).toEqual(expect.arrayContaining([
      expect.objectContaining({ key: 'columns', kind: 'number' }),
      expect.objectContaining({ key: 'bgColor', kind: 'color' }),
      expect.objectContaining({ key: 'showTitle', kind: 'boolean' }),
    ]))
    expect(editableProps(block).some((prop) => prop.key === 'items')).toBe(false)
  })

  it('uses a single document key and a separate snapshot key namespace', () => {
    expect(snapshotKey()).toBe('feige-admin-page-editor:document')
    expect(snapshotKey('snapshots')).toBe('feige-admin-page-editor:snapshots')
  })
})
