import { describe, expect, it } from 'vitest'
import { diffPageSchemas, isEmptyDiff } from './diff'

/** 最小可对比 schema：region → nodes（支持一层容器）。 */
function schema(options: {
  themeRef?: string
  target?: string[]
  pageMeta?: Record<string, unknown>
  nodes: Array<Record<string, unknown>>
}): Record<string, unknown> {
  return {
    schemaVersion: '3.2',
    pageKey: 'home',
    target: options.target ?? ['h5'],
    pageMeta: { title: '校园首页', templateKey: 'campus-home-v1', ...(options.pageMeta ?? {}) },
    ...(options.themeRef ? { themeRef: options.themeRef } : {}),
    regions: [{ id: 'r1', layout: { type: 'stack' }, nodes: options.nodes }],
  }
}

const text = (id: string, content = 'hi'): Record<string, unknown> => ({
  id, componentType: 'text', componentVersion: '1.0.0', props: { content }, style: {},
})

describe('diffPageSchemas：修订对比', () => {
  it('同一份文档无差异', () => {
    const doc = schema({ nodes: [text('a')] })
    expect(isEmptyDiff(diffPageSchemas(doc, doc))).toBe(true)
  })

  it('节点新增、删除、修改各自归位', () => {
    const before = schema({ nodes: [text('a', '旧'), text('b')] })
    const after = schema({ nodes: [text('a', '新'), text('c')] })
    const diff = diffPageSchemas(before, after)

    expect(diff.nodesChanged).toEqual(['a'])
    expect(diff.nodesAdded).toEqual(['c'])
    expect(diff.nodesRemoved).toEqual(['b'])
    expect(isEmptyDiff(diff)).toBe(false)
  })

  /**
   * 关键守护：父节点指纹必须排除 children。
   * 若把 children 算进去，改一个叶子会让整条祖先链都标"已修改"——运营看到"改了 5 个节点"
   * 其实只动了一个，摘要直接失真。
   */
  it('子节点变化不会把父容器标成已修改', () => {
    const container = (childContent: string): Record<string, unknown> => ({
      id: 'box',
      componentType: 'container',
      componentVersion: '1.0.0',
      props: {},
      style: {},
      nodes: [text('inner', childContent)],
    })
    const before = schema({ nodes: [container('旧')] })
    const after = schema({ nodes: [container('新')] })
    const diff = diffPageSchemas(before, after)

    expect(diff.nodesChanged).toEqual(['inner'])
    expect(diff.nodesChanged).not.toContain('box')
  })

  it('键序不同不算变化（避免解析路径差异造成假阳性）', () => {
    const before = { schemaVersion: '3.0', pageKey: 'home', pageMeta: { title: 'x' }, regions: [] }
    const after = { regions: [], pageMeta: { title: 'x' }, pageKey: 'home', schemaVersion: '3.0' }
    expect(isEmptyDiff(diffPageSchemas(before, after))).toBe(true)
  })

  it('页面级设置变化按语义项列出（不是字段路径）', () => {
    const before = schema({ nodes: [text('a')], themeRef: 'theme-campus-default-v1' })
    const after = schema({
      nodes: [text('a')],
      themeRef: 'theme-campus-night-v1',
      target: ['h5', 'mini-program'],
      pageMeta: { pageBackground: '#14161c', share: { title: '分享' } },
    })
    const diff = diffPageSchemas(before, after)

    expect(diff.settingsChanged).toEqual(['themeRef', 'target', 'pageBackground', 'share'])
    expect(diff.nodesAdded).toEqual([])
    expect(diff.nodesRemoved).toEqual([])
    expect(diff.nodesChanged).toEqual([])
  })

  /**
   * 回归：settingsChangedOf 此前漏比 pageMeta.route（与 templateKey）——
   * 纯路由变更会被误判为"无差异"（isEmptyDiff=true），面板不显示任何改动。
   */
  it('仅 route 变化不是空差异，settingsChanged 列出 route', () => {
    const before = schema({ nodes: [text('a')] })
    const after = schema({ nodes: [text('a')], pageMeta: { route: { h5: '/new-path' } } })
    const diff = diffPageSchemas(before, after)
    expect(diff.settingsChanged).toEqual(['route'])
    expect(isEmptyDiff(diff)).toBe(false)
  })

  it('区域数量变化单独计入', () => {
    const before = schema({ nodes: [] })
    const after = { ...schema({ nodes: [] }), regions: [{ id: 'r1', nodes: [] }, { id: 'r2', nodes: [] }] }
    const diff = diffPageSchemas(before, after)
    expect(diff.regionCountBefore).toBe(1)
    expect(diff.regionCountAfter).toBe(2)
    expect(isEmptyDiff(diff)).toBe(false)
  })

  it('非对象/缺 regions 的输入不崩（历史修订可能来自旧结构）', () => {
    expect(() => diffPageSchemas(null, undefined)).not.toThrow()
    const diff = diffPageSchemas('not-json', 42)
    expect(diff.nodesAdded).toEqual([])
    expect(diff.regionCountBefore).toBe(0)
    expect(isEmptyDiff(diff)).toBe(true)
  })
})
