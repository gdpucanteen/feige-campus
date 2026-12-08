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
import { LOWCODE_SCHEMA_LIMITS } from '../../../../../../../packages/api-contract/src/lowcode/page-schema-v3'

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

  /**
   * 历史步骤标签**只带 i18n 键，不带定稿文案**（与操作结果的 code 同口径）。
   * 为什么钉这条：标签直接渲染在编辑历史面板上，若核心层写死中文，
   * en/ja/tw 下整列历史都会显示简体中文——而语言包侧的四道门禁都是"从语言包出发"，
   * 看不出源码里根本没有引用这些键。
   */
  it('历史步骤标签携带 i18n 键（不是定稿中文），参数与回退原文一并给出', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('badge')
    editor.removeNode('badge')

    const entries = editor.historyEntries.value
    const codes = entries.map((e) => e.label.code)
    // 每个步骤都有键，且键属于 historySteps 命名空间（可被 check-editor-keys 门禁反查）
    expect(codes.every((c) => c.startsWith('historySteps.'))).toBe(true)
    expect(codes).toContain('historySteps.fromTemplate')
    expect(codes).toContain('historySteps.insert')
    expect(codes).toContain('historySteps.remove')

    // 参数化的标签：协议 key 作为参数传递（语言无关，不需要再本地化）
    const insertEntry = entries.find((e) => e.label.code === 'historySteps.insert')!
    expect(insertEntry.label.params).toEqual({ type: 'badge' })

    // 回退原文仍在（键未命中语言包时用它兜底，绝不把裸键漏到界面上）
    const removeEntry = entries.find((e) => e.label.code === 'historySteps.remove')!
    expect(removeEntry.label.text).toBe('删除节点')

    // 初始状态也有键，不是 '初始状态' 这种写死文案
    expect(entries[0].label.code).toBe('historySteps.fromTemplate')
    expect(entries[0].label.text).toBe('从模板新建')
  })

  it('复制节点生成唯一副本并紧随其后，选中态接管到副本', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.duplicateNode('home-title')
    const ids = editor.nodeSummaries.value[0].nodes.map((n) => n.id)
    expect(ids).toContain('home-title-copy')
    expect(ids.indexOf('home-title-copy')).toBe(ids.indexOf('home-title') + 1)
    // 复制后选中新副本：用户紧接着改副本文案/拖位是主路径
    expect(editor.selectedNodeId.value).toBe('home-title-copy')
  })

  it('剪贴板：空剪贴板粘贴被拒；复制→粘贴生成独立子树（id 重生成、props 深拷贝互不影响）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    // 空剪贴板直接粘贴被拒
    const empty = editor.pasteNode(null, null, 'home-region')
    expect(empty.ok).toBe(false)
    expect(empty.message).toContain('剪贴板为空')

    // 复制容器节点 → 粘贴到同区域
    editor.copyNode('home-title')
    const pasted = editor.pasteNode(null, null, 'header-region')
    expect(pasted.ok).toBe(true)
    expect(pasted.nodeId).toBeDefined()
    const ids = editor.nodeSummaries.value[0].nodes.map((n) => n.id)
    expect(ids).toContain(pasted.nodeId!)
    // 子树/兄弟 id 不与剪贴板源冲突（pasteCloneTree 全量重生成）
    expect(new Set(ids).size).toBe(ids.length)

    // 深拷贝独立：改副本 props 不影响源节点
    editor.updateNodeProps(pasted.nodeId!, 'content', '副本内容')
    const source = editor.page.value!.regions[0].nodes.find((n) => n.id === 'home-title')!
    expect((source.props as { content: string }).content).not.toBe('副本内容')
    const copyNodeInDoc = editor.page.value!.regions[0].nodes.find((n) => n.id === pasted.nodeId)!
    expect((copyNodeInDoc.props as { content: string }).content).toBe('副本内容')

    // 撤销链：第一步回退 props 修改（副本仍在），第二步移除粘贴副本（剪贴板仍可再粘贴，Figma 式语义）
    editor.undo()
    expect(editor.nodeSummaries.value[0].nodes.some((n) => n.id === pasted.nodeId)).toBe(true)
    editor.undo()
    expect(editor.nodeSummaries.value[0].nodes.some((n) => n.id === pasted.nodeId)).toBe(false)
    const again = editor.pasteNode(null, null, 'header-region')
    expect(again.ok).toBe(true)
  })

  it('剪贴板：多选复制一次粘贴落两个副本，顺序与选中一致（AD-3）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const before = editor.page.value!.regions[0].nodes.map((n) => String(n.id))
    const copied = editor.copyNodes(before.slice(0, 2))
    expect(copied.ok).toBe(true)
    expect(copied.message).toContain('2 个节点')

    const pasted = editor.pasteNode(null, null, 'header-region')
    expect(pasted.ok).toBe(true)
    expect(pasted.nodeId).toBeDefined()
    const after = editor.page.value!.regions[0].nodes.map((n) => String(n.id))
    expect(after.length).toBe(before.length + 2)
    // 两个副本都插在锚点之后，id 不与任何现存节点冲突
    expect(new Set(after).size).toBe(after.length)
    expect(after).toEqual(expect.arrayContaining([pasted.nodeId!]))
    expect(editor.copyNodes([]).ok).toBe(false)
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

  /**
   * 历史面板跳转（restoreTo）回归：跳转后必须维持 `states = history + [page]` 不变量。
   * 旧实现 `page.value = history[index]` 只读不取——目标状态同时留在撤销栈与当前页，
   * 被复制成两份：历史面板多出一条同状态记录，且紧随的 undo/redo 标签错位（露出兜底"步骤 N"）。
   */
  it('restoreTo：跳转后历史/当前/重做形状正确，undo/redo 标签保持对齐', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const count0 = editor.nodeSummaries.value.reduce((s, r) => s + r.nodes.length, 0)
    const nodeCount = () => editor.nodeSummaries.value.reduce((s, r) => s + r.nodes.length, 0)
    // 4 次提交 → 共 5 个状态（history 4 + page 1），每次提交节点数 +1 便于区分状态
    for (let i = 0; i < 4; i += 1) editor.addNode('badge')
    expect(editor.historyEntries.value.length).toBe(5)
    expect(editor.historyEntries.value[4]?.current).toBe(true)
    expect(editor.canRedo.value).toBe(false)

    // 跳到状态 1（只有第一个 badge）：history=[s0]、page=s1、future=[s4,s3,s2]
    editor.restoreTo(1)
    expect(editor.historyEntries.value.length).toBe(2)
    expect(editor.historyEntries.value[1]?.current).toBe(true)
    expect(nodeCount()).toBe(count0 + 1)
    expect(editor.canUndo.value).toBe(true)
    expect(editor.canRedo.value).toBe(true)
    // 标签序列无兜底"步骤 N"（露出兜底说明 states 与 labels 失联）
    expect(editor.historyEntries.value.every((e) => e.label.code.startsWith('historySteps.'))).toBe(true)
    expect(editor.historyEntries.value.some((e) => /^步骤 \d+$/.test(e.label.text))).toBe(false)

    // 跳转后 undo 一步回到初始态（状态未被复制 ⇒ 不出现"重复页"），redo 按序走回
    editor.undo()
    expect(editor.historyEntries.value.length).toBe(1)
    expect(editor.historyEntries.value[0]?.current).toBe(true)
    expect(nodeCount()).toBe(count0)
    editor.redo()
    expect(nodeCount()).toBe(count0 + 1)
    expect(editor.historyEntries.value.length).toBe(2)
    editor.redo()
    expect(nodeCount()).toBe(count0 + 2)
    expect(editor.historyEntries.value.length).toBe(3)
    expect(editor.historyEntries.value[2]?.current).toBe(true)
    expect(editor.historyEntries.value.some((e) => /^步骤 \d+$/.test(e.label.text))).toBe(false)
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

  it('载入旧草稿时把 compatibility 抬到平台当前上限', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('activity-detail-v1')
    const legacy = JSON.parse(editor.toJson()) as {
      compatibility: { maxNodes: number; maxSchemaBytes: number }
    }
    legacy.compatibility.maxNodes = 300
    legacy.compatibility.maxSchemaBytes = 262144

    const other = freshEditor()
    const loaded = other.loadFromJson(JSON.stringify(legacy))
    expect(loaded.ok).toBe(true)
    expect(other.page.value?.compatibility.maxNodes).toBe(LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL)
    expect(other.page.value?.compatibility.maxSchemaBytes).toBe(LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES)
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

  it('连续修改同一节点同一属性合并为一条撤销记录（回归：颜色连改刷爆历史）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('badge')

    // 80 次同键连改超过 MAX_HISTORY(50)：若不合并，插入记录会被挤出历史
    for (let i = 0; i < 80; i += 1) {
      editor.updateNodeProps('badge', 'text', `t${i}`)
    }

    editor.undo()
    let nodes = editor.page.value!.regions.flatMap((r) => r.nodes)
    expect(nodes.some((n) => n.id === 'badge')).toBe(true)
    expect((nodes.find((n) => n.id === 'badge')!.props as { text: string }).text).toBe('')

    editor.undo()
    nodes = editor.page.value!.regions.flatMap((r) => r.nodes)
    expect(nodes.some((n) => n.id === 'badge')).toBe(false)
    expect(editor.canUndo.value).toBe(false)
  })

  it('值未变化不产生撤销记录；不同键之间不互相合并', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.canUndo.value).toBe(false)

    // 与模板当前值相同的写入不进历史
    editor.updateNodeProps('home-title', 'content', '飞鸽校园')
    editor.updateNodeStyle('home-title', 'color', 'token:primary')
    expect(editor.canUndo.value).toBe(false)

    editor.updateNodeProps('home-title', 'content', '改成新值')
    editor.updateNodeStyle('home-title', 'color', '#112233')
    expect(editor.canUndo.value).toBe(true)

    // 一次撤销只回退最近一次有效修改（样式），此前的属性修改保留
    editor.undo()
    const title = editor.page.value!.regions[0].nodes.find((n) => n.id === 'home-title')!
    expect(title.style?.color).toBe('token:primary')
    expect(title.props).toEqual({ content: '改成新值', lines: 1 })
  })

  it('目标不可达的粘贴既不入历史也不置脏（回归：commit 对 mutate 提前 return 仍入栈）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.copyNode('home-title').ok).toBe(true)
    expect(editor.canUndo.value).toBe(false)
    expect(editor.dirty.value).toBe(false)
    const baseline = editor.toJson()

    // 粘贴到已不存在的父容器：mutate 找不到目标数组、提前 return，文档一个字节都没变
    const failed = editor.pasteNode('no-such-container')
    expect(failed.ok).toBe(false)

    // 失败的操作不得留下撤销记录、不得点亮"未保存"
    expect(editor.canUndo.value).toBe(false)
    expect(editor.historyEntries.value.length).toBe(1)
    expect(editor.dirty.value).toBe(false)
    expect(editor.toJson()).toBe(baseline)
  })

  it('引用不存在的动作绑定失败：不留撤销记录、不置脏', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('button')
    expect(editor.canUndo.value).toBe(true)
    const stepsBefore = editor.historyEntries.value.length
    editor.markSaved()

    // 事件名必须真的在 button 白名单内，否则会在进入 commit 之前被拦下，测不到本条路径
    const failed = editor.bindNodeEvent('button', 'tap', { id: 'ghost-action' })
    expect(failed.ok).toBe(false)
    expect(failed.code).toBe('messages.actionNotFound')

    expect(editor.historyEntries.value.length).toBe(stepsBefore)
    expect(editor.dirty.value).toBe(false)
  })

  it('保存后同键微调可一步撤销回保存点（回归：markSaved 未清合并键导致撤销跨过保存点）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    // 改颜色 → 保存 → 继续拖同一颜色滑块（同键合并链不推历史）
    editor.updateNodeStyle('home-title', 'color', '#111111')
    editor.markSaved()
    const savedJson = editor.toJson()

    editor.updateNodeStyle('home-title', 'color', '#222222')
    editor.updateNodeStyle('home-title', 'color', '#333333')
    expect(editor.dirty.value).toBe(true)

    // 一步撤销应回到保存时刻（#111111），而不是跨过保存点回到模板初始 token:primary
    editor.undo()
    const title = editor.page.value!.regions[0].nodes.find((n) => n.id === 'home-title')!
    expect(title.style?.color).toBe('#111111')
    expect(editor.toJson()).toBe(savedJson)
    expect(editor.dirty.value).toBe(false)
  })

  it('条件显隐（visibleWhen）：白名单守卫拒绝非法入参；合法条件落档、清除恢复常显', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    // 白名单守卫：非法 operator / eq 缺值 / 坏 fieldPath —— 拒绝且不改文档
    expect(editor.updateNodeVisibleWhen('home-title', { fieldPath: 'state', operator: 'bogus' }).ok).toBe(false)
    expect(editor.updateNodeVisibleWhen('home-title', { fieldPath: 'state', operator: 'eq' }).ok).toBe(false)
    expect(editor.updateNodeVisibleWhen('home-title', { fieldPath: 'has space', operator: 'exists' }).ok).toBe(false)
    expect(editor.updateNodeVisibleWhen('home-title', { fieldPath: 'state', operator: 'exists', value: 'x' }).ok).toBe(false)
    expect(editor.page.value!.regions[0].nodes.find((n) => n.id === 'home-title')!.visibleWhen ?? null).toBeNull()
    expect(editor.canUndo.value).toBe(false)

    // 合法条件落档（eq 带值），再改 ne、清除
    expect(editor.updateNodeVisibleWhen('home-title', { fieldPath: 'state', operator: 'eq', value: 'PUBLISHED' }).ok).toBe(true)
    let condition = editor.page.value!.regions[0].nodes.find((n) => n.id === 'home-title')!.visibleWhen as Record<string, unknown>
    expect(condition).toEqual({ fieldPath: 'state', operator: 'eq', value: 'PUBLISHED' })

    expect(editor.updateNodeVisibleWhen('home-title', { fieldPath: 'items.state', operator: 'ne', value: 'HIDDEN' }).ok).toBe(true)
    condition = editor.page.value!.regions[0].nodes.find((n) => n.id === 'home-title')!.visibleWhen as Record<string, unknown>
    expect(condition).toEqual({ fieldPath: 'items.state', operator: 'ne', value: 'HIDDEN' })

    // 清除恢复常显（visibleWhen=null）
    expect(editor.updateNodeVisibleWhen('home-title', null).ok).toBe(true)
    expect(editor.page.value!.regions[0].nodes.find((n) => n.id === 'home-title')!.visibleWhen ?? null).toBeNull()
  })

  it('交易关键组件禁止挂 visibleWhen：编辑器本地即拒绝；解条件仍放行', () => {
    // 报名入口 / 登录闸门 / 购买入口是交易关键组件：挂了会「预检通过、线上入口消失」，
    // 与服务端 LowcodeSchemaPrecheck / 契约 TRANSACTION_CRITICAL_COMPONENT_TYPES 同口径，编辑器先拦
    const cases: Array<[template: string, nodeId: string]> = [
      ['activity-detail-v1', 'activity-signup'],
      ['activity-detail-v1', 'activity-gate'],
      ['product-detail-v1', 'purchase-entry'],
    ]
    for (const [templateKey, nodeId] of cases) {
      const editor = freshEditor()
      editor.instantiateFromTemplate(templateKey)
      const denied = editor.updateNodeVisibleWhen(nodeId, { fieldPath: 'state', operator: 'eq', value: 'CLOSED' })
      expect(denied.ok, `${templateKey}/${nodeId} 应被拒绝`).toBe(false)
      expect(denied.code).toBe('messages.transactionCriticalHidden')
      const region = editor.page.value!.regions.find((r) => r.nodes.some((n) => String(n.id) === nodeId))!
      expect(region.nodes.find((n) => String(n.id) === nodeId)!.visibleWhen ?? null).toBeNull()
      // 解条件（null）恒放行：历史脏文档能被就地修好再发布
      expect(editor.updateNodeVisibleWhen(nodeId, null).ok).toBe(true)
      expect(editor.canUndo.value).toBe(false)
    }
  })

  it('结构共享历史：不同节点的编辑互不污染早前快照', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('badge')
    editor.updateNodeProps('badge', 'text', '徽标A')
    editor.updateNodeProps('home-title', 'content', '标题B')

    editor.undo()
    const find = (id: string) => editor.page.value!.regions.flatMap((r) => r.nodes).find((n) => n.id === id)!
    // 回退 home-title 编辑：早前 badge 的修改仍在（快照未被 COW 就地修改污染）
    expect(find('home-title').props).toEqual({ content: '飞鸽校园', contentI18nKey: 'mini.lcTxt.feige-campus', lines: 1 })
    expect(find('badge').props).toEqual({ text: '徽标A' })

    editor.undo()
    expect(find('badge').props).toEqual({ text: '' })

    // 第三次撤销回到插入前（模板态）
    editor.undo()
    expect(editor.page.value!.regions.flatMap((r) => r.nodes).some((n) => n.id === 'badge')).toBe(false)
    expect(editor.canUndo.value).toBe(false)
  })

  it('撤销回已保存状态时 dirty 归零，重做离开快照则再次置脏', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.dirty.value).toBe(false)

    editor.updatePageMeta({ title: '第一次修改' })
    expect(editor.dirty.value).toBe(true)
    editor.markSaved()
    expect(editor.dirty.value).toBe(false)

    editor.updatePageMeta({ title: '第二次修改' })
    expect(editor.dirty.value).toBe(true)
    editor.undo()
    expect(editor.page.value?.pageMeta.title).toBe('第一次修改')
    expect(editor.dirty.value).toBe(false)
    editor.redo()
    expect(editor.page.value?.pageMeta.title).toBe('第二次修改')
    expect(editor.dirty.value).toBe(true)
  })
})

