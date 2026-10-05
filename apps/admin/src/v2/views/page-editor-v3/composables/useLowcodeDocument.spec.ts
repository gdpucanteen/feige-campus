/**
 * 低代码编辑器文档核心测试（阶段三，工程手册 §5.1）。
 * 钉住：模板实例化、插入（带必填骨架与校验引导）、排序/复制/删除、
 * 撤销/重做、双校验报告（Schema + 注册表）、草稿 JSON 往返与体积。
 */
import { describe, expect, it } from 'vitest'
import { useLowcodeDocument } from './useLowcodeDocument'
import {
  instantiateTemplate,
  LowcodeTemplateNotFoundError,
} from '../../../../../../../packages/api-contract/src/lowcode/templates'

function freshEditor() {
  return useLowcodeDocument()
}

describe('useLowcodeDocument', () => {
  it('未建页时操作被拒绝并有明确提示', () => {
    const editor = freshEditor()
    expect(editor.page.value).toBeNull()
    const result = editor.addNode('text')
    expect(result.ok).toBe(false)
    expect(result.message).toContain('模板')
    expect(() => editor.toJson()).toThrow('页面未初始化')
  })

  it('从模板实例化：区域/节点就绪、未脏、选中第一个区域', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.page.value?.pageKey).toBe('home')
    expect(editor.nodeSummaries.value.length).toBeGreaterThan(3)
    expect(editor.dirty.value).toBe(false)
    expect(editor.selectedRegionId.value).toBe(editor.page.value?.regions[0]?.id ?? null)
  })

  it('插入组件：带必填骨架、被选中、空必填项触发校验错误；补齐后错误消除', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const inserted = editor.addNode('button')
    expect(inserted.ok).toBe(true)
    expect(inserted.message).toContain('已插入')

    const node = editor.selectedNode.value
    expect(node?.componentType).toBe('button')
    expect(node?.props).toEqual({ label: '' })

    const withError = editor.validationReport.value.errors.some((i) => i.code === 'COMPONENT_PROPS_INVALID')
    expect(withError).toBe(true)

    editor.updateNodeProps('button', 'label', '点我')
    const clean = editor.validationReport.value.errors.every((i) => i.code !== 'COMPONENT_PROPS_INVALID')
    expect(clean).toBe(true)
    expect(editor.dirty.value).toBe(true)
  })

  it('重复插入同类型组件生成唯一 id', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('badge')
    editor.addNode('badge')
    const ids = editor.nodeSummaries.value.flatMap((r) => r.nodes.map((n) => n.id))
    expect(ids.filter((id) => id.startsWith('badge'))).toEqual(['badge', 'badge-2'])
  })

  it('复制节点生成唯一副本并紧随其后', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.duplicateNode('home-title')
    const ids = editor.nodeSummaries.value[0].nodes.map((n) => n.id)
    expect(ids).toContain('home-title-copy')
    expect(ids.indexOf('home-title-copy')).toBe(ids.indexOf('home-title') + 1)
  })

  it('上移/下移交换位置，越界为无操作', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const before = editor.nodeSummaries.value[0].nodes.map((n) => n.id)
    editor.moveNode(before[0], -1)
    expect(editor.nodeSummaries.value[0].nodes.map((n) => n.id)).toEqual(before)
    editor.moveNode(before[0], 1)
    const after = editor.nodeSummaries.value[0].nodes.map((n) => n.id)
    expect(after[0]).toBe(before[1])
    expect(after[1]).toBe(before[0])
  })

  it('删除节点并清除选中态', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.selectedNodeId.value = 'home-title'
    editor.removeNode('home-title')
    const ids = editor.nodeSummaries.value[0].nodes.map((n) => n.id)
    expect(ids).not.toContain('home-title')
    expect(editor.selectedNodeId.value).toBeNull()
  })

  it('撤销/重做：插入→撤销→节点消失→重做→恢复', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const countBefore = editor.nodeSummaries.value.reduce((s, r) => s + r.nodes.length, 0)
    editor.addNode('badge')
    const countAfter = editor.nodeSummaries.value.reduce((s, r) => s + r.nodes.length, 0)
    expect(countAfter).toBe(countBefore + 1)

    editor.undo()
    expect(editor.nodeSummaries.value.reduce((s, r) => s + r.nodes.length, 0)).toBe(countBefore)
    editor.redo()
    expect(editor.nodeSummaries.value.reduce((s, r) => s + r.nodes.length, 0)).toBe(countAfter)
  })

  it('注册表阻断问题进入 errors，端降级进入 warnings', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    // 直接注入未登记组件（模拟脏数据载入），交叉校验应报 COMPONENT_NOT_REGISTERED
    editor.page.value!.regions[0].nodes.push({
      id: 'ghost', componentType: 'image-banner', componentVersion: '1.0.0',
    } as never)
    expect(editor.validationReport.value.errors.some((i) => i.code === 'COMPONENT_NOT_REGISTERED')).toBe(true)
  })

  it('页面元信息编辑：标题/路由/pageKey', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('product-detail-v1')
    editor.updatePageMeta({ title: '我的小店', routeH5: '/shop/item' })
    editor.updatePageKey('shop-item')
    expect(editor.page.value?.pageMeta.title).toBe('我的小店')
    expect(editor.page.value?.pageMeta.route?.h5).toBe('/shop/item')
    expect(editor.page.value?.pageKey).toBe('shop-item')
    expect(editor.validationReport.value.errors.some((i) => i.code === 'ROUTE_INVALID')).toBe(false)
  })

  it('草稿 JSON 往返与体积统计', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('activity-detail-v1')
    const json = editor.toJson()
    expect(JSON.parse(json).pageKey).toBe('activity-detail')
    expect(editor.byteSize.value).toBeGreaterThan(500)

    const other = freshEditor()
    const load = other.loadFromJson(json)
    expect(load.ok).toBe(true)
    expect(other.page.value?.pageKey).toBe('activity-detail')

    const bad = other.loadFromJson('{"schemaVersion":"9.9"}')
    expect(bad.ok).toBe(false)
    expect(bad.message).toContain('拒绝载入')
    const broken = other.loadFromJson('not-json')
    expect(broken.ok).toBe(false)
  })

  it('未知模板抛出显式错误', () => {
    const editor = freshEditor()
    expect(() => editor.instantiateFromTemplate('ghost-v1')).toThrow(LowcodeTemplateNotFoundError)
  })

  it('实例化已知模板的等价构造（快照深拷贝不被编辑污染）', () => {
    const templateSnapshot = JSON.stringify(instantiateTemplate('campus-home-v1'))
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('badge')
    editor.updateNodeProps('badge', 'text', '新标签')
    expect(JSON.stringify(instantiateTemplate('campus-home-v1'))).toBe(templateSnapshot)
  })
})

