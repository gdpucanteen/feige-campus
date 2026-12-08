/**
 * 文档核心 · 多选 / 对齐分布 / 批量操作测试。
 *
 * 这一族能力（对标 Figma/Webflow 的多选几何动线）此前完全没有，
 * 故单列一份 spec：几何运算的边界（同父、绝对定位、≥3 分布）必须逐条钉住，
 * 否则"对齐到错误的父级"这类缺陷会静默改坏文档。
 */
import { describe, expect, it } from 'vitest'
import { useLowcodeDocument } from './useLowcodeDocument'

type Editor = ReturnType<typeof useLowcodeDocument>

function freshEditor(): Editor {
  return useLowcodeDocument()
}

function styleOf(editor: Editor, id: string): Record<string, unknown> {
  const located = editor.locateNode(id)
  if (!located) throw new Error(`节点不存在：${id}`)
  return (located.node.style ?? {}) as Record<string, unknown>
}

/** 造一个自由定位容器，内含 n 个可定位子节点（left/top/width/height 齐备）。 */
function absoluteContainer(editor: Editor, n: number): { containerId: string; ids: string[] } {
  editor.instantiateFromTemplate('campus-home-v1')
  editor.addNode('container')
  const containerId = editor.selectedNodeId.value!
  editor.updateNodeProps(containerId, 'direction', 'absolute')
  const ids: string[] = []
  for (let i = 0; i < n; i += 1) {
    editor.addNode('spacer', null, null, containerId)
    const id = editor.selectedNodeId.value!
    editor.updateNodeStyle(id, 'left', 10 * (i + 1))
    editor.updateNodeStyle(id, 'top', 10 * (i + 1))
    editor.updateNodeStyle(id, 'width', 50)
    editor.updateNodeStyle(id, 'height', 30)
    ids.push(id)
  }
  return { containerId, ids }
}

describe('文档核心 · 多选与几何', () => {
  it('selectNode：additive 加选与反选，主选中跟随集合末位', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 3)
    editor.selectNode(ids[0]!)
    expect(editor.selectedNodeIds.value).toEqual([ids[0]])
    editor.selectNode(ids[1]!, true)
    expect(editor.selectedNodeIds.value).toEqual([ids[0], ids[1]])
    expect(editor.selectedNodeId.value).toBe(ids[1])
    // 再次加选同一节点 = 反选
    editor.selectNode(ids[1]!, true)
    expect(editor.selectedNodeIds.value).toEqual([ids[0]])
    expect(editor.selectedNodeId.value).toBe(ids[0])
    // 非加选：收敛为单选
    editor.selectNode(ids[2]!)
    expect(editor.selectedNodeIds.value).toEqual([ids[2]])
  })

  it('selectNode：目标不存在时不动选中态', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 1)
    editor.selectNode(ids[0]!)
    editor.selectNode('ghost-node')
    expect(editor.selectedNodeIds.value).toEqual([ids[0]])
  })

  it('clearSelection / selectAll', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 2)
    editor.selectNode(ids[0]!)
    editor.clearSelection()
    expect(editor.selectedNodeIds.value).toEqual([])
    expect(editor.selectedNodeId.value).toBeNull()
    editor.selectAll()
    expect(editor.selectedNodeIds.value.length).toBeGreaterThan(ids.length)
    expect(editor.selectedNodeId.value).toBe(editor.selectedNodeIds.value.at(-1))
  })

  it('selectionGeometry：同父绝对定位才可对齐，≥3 才可分布', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 3)
    editor.selectNode(ids[0]!)
    editor.selectNode(ids[1]!, true)
    expect(editor.selectionGeometry.value.canAlignHorizontal).toBe(true)
    expect(editor.selectionGeometry.value.canDistribute).toBe(false)
    editor.selectNode(ids[2]!, true)
    expect(editor.selectionGeometry.value.canDistribute).toBe(true)
  })

  it('selectionGeometry：混合父级一律禁用（不悄悄只对齐一部分）', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 1)
    editor.addNode('spacer') // 顶层节点（父级 = 区域）
    const topLevelId = editor.selectedNodeId.value!
    editor.updateNodeStyle(topLevelId, 'left', 5)
    editor.updateNodeStyle(topLevelId, 'top', 5)
    editor.selectNode(ids[0]!)
    editor.selectNode(topLevelId, true)
    expect(editor.selectionGeometry.value.canAlignHorizontal).toBe(false)
  })
})