describe('useLowcodeDocument · 事件与动作编排', () => {
  it('新建动作+绑定事件一次提交：撤销一步全退', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const result = editor.bindNodeEvent('entry-activity', 'tap', { actionType: 'share', config: { title: '分享活动' } })
    expect(result.ok).toBe(true)
    expect(result.actionId).toBe('share')

    const node = editor.page.value!.regions.flatMap((r) => r.nodes).find((n) => n.id === 'entry-activity')!
    expect(node.events?.some((e) => e.event === 'tap' && String(e.actionId) === 'share')).toBe(true)
    expect(editor.pageActions.value.some((a) => String(a.id) === 'share')).toBe(true)

    editor.undo()
    expect(editor.pageActions.value.some((a) => String(a.id) === 'share')).toBe(false)
    const restored = editor.page.value!.regions.flatMap((r) => r.nodes).find((n) => n.id === 'entry-activity')!
    expect(restored.events?.some((e) => e.event === 'tap' && String(e.actionId) === 'go-activity')).toBe(true)
  })

  it('引用已有动作：只绑定不动动作本体；事件不在白名单被拒', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const before = JSON.stringify(editor.pageActions.value)

    const result = editor.bindNodeEvent('entry-announcement', 'tap', { id: 'share-home' })
    expect(result.ok).toBe(true)
    expect(editor.pageActions.value.some((a) => String(a.id) === 'share')).toBe(false)
    expect(JSON.stringify(editor.pageActions.value)).toBe(before)

    const rejected = editor.bindNodeEvent('home-banner', 'long-press', { id: 'share-home' })
    expect(rejected.ok).toBe(false)
    expect(rejected.message).toContain('白名单')
  })

  it('upsertAction：新建生成唯一 id，编辑按 id 原位更新', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    const created = editor.upsertAction('open-modal', { title: '提示', content: '正文' })
    expect(created.ok).toBe(true)
    expect(created.actionId).toBe('open-modal')

    const second = editor.upsertAction('open-modal', { title: '第二弹', content: '' })
    expect(second.actionId).toBe('open-modal-2')

    const updated = editor.upsertAction('share', { title: '新分享标题' }, 'share-home')
    expect(updated.ok).toBe(true)
    const shareHome = editor.pageActions.value.find((a) => String(a.id) === 'share-home')
    expect(shareHome?.actionType).toBe('share')
    expect((shareHome?.config as Record<string, unknown>).title).toBe('新分享标题')
    // campus-home 模板现有 5 个原动作 + 1 个列表行绑定动作（go-activity-item），再新建 2 个
    expect(editor.pageActions.value).toHaveLength(8)
  })

  it('removeAction：被事件或 login-gate 续链引用时拒绝，无引用时可删', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    const created = editor.upsertAction('open-modal', { title: '提示' })
    expect(created.actionId).toBe('open-modal')

    // 模板动作 go-activity 被 home-banner/activity-list 的事件引用
    expect(editor.removeAction('go-activity').ok).toBe(false)

    // login-gate 续链也算引用；编辑不存在的动作 id 显式报错（新动作 id 由 actionType 派生）
    const gated = editor.upsertAction('login-gate', { continueActionId: 'open-modal' })
    expect(gated.ok).toBe(true)
    expect(gated.actionId).toBe('login-gate')
    expect(editor.upsertAction('share', { title: 'x' }, 'ghost').ok).toBe(false)
    expect(editor.removeAction('open-modal').ok).toBe(false)
    expect(editor.removeAction('login-gate').ok).toBe(true)
    expect(editor.removeAction('open-modal').ok).toBe(true)
    expect(editor.removeAction('ghost').ok).toBe(false)
  })

  it('容器内子节点的事件引用也会阻止删除动作（回归：actionReferencedIn 漏递归容器子树）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    // 建一个容器，在容器内部插入按钮并给它绑定一个新建动作
    const stack = editor.addNode('stack')
    expect(stack.ok).toBe(true)
    const stackId = stack.params!.id as string
    const btn = editor.addNode('button', null, null, stackId)
    expect(btn.ok).toBe(true)
    const btnId = btn.params!.id as string

    const bound = editor.bindNodeEvent(btnId, 'tap', { actionType: 'share' })
    expect(bound.ok).toBe(true)
    const actionId = bound.actionId!

    // 按钮在容器内，旧守卫只扫顶层节点会漏检：必须递归子树才能拦住删除
    expect(editor.removeAction(actionId).ok).toBe(false)
    expect(editor.removeAction(actionId).code).toBe('messages.actionReferenced')
  })

  it('事件不在组件 manifest 时被拒绝', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const result = editor.bindNodeEvent('home-title', 'tap', { actionType: 'share', config: {} })
    expect(result.ok).toBe(false)
    expect(result.message).toContain('白名单')
  })

  it('数据绑定：逐节点覆盖保存，白名单外的来源/目标被拒，撤销恢复', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.pageDataBindings.value).toHaveLength(1)

    // 同节点再保存 = 覆盖；来源字段不在白名单被拒
    const badFrom = editor.upsertDataBinding('activity-list', 'ds-activity-list', [{ from: 'ghost', to: 'props.items' }])
    expect(badFrom.ok).toBe(false)
    expect(badFrom.message).toContain('白名单')

    // 写入目标不在组件绑定面被拒
    const badTo = editor.upsertDataBinding('activity-list', 'ds-activity-list', [{ from: 'items', to: 'props.title' }])
    expect(badTo.ok).toBe(false)
    expect(badTo.message).toContain('绑定面')

    // 不支持绑定的组件被拒
    const unsupported = editor.upsertDataBinding('home-title', 'ds-activity-list', [{ from: 'items', to: 'props.items' }])
    expect(unsupported.ok).toBe(false)

    // 未登记数据源被拒
    const unregistered = editor.upsertDataBinding('activity-list', 'ds-ghost', [{ from: 'items', to: 'props.items' }])
    expect(unregistered.ok).toBe(false)

    // 合法覆盖 + 子路径来源放行 + 撤销恢复模板绑定
    const ok = editor.upsertDataBinding('activity-list', 'ds-activity-list', [
      { from: 'items', to: 'props.items' },
      { from: 'items.0.title', to: 'props.items' },
    ])
    expect(ok.ok).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(1)
    expect(editor.pageDataBindings.value[0].fieldMapping).toHaveLength(2)

    // 与现存绑定完全相同的再保存：不产生撤销记录（口径对齐 updateNodeProps 的 sameValue 守卫）
    const canUndoBefore = editor.canUndo.value
    const same = editor.upsertDataBinding('activity-list', 'ds-activity-list', [
      { from: 'items.0.title', to: 'props.items' },
      { from: 'items', to: 'props.items' },
    ])
    expect(same.ok).toBe(true)
    expect(same.message).toContain('未变化')
    expect(editor.canUndo.value).toBe(canUndoBefore)

    editor.undo()
    expect(editor.pageDataBindings.value).toHaveLength(1)
    expect(editor.pageDataBindings.value[0].fieldMapping).toHaveLength(1)

    // 解除绑定 + 撤销
    expect(editor.removeDataBinding('activity-list').ok).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(0)
    editor.undo()
    expect(editor.pageDataBindings.value).toHaveLength(1)
    expect(editor.removeDataBinding('ghost').ok).toBe(false)
  })

  it('循环容器：props.items 在绑定面内，子节点可写 $item. 模板', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const repeat = editor.addNode('repeat-container')
    expect(repeat.ok).toBe(true)
    const repeatId = repeat.params!.id as string
    const text = editor.addNode('text', { content: '$item.title' }, null, repeatId)
    expect(text.ok).toBe(true)
    const textId = text.params!.id as string
    expect(editor.ancestorChain(textId).map((node) => node.componentType)).toEqual(['repeat-container', 'text'])
    expect(editor.ancestorChain(repeatId).map((node) => node.componentType)).toEqual(['repeat-container'])
    const binding = editor.upsertDataBinding(repeatId, 'ds-activity-list', [{ from: 'items', to: 'props.items' }])
    expect(binding.ok).toBe(true)
    expect(editor.pageDataBindings.value.some((b) => String(b.targetNodeId) === repeatId)).toBe(true)
    const condition = editor.updateNodeVisibleWhen(textId, { fieldPath: '$item.state', operator: 'eq', value: 'OPEN' })
    expect(condition.ok).toBe(true)
    const outside = editor.updateNodeVisibleWhen(repeatId, { fieldPath: '$item.state', operator: 'eq', value: 'OPEN' })
    expect(outside.ok).toBe(false)
    expect(outside.code).toBe('messages.conditionItemFieldOutsideRepeat')
  })

  it('删除带数据绑定的节点会同步清理其绑定（回归：removeNode 遗留悬垂 dataBinding）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    // 模板自带 1 条 activity-list 绑定；覆盖确认是我们要删的那条
    expect(editor.pageDataBindings.value).toHaveLength(1)
    const ok = editor.upsertDataBinding('activity-list', 'ds-activity-list', [{ from: 'items', to: 'props.items' }])
    expect(ok.ok).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(1)

    editor.removeNode('activity-list')
    // 绑定随节点一并清除，不留悬垂引用
    expect(editor.pageDataBindings.value).toHaveLength(0)
    // 校验报告不应出现 DATA_BINDING_TARGET_UNKNOWN
    expect(editor.validationReport.value.errors.every((i) => i.code !== 'DATA_BINDING_TARGET_UNKNOWN')).toBe(true)
    // 撤销可恢复节点与绑定
    editor.undo()
    expect(editor.page.value!.regions.flatMap((r) => r.nodes).some((n) => String(n.id) === 'activity-list')).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(1)
  })

  it('删除容器会同步清理容器内被绑定子节点的悬垂绑定（回归：removeNode 只删根不收集子树）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.addNode('container').ok).toBe(true)
    const containerId = editor.selectedNodeId.value!
    expect(editor.addNode('data-list', null, null, containerId).ok).toBe(true)
    const childId = editor.selectedNodeId.value!
    const ok = editor.upsertDataBinding(childId, 'ds-activity-list', [{ from: 'items', to: 'props.items' }])
    expect(ok.ok).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(2) // 模板 1 + 容器内子节点 1

    editor.removeNode(containerId)
    // 容器被删，子节点的绑定也应被剪除（subtree id 收集）
    expect(editor.pageDataBindings.value).toHaveLength(1) // 只剩模板那条
    expect(editor.validationReport.value.errors.every((i) => i.code !== 'DATA_BINDING_TARGET_UNKNOWN')).toBe(true)
    editor.undo()
    expect(editor.pageDataBindings.value).toHaveLength(2)
  })
})

