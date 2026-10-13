import { describe, expect, it } from 'vitest'
import { buildContextMenu, contextMenuPosition, multiSelectGeometry } from './context-menu'
import type { ContextMenuCapabilities } from './context-menu'

function capabilities(overrides: Partial<ContextMenuCapabilities> = {}): ContextMenuCapabilities {
  return {
    kind: 'node',
    selectionCount: 1,
    hasClipboard: false,
    canMoveUp: true,
    canMoveDown: true,
    canSelectParent: true,
    canSelectRegion: true,
    canAlignHorizontal: false,
    canAlignVertical: false,
    canDistribute: false,
    ...overrides,
  }
}

function itemOf(id: string, overrides: Partial<ContextMenuCapabilities> = {}) {
  return buildContextMenu(capabilities(overrides)).find((item) => item.id === id)!
}

describe('buildContextMenu', () => {
  it('恒返回全量结构（16 项），不适用项置灰而非隐藏', () => {
    const items = buildContextMenu(capabilities())
    expect(items).toHaveLength(16)
    // 剪贴板为空 → 粘贴置灰，但仍在列表里
    expect(itemOf('paste')).toMatchObject({ disabled: true })
  })

  it('分组分隔线：仅每组首项（且非第一组）带 dividerBefore', () => {
    const items = buildContextMenu(capabilities({ hasClipboard: true }))
    const dividers = items.filter((item) => item.dividerBefore).map((item) => item.id)
    expect(dividers).toEqual(['move-up', 'align-left', 'select-parent'])
  })

  it('节点单选：复制/副本/删除/排序/层级导航可用', () => {
    expect(itemOf('copy').disabled).toBe(false)
    expect(itemOf('duplicate').disabled).toBe(false)
    expect(itemOf('remove')).toMatchObject({ disabled: false, danger: true })
    expect(itemOf('move-up').disabled).toBe(false)
    expect(itemOf('select-parent').disabled).toBe(false)
    expect(itemOf('select-region').disabled).toBe(false)
  })

  it('区域目标：结构操作与排序全部置灰，只保留粘贴', () => {
    const items = buildContextMenu(capabilities({ kind: 'region', hasClipboard: true }))
    expect(itemOf('copy', { kind: 'region' }).disabled).toBe(true)
    expect(itemOf('remove', { kind: 'region' }).disabled).toBe(true)
    expect(itemOf('move-up', { kind: 'region' }).disabled).toBe(true)
    expect(itemOf('paste', { kind: 'region', hasClipboard: true }).disabled).toBe(false)
    expect(items.find((item) => item.id === 'paste')!.disabled).toBe(false)
  })

  it('多选：复制/副本/删除可用，但排序与层级导航置灰（无单一目标）', () => {
    const multi = { selectionCount: 3, canAlignHorizontal: true, canAlignVertical: true, canDistribute: true }
    expect(itemOf('copy', multi).disabled).toBe(false)
    expect(itemOf('remove', multi).disabled).toBe(false)
    expect(itemOf('move-up', multi).disabled).toBe(true)
    expect(itemOf('move-top', multi).disabled).toBe(true)
    expect(itemOf('select-parent', multi).disabled).toBe(true)
  })

  it('对齐/分布随几何能力位放行', () => {
    const alignOnly = { selectionCount: 2, canAlignHorizontal: true, canAlignVertical: true }
    expect(itemOf('align-left', alignOnly).disabled).toBe(false)
    expect(itemOf('distribute-h', alignOnly).disabled).toBe(true) // 2 个不足以分布
    expect(itemOf('distribute-h', { ...alignOnly, canDistribute: true }).disabled).toBe(false)
  })

  it('复制/粘贴/删除的文案键前缀统一为 contextMenu.*', () => {
    for (const item of buildContextMenu(capabilities())) {
      expect(item.labelKey.startsWith('contextMenu.')).toBe(true)
    }
  })
})

describe('contextMenuPosition', () => {
  const size = { width: 200, height: 320 }
  const viewport = { width: 1000, height: 800 }

  it('常规：点击点即左上角', () => {
    expect(contextMenuPosition({ x: 100, y: 120 }, size, viewport)).toEqual({ left: 100, top: 120 })
  })

  it('右下越界：向左上翻转', () => {
    expect(contextMenuPosition({ x: 950, y: 700 }, size, viewport)).toEqual({ left: 750, top: 380 })
  })

  it('负坐标：夹到 margin', () => {
    expect(contextMenuPosition({ x: -20, y: -30 }, size, viewport)).toEqual({ left: 8, top: 8 })
  })

  it('视口比浮层还小：退化为 margin（不产生负坐标）', () => {
    const tiny = { width: 100, height: 100 }
    expect(contextMenuPosition({ x: 50, y: 50 }, size, tiny)).toEqual({ left: 8, top: 8 })
  })
})

describe('multiSelectGeometry', () => {
  it('少于 2 个：全禁用', () => {
    expect(multiSelectGeometry([{ parentId: 'r1', absolute: true }])).toEqual({
      canAlignHorizontal: false, canAlignVertical: false, canDistribute: false,
    })
  })

  it('同父绝对定位 2 个：可对齐、不可分布', () => {
    const result = multiSelectGeometry([
      { parentId: 'c1', absolute: true },
      { parentId: 'c1', absolute: true },
    ])
    expect(result).toEqual({ canAlignHorizontal: true, canAlignVertical: true, canDistribute: false })
  })

  it('同父绝对定位 3 个：可对齐且可分布', () => {
    const result = multiSelectGeometry([
      { parentId: 'c1', absolute: true },
      { parentId: 'c1', absolute: true },
      { parentId: 'c1', absolute: true },
    ])
    expect(result.canDistribute).toBe(true)
  })

  it('混合父级或非绝对定位：一律禁用（语义不成立）', () => {
    expect(multiSelectGeometry([
      { parentId: 'c1', absolute: true },
      { parentId: 'c2', absolute: true },
    ]).canAlignHorizontal).toBe(false)
    expect(multiSelectGeometry([
      { parentId: 'c1', absolute: true },
      { parentId: 'c1', absolute: false },
    ]).canAlignHorizontal).toBe(false)
  })
})