describe('文档核心 · 对齐与分布', () => {
  it('alignSelected：left 对齐到最小左边界', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 2)
    editor.updateNodeStyle(ids[0]!, 'left', 100)
    editor.updateNodeStyle(ids[1]!, 'left', 40)
    editor.selectNode(ids[0]!)
    editor.selectNode(ids[1]!, true)
    expect(editor.alignSelected('left')).toBe(true)
    expect(styleOf(editor, ids[0]!).left).toBe(40)
    expect(styleOf(editor, ids[1]!).left).toBe(40)
  })

  it('alignSelected：right 对齐到最大右边界（宽度参与）', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 2)
    editor.updateNodeStyle(ids[0]!, 'left', 100)
    editor.updateNodeStyle(ids[1]!, 'left', 40)
    editor.selectNode(ids[0]!)
    editor.selectNode(ids[1]!, true)
    // 宽度同为 50 → 右边界 max(150, 90) = 150 → left 归到 150-50=100
    expect(editor.alignSelected('right')).toBe(true)
    expect(styleOf(editor, ids[0]!).left).toBe(100)
    expect(styleOf(editor, ids[1]!).left).toBe(100)
  })

  it('alignSelected：不同父级返回 false 且不改文档', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 1)
    editor.addNode('spacer')
    const topLevelId = editor.selectedNodeId.value!
    editor.updateNodeStyle(topLevelId, 'left', 5)
    editor.updateNodeStyle(topLevelId, 'top', 5)
    editor.selectNode(ids[0]!)
    editor.selectNode(topLevelId, true)
    expect(editor.alignSelected('left')).toBe(false)
    expect(styleOf(editor, topLevelId).left).toBe(5)
  })

  it('alignSelected：值未变化时返回 false（不产生空撤销记录）', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 2)
    editor.updateNodeStyle(ids[0]!, 'left', 40)
    editor.updateNodeStyle(ids[1]!, 'left', 40)
    editor.selectNode(ids[0]!)
    editor.selectNode(ids[1]!, true)
    expect(editor.alignSelected('left')).toBe(false)
  })

  it('distributeSelected：≥3 个节点首尾不动、中间等距；2 个返回 false', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 3)
    editor.updateNodeStyle(ids[0]!, 'left', 0)
    editor.updateNodeStyle(ids[1]!, 'left', 30)
    editor.updateNodeStyle(ids[2]!, 'left', 100)
    editor.selectNode(ids[0]!)
    editor.selectNode(ids[1]!, true)
    expect(editor.distributeSelected('h')).toBe(false) // 只有 2 个
    editor.selectNode(ids[2]!, true)
    expect(editor.distributeSelected('h')).toBe(true)
    expect(styleOf(editor, ids[0]!).left).toBe(0)
    expect(styleOf(editor, ids[1]!).left).toBe(50)
    expect(styleOf(editor, ids[2]!).left).toBe(100)
  })

  it('nudgeSelected：对可定位节点整体偏移，一次提交可撤销', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 2)
    editor.updateNodeStyle(ids[0]!, 'left', 10)
    editor.updateNodeStyle(ids[0]!, 'top', 10)
    editor.selectNode(ids[0]!)
    expect(editor.nudgeSelected(5, -3)).toBe(true)
    expect(styleOf(editor, ids[0]!).left).toBe(15)
    expect(styleOf(editor, ids[0]!).top).toBe(7)
    editor.undo()
    expect(styleOf(editor, ids[0]!).left).toBe(10)
  })

  it('nudgeSelected：负方向微调在下界 0 兜住，不写负坐标（AD-5）', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 1)
    editor.updateNodeStyle(ids[0]!, 'left', 3)
    editor.updateNodeStyle(ids[0]!, 'top', 2)
    editor.selectNode(ids[0]!)
    expect(editor.nudgeSelected(-10, -10)).toBe(true)
    expect(styleOf(editor, ids[0]!).left).toBe(0)
    expect(styleOf(editor, ids[0]!).top).toBe(0)
  })

  it('nudgeSelected：零位移不产生变更', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 1)
    editor.selectNode(ids[0]!)
    expect(editor.nudgeSelected(0, 0)).toBe(false)
  })
})