/**
 * 全页数据绑定条数配额（契约 `MAX_DATA_BINDINGS`）。
 * 为什么钉这条：契约按 `dataBindings.length > MAX_DATA_BINDINGS` 判定（32 条合法），
 * 编辑器此前只在字段映射上做了配额预检 ⇒ 用户可建到第 33 条："操作成功"却让文档在
 * 保存时被契约拒绝——编辑器收下了合同不接受的状态（与 §四十一 同族）。
 * 判据必须区分"新增目标"与"更新已有目标"：后者不增加条数，不受配额限制。
 */
describe('useLowcodeDocument · 数据绑定条数配额（契约 MAX_DATA_BINDINGS）', () => {
  it('满配额时拒绝新增目标；更新已有目标不受限；释放一条后可再新增', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    // 模板自带 1 条（activity-list ← ds-activity-list）
    expect(editor.pageDataBindings.value).toHaveLength(1)

    const limit = LOWCODE_SCHEMA_LIMITS.MAX_DATA_BINDINGS
    // 造 limit 个可绑定节点（data-list 声明了 dataBindingSchema）
    const ids: string[] = []
    for (let i = 0; i < limit; i += 1) {
      expect(editor.addNode('data-list').ok).toBe(true)
      ids.push(editor.selectedNodeId.value!)
    }
    // 再绑 limit-1 条，凑满配额（模板 1 + 新增 limit-1 = limit）
    for (let i = 0; i < limit - 1; i += 1) {
      expect(editor.upsertDataBinding(ids[i], 'ds-activity-list', [{ from: 'items', to: 'props.items' }]).ok).toBe(true)
    }
    expect(editor.pageDataBindings.value).toHaveLength(limit)

    // 第 limit+1 条：目标是新节点 ⇒ 拒绝，且不落进文档
    const overflow = editor.upsertDataBinding(ids[limit - 1], 'ds-activity-list', [{ from: 'items', to: 'props.items' }])
    expect(overflow.ok).toBe(false)
    expect(overflow.code).toBe('validationMsgs.dataBindingsMax')
    expect(overflow.params).toEqual({ max: limit })
    expect(editor.pageDataBindings.value).toHaveLength(limit)

    // 更新已有目标（条数不变）：映射确有变化（1 项 → 2 项）⇒ 仍允许
    const update = editor.upsertDataBinding(ids[0], 'ds-activity-list', [
      { from: 'items', to: 'props.items' },
      { from: 'id', to: 'props.items' },
    ])
    expect(update.ok).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(limit)

    // 释放一条后即可再新增
    expect(editor.removeDataBinding(ids[0]).ok).toBe(true)
    expect(editor.upsertDataBinding(ids[limit - 1], 'ds-activity-list', [{ from: 'items', to: 'props.items' }]).ok).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(limit)
  })
})