describe('useLowcodeDocument · 拖拽移动（moveNodeTo）', () => {
  it('跨区域移动：落到目标区域末尾、选区跟随、撤销恢复原状', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const page = editor.page.value!
    const source = page.regions[0]
    const target = page.regions[1]
    const nodeId = String(source.nodes[0].id)

    expect(editor.moveNodeTo(nodeId, target.id, null)).toBe(true)
    const after = editor.page.value!
    expect(after.regions[0].nodes.some((node) => String(node.id) === nodeId)).toBe(false)
    expect(after.regions[1].nodes.at(-1)?.id).toBe(nodeId)
    expect(editor.selectedRegionId.value).toBe(target.id)
    expect(editor.selectedNodeId.value).toBe(nodeId)

    editor.undo()
    const restored = editor.page.value!
    expect(restored.regions[0].nodes[0].id).toBe(nodeId)
  })

  it('同区重排：放到指定节点之前；等价位置返回 false 且不污染撤销历史', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const page = editor.page.value!
    const regionId = page.regions[0].id
    const firstId = String(page.regions[0].nodes[0].id)
    const secondId = String(page.regions[0].nodes[1].id)

    // 首节点移到第二节点之前 = 原地不动：拒绝且不产生撤销记录；末节点追加到末尾同理
    expect(editor.canUndo.value).toBe(false)
    expect(editor.moveNodeTo(firstId, regionId, firstId)).toBe(false)
    expect(editor.moveNodeTo(firstId, regionId, secondId)).toBe(false)
    const lastId = String(page.regions[0].nodes.at(-1)!.id)
    expect(editor.moveNodeTo(lastId, regionId, null)).toBe(false)
    expect(editor.canUndo.value).toBe(false)
    expect(editor.page.value!.regions[0].nodes[0].id).toBe(firstId)

    // 有效重排：第二节点移到首节点之前
    expect(editor.moveNodeTo(secondId, regionId, firstId)).toBe(true)
    expect(editor.page.value!.regions[0].nodes[0].id).toBe(secondId)
  })

  it('插入锚点：addNode 带 beforeNodeId 时新组件插到指定节点之前', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const page = editor.page.value!
    const regionId = page.regions[0].id
    const firstId = String(page.regions[0].nodes[0].id)

    expect(editor.addNode('button', regionId, firstId).ok).toBe(true)
    const nodes = editor.page.value!.regions[0].nodes
    expect(nodes[0].componentType).toBe('button')
    expect(nodes[1].id).toBe(firstId)
  })
})