describe('文档核心 · 批量操作', () => {
  it('removeSelected：批量删除并清空选中', () => {
    const editor = freshEditor()
    const { containerId, ids } = absoluteContainer(editor, 3)
    editor.selectNode(ids[0]!)
    editor.selectNode(ids[1]!, true)
    expect(editor.removeSelected()).toBe(true)
    expect(editor.locateNode(ids[0]!)).toBeNull()
    expect(editor.locateNode(ids[1]!)).toBeNull()
    expect(editor.locateNode(ids[2]!)).not.toBeNull()
    expect(editor.selectedNodeIds.value).toEqual([])
    expect(editor.locateNode(containerId)).not.toBeNull()
  })

  it('removeSelected：空选区返回 false', () => {
    const editor = freshEditor()
    absoluteContainer(editor, 1)
    editor.clearSelection()
    expect(editor.removeSelected()).toBe(false)
  })

  it('duplicateSelected：逐个生成副本、选区接管全部副本、子树 id 不冲突', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 2)
    editor.selectNode(ids[0]!)
    editor.selectNode(ids[1]!, true)
    expect(editor.duplicateSelected()).toBe(true)
    expect(editor.selectedNodeIds.value).toEqual([`${ids[0]}-copy`, `${ids[1]}-copy`])
    expect(editor.locateNode(`${ids[0]}-copy`)).not.toBeNull()
    expect(editor.locateNode(`${ids[1]}-copy`)).not.toBeNull()
  })

  it('duplicateSelected：空选区返回 false', () => {
    const editor = freshEditor()
    absoluteContainer(editor, 1)
    editor.clearSelection()
    expect(editor.duplicateSelected()).toBe(false)
  })

  it('siblingBounds / nodeParentInfo：供上下文菜单判定可用性', () => {
    const editor = freshEditor()
    const { containerId, ids } = absoluteContainer(editor, 2)
    expect(editor.siblingBounds(ids[0]!)).toEqual({ canMoveUp: false, canMoveDown: true })
    expect(editor.siblingBounds(ids[1]!)).toEqual({ canMoveUp: true, canMoveDown: false })
    expect(editor.nodeParentInfo(ids[0]!)).toEqual({ parentId: containerId, parentIsRegion: false })
    const topLevel = editor.nodeSummaries.value[0]!.nodes[0]!.id
    expect(editor.nodeParentInfo(topLevel)?.parentIsRegion).toBe(true)
    expect(editor.siblingBounds('ghost-node')).toEqual({ canMoveUp: false, canMoveDown: false })
    expect(editor.nodeParentInfo('ghost-node')).toBeNull()
  })

  it('撤销可整体回退一次批量删除', () => {
    const editor = freshEditor()
    const { ids } = absoluteContainer(editor, 2)
    editor.selectNode(ids[0]!)
    editor.selectNode(ids[1]!, true)
    editor.removeSelected()
    expect(editor.locateNode(ids[0]!)).toBeNull()
    editor.undo()
    expect(editor.locateNode(ids[0]!)).not.toBeNull()
    expect(editor.locateNode(ids[1]!)).not.toBeNull()
  })
})