/**
 * 嵌套深度上限（契约 `MAX_NODE_DEPTH`，随 3.1 容器一并引入）。
 * 为什么钉这条：契约的判据是 `if (node.nodes !== undefined) { ... else if (depth >= MAX_NODE_DEPTH) }`
 * ——**只要节点带 `nodes` 键**（空数组也照判）就受 `depth < 4` 约束，等于"容器最深第 3 层、
 * 第 4 层只能是叶子"。编辑器此前不知道深度：往第 3 层容器里再加容器会返回 `messages.inserted`
 * （"已插入"）并留下一条 `NODE_DEPTH_EXCEEDED`，即动作谎称成功、文档在保存时才被拒（与 §四十四 同族）。
 */
describe('useLowcodeDocument · 嵌套深度上限（契约 MAX_NODE_DEPTH）', () => {
  const totalNodes = (editor: ReturnType<typeof freshEditor>): number => {
    const count = (nodes: Array<{ nodes?: unknown }>): number =>
      nodes.reduce((n, node) => n + 1 + (Array.isArray(node.nodes) ? count(node.nodes as Array<{ nodes?: unknown }>) : 0), 0)
    return (editor.page.value?.regions ?? []).reduce((n, region) => n + count(region.nodes as Array<{ nodes?: unknown }>), 0)
  }
  const depthErrors = (editor: ReturnType<typeof freshEditor>): number =>
    editor.validationReport.value.errors.filter((i) => i.code === 'NODE_DEPTH_EXCEEDED').length

  it('addNode：容器最深第 3 层、叶子可到第 4 层；越深被拒且文档不增节点', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    expect(editor.addNode('container').ok).toBe(true)
    const lv1 = editor.selectedNodeId.value!
    expect(editor.addNode('container', null, null, lv1).ok).toBe(true)
    const lv2 = editor.selectedNodeId.value!
    // 第 3 层容器：合法
    expect(editor.addNode('container', null, null, lv2).ok).toBe(true)
    const lv3 = editor.selectedNodeId.value!

    const before = totalNodes(editor)
    // 第 4 层容器（会带 nodes: []）：拒绝
    const fourthContainer = editor.addNode('container', null, null, lv3)
    expect(fourthContainer.ok).toBe(false)
    expect(fourthContainer.code).toBe('validationMsgs.nodeDepthMax')
    expect(fourthContainer.params).toEqual({ max: LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH })
    expect(totalNodes(editor)).toBe(before) // 被拒即不落进文档

    // 第 4 层叶子（data-list 不带 children）：合法
    expect(editor.addNode('data-list', null, null, lv3).ok).toBe(true)
    const leaf = editor.selectedNodeId.value!
    // 第 5 层：拒绝
    const fifth = editor.addNode('data-list', null, null, leaf)
    expect(fifth.ok).toBe(false)
    expect(fifth.code).toBe('validationMsgs.nodeDepthMax')

    // 全程没有任何一次操作把文档推成非法
    expect(depthErrors(editor)).toBe(0)
  })

  it('moveNodeTo：深子树拖进深容器被拒（不产生过深结构），浅子树照常可移', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    // 源：A(1) > B(2) > leaf(3)，A 的子树含 2 层容器
    editor.addNode('container')
    const a = editor.selectedNodeId.value!
    editor.addNode('container', null, null, a)
    const b = editor.selectedNodeId.value!
    editor.addNode('data-list', null, null, b)
    const leaf = editor.selectedNodeId.value!
    // 目标：X(1) > Y(2)
    editor.addNode('container')
    const x = editor.selectedNodeId.value!
    editor.addNode('container', null, null, x)
    const y = editor.selectedNodeId.value!

    // A 落到 Y 下 => 容器层 2+2=4 > 3 ⇒ 拒绝；A 保持在顶层原位
    expect(editor.moveNodeTo(a, y, null)).toBe(false)
    expect(editor.page.value!.regions.some((r) => r.nodes.some((n) => String(n.id) === a))).toBe(true)

    // 叶子落到 Y 下 => 0+2 ≤ 3 ⇒ 允许
    expect(editor.moveNodeTo(leaf, y, null)).toBe(true)
    const yNode = editor.page.value!.regions.flatMap((r) => r.nodes).find((n) => String(n.id) === x)!
    const yContainer = (yNode.nodes as Array<{ id: string; nodes?: unknown }>).find((n) => String(n.id) === y)!
    expect((yContainer.nodes as Array<{ id: string }>).some((n) => String(n.id) === leaf)).toBe(true)

    expect(depthErrors(editor)).toBe(0)
  })
})

/**
 * 数据绑定随复制/粘贴搬运。
 * 为什么钉这条：副本子树 id 全量重生成，而绑定按 targetNodeId 指向节点。
 * 若复制/粘贴不带绑定，副本既不报错也不渲染数据（静默失效）；若带绑定但 id 不改写，
 * 副本会顶掉源节点的数据面。两者都是"看起来复制成功了"的静默缺陷。
 */
describe('useLowcodeDocument · 数据绑定随复制/粘贴搬运', () => {
  it('duplicateNode：副本接管一条独立绑定，源绑定不被改写', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.pageDataBindings.value).toHaveLength(1)

    editor.duplicateNode('activity-list')

    const bindings = editor.pageDataBindings.value
    expect(bindings).toHaveLength(2)
    // 源绑定原样保留
    const source = bindings.find((b) => String(b.targetNodeId) === 'activity-list')!
    expect(source.sourceId).toBe('ds-activity-list')
    // 副本新增一条，来源与字段映射逐条等价
    const carried = bindings.find((b) => String(b.targetNodeId) === 'activity-list-copy')!
    expect(carried.sourceId).toBe('ds-activity-list')
    expect(carried.fieldMapping).toEqual([{ from: 'items', to: 'props.items' }])
    // 无悬垂绑定
    expect(editor.validationReport.value.errors.every((i) => i.code !== 'DATA_BINDING_TARGET_UNKNOWN')).toBe(true)

    editor.undo()
    expect(editor.pageDataBindings.value).toHaveLength(1)
  })

  it('duplicateNode：复制未绑定的节点不会凭空新增绑定（不误搬子树外的绑定）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.duplicateNode('home-title')
    expect(editor.pageDataBindings.value).toHaveLength(1)
    expect(String(editor.pageDataBindings.value[0].targetNodeId)).toBe('activity-list')
  })

  it('duplicateNode：容器副本内子节点的绑定按新 id 改写', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('container')
    const containerId = editor.selectedNodeId.value!
    editor.addNode('data-list', null, null, containerId)
    const childId = editor.selectedNodeId.value!
    expect(editor.upsertDataBinding(childId, 'ds-activity-list', [{ from: 'items', to: 'props.items' }]).ok).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(2)

    editor.duplicateNode(containerId)

    const copyContainerId = editor.selectedNodeId.value!
    expect(copyContainerId).toBe(`${containerId}-copy`)
    const copyContainer = editor.page.value!.regions.flatMap((r) => r.nodes).find((n) => String(n.id) === copyContainerId)!
    const copyChildId = String((copyContainer.nodes as Array<{ id: string }>)[0].id)
    // 子 id 已重生成，绑定必须落在新 id 上
    expect(copyChildId).not.toBe(childId)
    const bindings = editor.pageDataBindings.value
    expect(bindings).toHaveLength(3)
    expect(bindings.find((b) => String(b.targetNodeId) === copyChildId)!.sourceId).toBe('ds-activity-list')
    expect(bindings.some((b) => String(b.targetNodeId) === childId)).toBe(true)
  })

  it('pasteNode：粘贴副本携带自己的绑定，可反复粘贴各成一条', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.copyNode('activity-list').ok).toBe(true)

    const pasted = editor.pasteNode(null, null, 'list-region')
    expect(pasted.ok).toBe(true)
    const pastedId = String(pasted.nodeId)
    expect(pastedId).not.toBe('activity-list')

    const bindings = editor.pageDataBindings.value
    expect(bindings).toHaveLength(2)
    expect(bindings.find((b) => String(b.targetNodeId) === pastedId)!.fieldMapping)
      .toEqual([{ from: 'items', to: 'props.items' }])
    expect(bindings.some((b) => String(b.targetNodeId) === 'activity-list')).toBe(true)
    expect(editor.validationReport.value.errors.every((i) => i.code !== 'DATA_BINDING_TARGET_UNKNOWN')).toBe(true)

    // 剪贴板本体不变：再粘一次仍各自成条
    const again = editor.pasteNode(null, null, 'list-region')
    expect(again.ok).toBe(true)
    expect(editor.pageDataBindings.value).toHaveLength(3)
    expect(editor.pageDataBindings.value.some((b) => String(b.targetNodeId) === String(again.nodeId))).toBe(true)
  })

  it('duplicateSelected：批量复制同样搬运绑定', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.selectNode('activity-list')
    editor.selectNode('list-heading', true)

    expect(editor.duplicateSelected()).toBe(true)

    // 只有 activity-list 有绑定 ⇒ 新增恰 1 条
    expect(editor.pageDataBindings.value).toHaveLength(2)
    expect(editor.pageDataBindings.value.some((b) => String(b.targetNodeId) === 'activity-list-copy')).toBe(true)
  })
})

/**
 * 可绑定节点候选（任意深度）。
 * 为什么钉这条：契约对绑定目标只要求"本页存在的节点 id"（存在性，非顶层），运行时 overlay 也已
 * 按任意深度注入。候选列表若仍只列区域顶层，用户就无法给容器内的 data-list 建绑定——
 * 契约/运行时的能力与 UI 可见能力不一致（同一判据家族里最后一个"深度=1 假设"）。
 */
describe('useLowcodeDocument · 可绑定节点候选（任意深度）', () => {
  it('只收录声明了绑定能力的组件，且含容器内嵌套节点', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    // 模板自带的区域顶层 data-list 在候选内；text 已声明 dataBindingSchema（2026-11-09）⇒ 也入列
    const topIds = editor.dataBindableNodes.value.map((n) => n.id)
    expect(topIds).toContain('activity-list')
    expect(topIds).toContain('home-title')

    editor.addNode('container')
    const containerId = editor.selectedNodeId.value!
    editor.addNode('data-list', null, null, containerId)
    const childId = editor.selectedNodeId.value!
    expect(childId).not.toBe(containerId)

    const ids = editor.dataBindableNodes.value.map((n) => n.id)
    // 嵌套节点必须入列（回归：候选曾只遍历区域顶层）
    expect(ids).toContain(childId)
    expect(ids).toContain('activity-list')
    // 容器本身没有 dataBindingSchema，不能入列
    expect(ids).not.toContain(containerId)
    // 恰好多出 1 个（容器本身不支持绑定，不入列）——防"整棵树无差别入列"的过度包含
    expect(ids).toHaveLength(topIds.length + 1)

    // 删掉容器后，其内子节点退出候选（候选是派生值，不缓存陈旧 id）
    editor.removeNode(containerId)
    expect(editor.dataBindableNodes.value.map((n) => n.id)).not.toContain(childId)
  })

  it('未建页时候选为空', () => {
    const editor = freshEditor()
    expect(editor.dataBindableNodes.value).toEqual([])
  })
})

describe('useLowcodeDocument · 3.1 嵌套容器', () => {
  function findNode(editor: ReturnType<typeof freshEditor>, id: string): { nodes: Array<{ id: string }> } {
    const root = editor.page.value!.regions.flatMap((r) => r.nodes).find((n) => String(n.id) === id)!
    return root as unknown as { nodes: Array<{ id: string }> }
  }

  it('插入容器并在其中插入子节点；含容器文档升版 3.1', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.addNode('container').ok).toBe(true)
    const containerId = editor.selectedNodeId.value!
    expect(editor.addNode('text', null, null, containerId).ok).toBe(true)
    expect(findNode(editor, containerId).nodes.map((n) => n.id)).toEqual(['text'])
    expect(JSON.parse(editor.toJson()).schemaVersion).toBe('3.1')

    // 撤销移除子节点后不再含容器子结构 → 仍声明 3.1（容器本体还在）
    editor.undo()
    expect(findNode(editor, containerId).nodes).toHaveLength(0)
    // 撤销容器插入 → 回到纯 3.0
    editor.undo()
    expect(JSON.parse(editor.toJson()).schemaVersion).toBe('3.0')
  })

  it('嵌套子节点：改属性/移动/删除经 DFS 命中；跨容器移动', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('container')
    const box1 = editor.selectedNodeId.value!
    editor.addNode('text', null, null, box1)
    editor.addNode('badge', null, null, box1)
    // 第二个容器（嵌套演示用同层容器）
    editor.addNode('container')
    const box2 = editor.selectedNodeId.value!

    // 改属性命中嵌套子节点
    editor.updateNodeProps('text', 'content', '改了')
    const nested = editor.page.value!.regions.flatMap((r) => r.nodes).find((n) => String(n.id) === box1)!
    const nestedText = (nested.nodes as Array<{ id: string; props: { content?: string } }>).find((n) => n.id === 'text')!
    expect(nestedText.props.content).toBe('改了')

    // 同容器内上移：badge 移到 text 前
    editor.moveNode('badge', -1)
    expect(findNode(editor, box1).nodes.map((n) => n.id)).toEqual(['badge', 'text'])

    // 跨容器移动：text 移入 box2 末尾
    expect(editor.moveNodeTo('text', box2, null)).toBe(true)
    expect(findNode(editor, box2).nodes.map((n) => n.id)).toEqual(['text'])
    expect(findNode(editor, box1).nodes.map((n) => n.id)).toEqual(['badge'])

    // 删除嵌套子节点
    editor.removeNode('text')
    expect(findNode(editor, box2).nodes).toHaveLength(0)
  })

  it('生成 id 全树唯一：容器内已有 text 后，区域插入 text 得 text-2', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('container')
    const box = editor.selectedNodeId.value!
    editor.addNode('text', null, null, box)
    editor.addNode('text')
    const ids = editor.page.value!.regions.flatMap((r) => r.nodes).map((n) => String(n.id))
    expect(ids).toContain('container')
    expect(ids).toContain('text-2')
  })

  it('容器不能移入自身子树', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('container')
    const box1 = editor.selectedNodeId.value!
    editor.addNode('container', null, null, box1)
    const box2 = (findNode(editor, box1).nodes as Array<{ id: string }>)[0].id
    expect(editor.moveNodeTo(box1, box2, null)).toBe(false)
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

  it('复制容器节点：子树 id 全量重生成，不与源子树冲突（回归：容器副本曾产生重复子 id）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('container')
    const containerId = editor.selectedNodeId.value!
    // 容器内再放一个子节点，构成需要重生成的多级子树
    editor.addNode('text', null, null, containerId)

    editor.duplicateNode(containerId)

    const collect = (nodes: Array<{ id: string; nodes: Array<{ id: string }> }>): string[] =>
      nodes.flatMap((n) => [n.id, ...collect(n.nodes as never[])])
    const allIds = editor.nodeSummaries.value.flatMap((r) => collect(r.nodes as never[]))
    expect(new Set(allIds).size).toBe(allIds.length)
  })

  it('复制含同类型兄弟的容器：子节点 id 不重复（回归：regenSubtreeIds 逐节点生成不累积）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('container')
    const containerId = editor.selectedNodeId.value!
    // 容器内放两个同类型子节点：逐节点 uniqueNodeId 若不把中间副本计入，会算出同一个 id
    editor.addNode('text', null, null, containerId)
    editor.addNode('text', null, null, containerId)

    editor.duplicateNode(containerId)

    const collect = (nodes: Array<{ id: string; nodes: Array<{ id: string }> }>): string[] =>
      nodes.flatMap((n) => [n.id, ...collect(n.nodes as never[])])
    const allIds = editor.nodeSummaries.value.flatMap((r) => collect(r.nodes as never[]))
    expect(new Set(allIds).size).toBe(allIds.length)
  })
})

/**
 * 操作结果的 i18n 键契约：核心层 message 一律同时携带 code（+语言中立 params），
 * 视图层 coreMsg() 据此本地化。为什么钉这条：视图层若退回按中文 message 比较
 * （如 '剪贴板为空：请先复制节点'），切到 en/ja 后判断恒假、toast 永远中文——
 * 键契约是本地化的唯一出口，与历史标签 label.code 同口径。
 */
describe('useLowcodeDocument · 操作结果 i18n 键契约', () => {
  it('成败路径都带 messages.* 键与语言中立参数（视图层 coreMsg 的输入契约）', () => {
    const editor = freshEditor()

    // 未建页：noTemplate
    expect(editor.addNode('text').code).toBe('messages.noTemplate')

    editor.instantiateFromTemplate('campus-home-v1')

    // 未登记组件：unregistered + type 参数
    const ghost = editor.addNode('ghost-widget')
    expect(ghost.ok).toBe(false)
    expect(ghost.code).toBe('messages.unregistered')
    expect(ghost.params).toEqual({ type: 'ghost-widget' })

    // 空剪贴板粘贴被拒：clipboardEmpty（视图层按此码分支，不再比中文文案）
    expect(editor.pasteNode(null, null, 'home-region').code).toBe('messages.clipboardEmpty')

    // 复制 → 粘贴：nodeCopied / pasted，pasted 带新副本 id 参数
    expect(editor.copyNode('home-title').code).toBe('messages.nodeCopied')
    const pasted = editor.pasteNode(null, null, 'header-region')
    expect(pasted.code).toBe('messages.pasted')
    expect(pasted.params).toEqual({ id: pasted.nodeId })

    // 事件白名单拒绝：eventNotAllowed + event 参数
    const notAllowed = editor.bindNodeEvent('home-banner', 'long-press', { id: 'share-home' })
    expect(notAllowed.ok).toBe(false)
    expect(notAllowed.code).toBe('messages.eventNotAllowed')
    expect(notAllowed.params).toEqual({ event: 'long-press' })

    // 条件显隐非法 operator：conditionOperatorInvalid + ops 参数
    const badOp = editor.updateNodeVisibleWhen('home-title', { fieldPath: 'state', operator: 'bogus' })
    expect(badOp.code).toBe('messages.conditionOperatorInvalid')
    expect(badOp.params).toEqual({ ops: 'eq/ne/exists/not_exists' })

    // 数据绑定：白名单外来源 bindingSourceUnknown + source 参数
    const badFrom = editor.upsertDataBinding('activity-list', 'ds-ghost', [{ from: 'items', to: 'props.items' }])
    expect(badFrom.code).toBe('messages.bindingSourceUnknown')
    expect(badFrom.params).toEqual({ source: 'ds-ghost' })

    // 草稿 JSON 三态各有键：非 JSON / Schema 拒绝（带问题数参数）/ 载入成功
    expect(editor.loadFromJson('not-json').code).toBe('messages.draftNotJson')
    const rejected = editor.loadFromJson('{"schemaVersion":"9.9"}')
    expect(rejected.code).toBe('messages.draftSchemaRejected')
    expect(typeof rejected.params?.n).toBe('number')
    expect(editor.loadFromJson(editor.toJson()).code).toBe('messages.draftLoaded')
  })
})

/**
 * 多选批量套用样式（applyStyleToSelection）。
 * 钉三件事：① 只写 manifest styleSchema 白名单内的键，越权键静默跳过且如实计数；
 * ② 整组一次提交，一步撤销全退；③ 同选区同键连改合并为一条历史（滑条连拖不刷爆）；
 * 换选区则不再合并（撤销语义精确）。计数/失败码走 messages.* 键，与操作结果同一契约。
 */
describe('useLowcodeDocument · 多选批量套用样式', () => {
  /** 取区域顶层节点（用例只涉及顶层）。 */
  function topNodes(editor: ReturnType<typeof freshEditor>) {
    return editor.page.value!.regions.flatMap((r) => r.nodes)
  }
  function styleOf(editor: ReturnType<typeof freshEditor>, id: string) {
    return topNodes(editor).find((n) => n.id === id)!.style as Record<string, unknown> | undefined
  }

  it('白名单内的键批量写入全部选中节点，一次提交整体撤销', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    // text 与 data-list 的 styleSchema 均为全量白名单 ⇒ color 对两者都合法
    editor.selectNode('list-heading')
    editor.selectNode('activity-list', true)
    const before = editor.historyEntries.value.length

    const result = editor.applyStyleToSelection('color', '#ff0055')
    expect(result.ok).toBe(true)
    expect(result.code).toBe('messages.batchStyleApplied')
    expect(result.params).toEqual({ key: 'color' })
    expect(result.applied).toBe(2)
    expect(result.skipped).toBe(0)
    expect(styleOf(editor, 'list-heading')?.color).toBe('#ff0055')
    expect(styleOf(editor, 'activity-list')?.color).toBe('#ff0055')

    // 整组只占一条历史：一步撤销两个节点一起回退
    expect(editor.historyEntries.value.length).toBe(before + 1)
    expect(editor.dirty.value).toBe(true)
    editor.undo()
    expect(styleOf(editor, 'list-heading')?.color).toBeUndefined()
    expect(styleOf(editor, 'activity-list')?.color).toBeUndefined()
    expect(editor.dirty.value).toBe(false)
  })

  it('混合能力选区：只写允许的节点，跳过的如实计数（不假装全部成功）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('badge') // badge 白名单：margin/fontSize/borderRadius/left/top——不含 color
    const badgeId = editor.selectedNodeId.value!
    editor.selectNode('list-heading') // text：全量白名单，允许 color
    editor.selectNode(badgeId, true)

    const result = editor.applyStyleToSelection('color', '#0055ff')
    expect(result.ok).toBe(true)
    expect(result.applied).toBe(1)
    expect(result.skipped).toBe(1)
    expect(styleOf(editor, 'list-heading')?.color).toBe('#0055ff')
    expect(styleOf(editor, badgeId)?.color).toBeUndefined()
  })

  it('键不被任何选中组件允许：整组拒绝且不动文档（无空撤销记录）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.addNode('badge')
    const badgeId = editor.selectedNodeId.value!
    editor.addNode('badge')
    const badge2Id = editor.selectedNodeId.value!
    editor.selectNode(badgeId)
    editor.selectNode(badge2Id, true) // 两个 badge 都在选区内

    const result = editor.applyStyleToSelection('color', '#123456')
    expect(result.ok).toBe(false)
    expect(result.code).toBe('messages.batchStyleKeyRejected')
    expect(result.params).toEqual({ key: 'color' })
    expect(result.applied).toBe(0)
    expect(result.skipped).toBe(2) // 两个 badge 都不允许 color：如实计入跳过
    expect(styleOf(editor, badgeId)?.color).toBeUndefined()
    expect(styleOf(editor, badge2Id)?.color).toBeUndefined()
    expect(editor.canUndo.value).toBe(true) // 两次 addNode 的历史仍在，但没有新增记录
    const historyBefore = editor.historyEntries.value.length
    editor.markSaved() // 存盘后：整组拒绝既不新增历史、也不置脏
    const result2 = editor.applyStyleToSelection('bogusKey', 1) // 同样不被允许
    expect(result2.code).toBe('messages.batchStyleKeyRejected')
    expect(editor.historyEntries.value.length).toBe(historyBefore)
    expect(editor.dirty.value).toBe(false)
  })

  it('值与现值相同：返回未变化、不产生撤销记录', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.selectNode('list-heading')

    const first = editor.applyStyleToSelection('color', '#abcdef')
    expect(first.ok).toBe(true)
    const again = editor.applyStyleToSelection('color', '#abcdef')
    expect(again.ok).toBe(false)
    expect(again.code).toBe('messages.batchStyleUnchanged')
    expect(again.params).toEqual({ key: 'color' })
    expect(again.applied).toBe(0)
  })

  it('无选区/空键：明确的失败码，不动文档', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const noSel = editor.applyStyleToSelection('color', '#000')
    expect(noSel.ok).toBe(false)
    expect(noSel.code).toBe('messages.batchStyleNoSelection')
    expect(noSel.applied).toBe(0)

    editor.selectNode('list-heading')
    const emptyKey = editor.applyStyleToSelection('   ', '#000')
    expect(emptyKey.ok).toBe(false)
    expect(emptyKey.code).toBe('messages.batchStyleKeyEmpty')
    expect(editor.canUndo.value).toBe(false)
  })

  it('同选区同键连改合并为一条历史；换选区后各自独立（撤销语义精确）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.selectNode('list-heading')
    editor.selectNode('home-lead', true)

    editor.applyStyleToSelection('color', '#111111')
    const afterFirst = editor.historyEntries.value.length
    // 连拖 50 次仍只占一条（与 updateNodeStyle 单点同键合并同一语义）
    for (let i = 2; i <= 50; i += 1) editor.applyStyleToSelection('color', `#11111${i}`)
    expect(editor.historyEntries.value.length).toBe(afterFirst)
    expect(styleOf(editor, 'list-heading')?.color).toBe('#1111150')
    expect(styleOf(editor, 'home-lead')?.color).toBe('#1111150')
    // 一次撤销把整组颜色一起带回应用前（home-lead 模板预置 token:text-secondary）
    editor.undo()
    expect(styleOf(editor, 'list-heading')?.color).toBeUndefined()
    expect(styleOf(editor, 'home-lead')?.color).toBe('token:text-secondary')

    // 换一轮选区：合并键失效 ⇒ 新开一条历史，两轮颜色各自可独立撤销
    editor.applyStyleToSelection('color', '#222222')
    const afterSecond = editor.historyEntries.value.length
    editor.selectNode('home-title')
    editor.applyStyleToSelection('color', '#333333')
    expect(editor.historyEntries.value.length).toBe(afterSecond + 1)
    editor.undo()
    expect(styleOf(editor, 'home-title')?.color).toBe('token:primary') // 模板预置值恢复
    expect(styleOf(editor, 'list-heading')?.color).toBe('#222222')
    expect(styleOf(editor, 'home-lead')?.color).toBe('#222222')
  })

  it('历史步骤标签携带 historySteps.* 键而非定稿文案（与操作结果同一口径）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.selectNode('list-heading')
    editor.applyStyleToSelection('color', '#445566')
    const entry = editor.historyEntries.value.at(-1)!
    expect(entry.label.code).toBe('historySteps.batchStyle')
    expect(entry.label.params).toEqual({ key: 'color' })
    expect(entry.label.text).toBe('批量样式 color')
  })
})

describe('页面级设置：主题与投放端', () => {
  it('设置已登记主题：写入 themeRef 且一步撤销回退', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const before = editor.page.value?.themeRef
    const result = editor.updatePageTheme('theme-campus-ocean-v1')
    expect(result.ok).toBe(true)
    expect(result.code).toBe('messages.pageThemeApplied')
    expect(editor.page.value?.themeRef).toBe('theme-campus-ocean-v1')
    editor.undo()
    expect(editor.page.value?.themeRef).toBe(before)
  })

  it('未登记主题被拒绝，且不动文档、不产生撤销记录', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const historyBefore = editor.historyEntries.value.length
    const before = editor.page.value?.themeRef
    const result = editor.updatePageTheme('theme-not-registered-v1')
    expect(result.ok).toBe(false)
    expect(result.code).toBe('messages.pageThemeUnregistered')
    expect(result.params).toEqual({ ref: 'theme-not-registered-v1' })
    expect(editor.page.value?.themeRef).toBe(before)
    expect(editor.historyEntries.value.length).toBe(historyBefore)
  })

  it('重复设置同一主题：判未变化且不产生撤销记录', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.updatePageTheme('theme-campus-night-v1')
    const afterSet = editor.historyEntries.value.length
    const again = editor.updatePageTheme('theme-campus-night-v1')
    expect(again.ok).toBe(false)
    expect(again.code).toBe('messages.pageThemeUnchanged')
    expect(editor.historyEntries.value.length).toBe(afterSet)
  })

  it('清空主题：删除 themeRef（端侧回退默认主题）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.updatePageTheme('theme-campus-forest-v1')
    const cleared = editor.updatePageTheme('')
    expect(cleared.ok).toBe(true)
    expect(editor.page.value?.themeRef).toBeUndefined()
  })

  it('设置投放端：按白名单归一化顺序并去重', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.updatePageTarget(['mini-program']).ok).toBe(true)
    expect(editor.page.value?.target).toEqual(['mini-program'])
    // 顺序打乱 + 重复项 → 归一化为白名单顺序并去重
    expect(editor.updatePageTarget(['mini-program', 'h5', 'h5']).ok).toBe(true)
    expect(editor.page.value?.target).toEqual(['h5', 'mini-program'])
  })

  it('空投放端被拒绝（schema 要求至少 1 项）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const historyBefore = editor.historyEntries.value.length
    const result = editor.updatePageTarget([])
    expect(result.ok).toBe(false)
    expect(result.code).toBe('messages.pageTargetEmpty')
    expect(editor.page.value?.target).toEqual(['h5', 'mini-program'])
    expect(editor.historyEntries.value.length).toBe(historyBefore)
  })

  it('非法投放端被拒绝并回传具体值', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const result = editor.updatePageTarget(['h5', 'web'])
    expect(result.ok).toBe(false)
    expect(result.code).toBe('messages.pageTargetInvalid')
    expect(result.params).toEqual({ targets: 'web' })
  })

  it('投放端未变化时判未变化（不产生空撤销记录）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const historyBefore = editor.historyEntries.value.length
    const result = editor.updatePageTarget(['h5', 'mini-program'])
    expect(result.ok).toBe(false)
    expect(result.code).toBe('messages.pageTargetUnchanged')
    expect(editor.historyEntries.value.length).toBe(historyBefore)
  })

  it('pageSettings 汇总当前页面级设置', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.updatePageTheme('theme-campus-minimal-v1')
    const settings = editor.pageSettings.value
    expect(settings).not.toBeNull()
    expect(settings?.themeRef).toBe('theme-campus-minimal-v1')
    expect(settings?.title).toBe(editor.page.value?.pageMeta.title)
    expect(settings?.target.length).toBeGreaterThanOrEqual(1)
  })

  it('页面级设置的步骤标签携带 historySteps.* 键', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.updatePageTheme('theme-campus-vitality-v1')
    expect(editor.historyEntries.value.at(-1)!.label.code).toBe('historySteps.updatePageTheme')
    editor.updatePageTarget(['h5'])
    expect(editor.historyEntries.value.at(-1)!.label.code).toBe('historySteps.updatePageTarget')
  })

  /**
   * 页面级外观三项（背景/导航栏/分享）。
   *
   * 重点在 `null` 语义：清除必须**真正 delete**，不能写成 `{}`。空对象会让 navigation
   * 占着位置却缺必填 style，发布校验必红——而运营点的是"清除"，期望是回到默认。
   */
  it('页面背景色：写入、覆盖、清除（清除后不残留空值）', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    expect(editor.page.value?.pageMeta.pageBackground).toBeUndefined()

    editor.updatePageMeta({ pageBackground: '#14161c' })
    expect(editor.page.value?.pageMeta.pageBackground).toBe('#14161c')

    editor.updatePageMeta({ pageBackground: '#ffffff' })
    expect(editor.page.value?.pageMeta.pageBackground).toBe('#ffffff')

    editor.updatePageMeta({ pageBackground: null })
    expect(editor.page.value?.pageMeta.pageBackground).toBeUndefined()
    // 键真的不在对象里，而不是留着 undefined
    expect('pageBackground' in (editor.page.value!.pageMeta as object)).toBe(false)
  })

  it('导航栏与分享：整块写入与整块清除', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')

    editor.updatePageMeta({
      navigation: { style: 'custom', title: '校园首页', backgroundColor: '#14161c', textColor: '#ffffff' },
      share: { title: '来肥哥校园看看', description: '校内闲置与活动' },
    })
    expect(editor.page.value?.pageMeta.navigation).toEqual({
      style: 'custom', title: '校园首页', backgroundColor: '#14161c', textColor: '#ffffff',
    })
    expect(editor.page.value?.pageMeta.share).toEqual({ title: '来肥哥校园看看', description: '校内闲置与活动' })

    editor.updatePageMeta({ navigation: null, share: null })
    expect(editor.page.value?.pageMeta.navigation).toBeUndefined()
    expect(editor.page.value?.pageMeta.share).toBeUndefined()
    expect('navigation' in (editor.page.value!.pageMeta as object)).toBe(false)
    expect('share' in (editor.page.value!.pageMeta as object)).toBe(false)
  })

  it('页面级外观改动可一步撤销，且写出的 schema 仍过契约校验', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    const before = editor.toJson()

    editor.updatePageMeta({
      pageBackground: '#14161c',
      navigation: { style: 'custom', backgroundColor: '#14161c', textColor: '#ffffff' },
      share: { title: '分享标题' },
    })
    // 一次 updatePageMeta = 一条撤销记录（三项同属"改页面信息"这一步）
    expect(editor.historyEntries.value.at(-1)!.label.code).toBe('historySteps.updatePageMeta')
    expect(editor.validationReport.value.errors).toEqual([])
    editor.undo()
    expect(editor.toJson()).toBe(before)
  })

  it('pageSettings 汇总页面级外观', () => {
    const editor = freshEditor()
    editor.instantiateFromTemplate('campus-home-v1')
    editor.updatePageMeta({ pageBackground: '#0f5ea8', share: { title: '分享' } })
    const settings = editor.pageSettings.value
    expect(settings?.pageBackground).toBe('#0f5ea8')
    expect(settings?.share?.title).toBe('分享')
    expect(settings?.navigation).toBeUndefined()
  })
})
