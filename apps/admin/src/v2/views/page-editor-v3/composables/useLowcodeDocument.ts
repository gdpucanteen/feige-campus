/**
 * 低代码编辑器文档核心（阶段三，工程手册 §5.1）。
 *
 * 职责：文档状态、选中态、插入/排序/复制/删除、撤销/重做、
 * Schema+注册表双校验报告、草稿 JSON 序列化。
 * 刻意不含 DOM/网络：网络保存由视图层注入（createPageDraft/appendPageDraft）。
 *
 * 历史采用结构共享（copy-on-write）：commit 只浅拷贝会被触碰的层级
 * （doc/pageMeta/route/regions/region/nodes 数组），节点对象在写路径整体替换、
 * 从不就地修改。撤销栈因此保存对象引用而非 JSON 串：undo/redo 是 O(1) 引用交换，
 * 大文档（Schema 上限 512KB/1000 节点）不再随每次编辑做全量序列化。
 */
import { computed, ref, shallowRef } from 'vue'
import type { components } from '@api-schema'
import {
  checkSchemaAgainstRegistry,
  resolveComponent,
} from '../../../../../../../packages/api-contract/src/lowcode/component-registry'
import { resolveActionType } from '../../../../../../../packages/api-contract/src/lowcode/action-registry'
import { findDataSource } from '../../../../../../../packages/api-contract/src/lowcode/data-source-registry'
import {
  LOWCODE_SCHEMA_LIMITS,
  upgradeSchemaVersion,
  utf8ByteLength,
  validateLowcodePageSchema,
  type LowcodeSchemaIssue,
} from '../../../../../../../packages/api-contract/src/lowcode/page-schema-v3'
import { instantiateTemplate, type LowcodeTemplateInstantiateOptions } from '../../../../../../../packages/api-contract/src/lowcode/templates'
import { findThemeDefinition } from '../../../../../../../packages/api-contract/src/lowcode/theme-registry'
import { defaultPropsFor } from '../panel'
import { multiSelectGeometry } from '../context-menu'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']
type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']
type LowcodeAction = components['schemas']['LowcodeAction']
type LowcodeDataBinding = NonNullable<LowcodePageSchemaV3['dataBindings']>[number]

const MAX_HISTORY = 50

export interface LowcodeValidationReport {
  errors: LowcodeSchemaIssue[]
  warnings: LowcodeSchemaIssue[]
}

/** 对齐轴：水平/垂直的四个边 + 两个居中。 */
export type LowcodeAlignAxis = 'left' | 'right' | 'top' | 'bottom' | 'center-h' | 'center-v'

/** 批量套用样式的操作结果：如实报告写入/跳过计数，视图层不得假装"全部成功"。 */
export interface LowcodeBatchStyleResult {
  ok: boolean
  /** 失败/部分成功时的 i18n 键（相对 `admin.v2.pageEditor`）。 */
  code?: string
  message: string
  params?: Record<string, unknown>
  /** 实际写入样式的节点数（一次提交、一步可整体撤销）。 */
  applied: number
  /** 因组件 manifest 不允许该样式键、或值本就相同而跳过的节点数。 */
  skipped: number
}

/** 导航栏配置（与 openapi LowcodePageNavigation 同形；textColor 收窄为小程序 API 接受的两值）。 */
export interface LowcodePageNavigationPatch {
  style: 'default' | 'custom'
  title?: string
  titleI18nKey?: string
  backgroundColor?: string
  textColor?: '#000000' | '#ffffff'
}

/** 分享卡片（与 openapi LowcodePageShare 同形）。 */
export interface LowcodePageSharePatch {
  title: string
  titleI18nKey?: string
  description?: string
  imageAssetId?: string
}

export interface LowcodePageMetaPatch {
  title?: string
  /** 页面标题语言键；`null` = 清除（运行时回退 title 字面值）。 */
  titleI18nKey?: string | null
  routeH5?: string
  routeMiniProgram?: string
  /**
   * 页面背景色 #RRGGBB；`null` = 清除（回落到 themeRef 的主题背景）。
   *
   * 用 `null` 而不是空串表达"清除"：空串会被写成 `""` 存进 schema，而 `^#[0-9a-fA-F]{6}$`
   * 不接受空串——发布时才炸，且错误指向 schema 形状而非运营的动作。这里在入口就把意图分开。
   */
  pageBackground?: string | null
  /** 导航栏；`null` = 清除（用平台默认导航栏）。 */
  navigation?: LowcodePageNavigationPatch | null
  /** 分享卡片；`null` = 清除（用页面标题兜底）。 */
  share?: LowcodePageSharePatch | null
}

/** 页面投放端白名单（与 schema.target 的 enum 一致）。 */
export const LOWCODE_PAGE_TARGETS = ['h5', 'mini-program'] as const
export type LowcodePageTarget = (typeof LOWCODE_PAGE_TARGETS)[number]

/** 页面级设置写操作结果：与节点写操作同一口径——`code` 是 i18n 键，`message` 是回退原文。 */
export interface LowcodePageSettingResult {
  ok: boolean
  code?: string
  message: string
  params?: Record<string, unknown>
}

/**
 * 历史步骤标签：与操作结果（code/params/message）同一口径——
 * 携带 **i18n 键** 而非定稿文案，由视图层按键取当前语言；`text` 是键未命中时的回退原文。
 *
 * 为什么必须带键：历史面板把每一步列给运营看（"编辑历史：点击任意一步跳回该状态"），
 * 这些标签是**编辑器壳层 UI**，不是契约文案。原先直接写死中文，
 * 于是 en/ja/tw 下历史列表整列显示简体中文——§9 只键化了操作结果的 message，漏了这一族。
 */
export interface HistoryStepLabel {
  /** 相对 `admin.v2.pageEditor` 的键。 */
  code: string
  params?: Record<string, unknown>
  /** 回退文案（zh-CN）；与操作结果的 message 同一定位，别当"展示文案"直接渲染。 */
  text: string
}

/** 无参数步骤标签。** {@link stepLabel} 用于带参数的。 */
const STEP_LABEL = {
  edit: { code: 'historySteps.edit', text: '编辑' },
  initial: { code: 'historySteps.initial', text: '初始状态' },
  paste: { code: 'historySteps.paste', text: '粘贴节点' },
  remove: { code: 'historySteps.remove', text: '删除节点' },
  duplicate: { code: 'historySteps.duplicate', text: '复制节点' },
  move: { code: 'historySteps.move', text: '移动节点' },
  clearVisibleWhen: { code: 'historySteps.clearVisibleWhen', text: '清除显示条件' },
  setVisibleWhen: { code: 'historySteps.setVisibleWhen', text: '修改显示条件' },
  updatePageMeta: { code: 'historySteps.updatePageMeta', text: '修改页面信息' },
  updatePageKey: { code: 'historySteps.updatePageKey', text: '修改页面标识' },
  updatePageTheme: { code: 'historySteps.updatePageTheme', text: '修改页面主题' },
  updatePageTarget: { code: 'historySteps.updatePageTarget', text: '修改投放端' },
  saveAction: { code: 'historySteps.saveAction', text: '保存动作' },
  newAction: { code: 'historySteps.newAction', text: '新建动作' },
  removeAction: { code: 'historySteps.removeAction', text: '删除动作' },
  saveBinding: { code: 'historySteps.saveBinding', text: '保存数据绑定' },
  removeBinding: { code: 'historySteps.removeBinding', text: '解除数据绑定' },
  fromTemplate: { code: 'historySteps.fromTemplate', text: '从模板新建' },
  loadDraft: { code: 'historySteps.loadDraft', text: '载入草稿' },
} satisfies Record<string, HistoryStepLabel>

/**
 * 带参数的步骤标签。参数值一律是**协议 key**（componentType / props key / style key / 事件名），
 * 语言无关，故不需要再本地化——与页面树按 `row.componentType` 显示是同一取舍。
 */
function stepLabel(code: string, text: string, params: Record<string, unknown>): HistoryStepLabel {
  return { code, text, params }
}

function clonePage(page: LowcodePageSchemaV3): LowcodePageSchemaV3 {
  return JSON.parse(JSON.stringify(page)) as LowcodePageSchemaV3
}

/**
 * 把旧草稿的 compatibility 抬到平台当前能力。
 *
 * compatibility.maxSchemaBytes 是页面自声明上限，校验时取它与平台上限的较小值。
 * 历史模板写的是 300 / 262144；平台已抬到 1000 / 524288，若旧页面原样保留，
 * 运营在旧页面继续加节点会撞上自己的旧上限——错误指向“页面太大”，实际是元数据过期。
 */
function raiseCompatibilityToPlatform(page: LowcodePageSchemaV3): void {
  const compatibility = page.compatibility as unknown as Record<string, unknown>
  if (!compatibility) return
  if (typeof compatibility.maxNodes === 'number' && compatibility.maxNodes < LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL) {
    compatibility.maxNodes = LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL
  }
  if (typeof compatibility.maxSchemaBytes === 'number' && compatibility.maxSchemaBytes < LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES) {
    compatibility.maxSchemaBytes = LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES
  }
}

function sameJsonValue(a: unknown, b: unknown): boolean {
  if (a === b) return true
  return JSON.stringify(a) === JSON.stringify(b)
}

function nodeView(node: LowcodeComponentNode): { id: string; componentType: string } {
  return { id: String(node.id), componentType: String(node.componentType) }
}

/** 节点树 COW 克隆：复制每一层容器（有 nodes 的节点）的数组，叶子节点共享引用。 */
function cloneNodeTree(node: LowcodeComponentNode): LowcodeComponentNode {
  const clone = { ...node }
  if (Array.isArray(node.nodes)) clone.nodes = node.nodes.map(cloneNodeTree)
  return clone
}

/** 编辑前克隆：复制会被写路径触碰的层级（含嵌套容器数组）；dataBindings 无编辑路径，共享引用。 */
function cloneDocForEdit(doc: LowcodePageSchemaV3): LowcodePageSchemaV3 {
  const pageMeta = { ...doc.pageMeta }
  if (pageMeta.route) pageMeta.route = { ...pageMeta.route }
  const cloned: LowcodePageSchemaV3 = {
    ...doc,
    pageMeta,
    regions: doc.regions.map((region) => ({ ...region, nodes: region.nodes.map(cloneNodeTree) })),
  }
  if (doc.actions) cloned.actions = [...doc.actions]
  if (doc.dataBindings) cloned.dataBindings = [...doc.dataBindings]
  return cloned
}

interface NodeSlot {
  /** 持有该节点的数组（region.nodes 或容器 node.nodes）。 */
  array: LowcodeComponentNode[]
  index: number
  node: LowcodeComponentNode
}

function forEachNodeDeep(nodes: LowcodeComponentNode[], visit: (node: LowcodeComponentNode, array: LowcodeComponentNode[]) => void): void {
  for (const node of nodes) {
    visit(node, nodes)
    if (Array.isArray(node.nodes)) forEachNodeDeep(node.nodes, visit)
  }
}

function findNodeSlot(nodes: LowcodeComponentNode[], nodeId: string): NodeSlot | null {
  for (const [index, node] of nodes.entries()) {
    if (String(node.id) === nodeId) return { array: nodes, index, node }
    if (Array.isArray(node.nodes)) {
      const found = findNodeSlot(node.nodes, nodeId)
      if (found) return found
    }
  }
  return null
}

/** 节点在页面树中的层数：**区域直属节点为第 1 层**，容器子节点逐层 +1。
 *  与契约 `checkNode(node, depth, ...)` 的 depth 同口径（`page-schema-v3.ts` 的 `MAX_NODE_DEPTH` 判据）。
 *  层级上限（4 层）是 3.1 嵌套容器一并引入的约束：编辑器若不知道深度，就能造出第 5 层
 *  ——动作返回 `messages.inserted`（"已插入"）而文档在保存时被契约拒绝。 */
function depthOfNode(regions: LowcodePageSchemaV3['regions'], nodeId: string): number | null {
  const walk = (nodes: readonly LowcodeComponentNode[], depth: number): number | null => {
    for (const node of nodes) {
      if (String(node.id) === nodeId) return depth
      const children = node.nodes
      if (Array.isArray(children)) {
        const found = walk(children, depth + 1)
        if (found !== null) return found
      }
    }
    return null
  }
  for (const region of regions) {
    const found = walk(region.nodes ?? [], 1)
    if (found !== null) return found
  }
  return null
}

/** 子树内"**携带 children 的节点**"的最大相对层数（以传入节点自身为第 1 层）；无 children 的叶子贡献 0。
 *
 *  为什么不是"子树高度"：契约的判据是 `if (node.nodes !== undefined) { ... else if (depth >= MAX_NODE_DEPTH) }`
 *  （`page-schema-v3.ts:541-545`）——**只要 `nodes` 键存在**（哪怕是空数组）就受 `depth < MAX_NODE_DEPTH` 约束。
 *  ⇒ 容器（含新建的空容器，`nodes: []`）最深只能落在第 3 层，第 4 层只允许**不带 `nodes` 的叶子**。
 *  移动整棵子树时用本函数算落点后的最深"容器层"。 */
function deepestContainerRelativeDepth(node: LowcodeComponentNode): number {
  const children = node.nodes
  let deepest = children !== undefined ? 1 : 0
  if (Array.isArray(children)) {
    for (const child of children) {
      deepest = Math.max(deepest, 1 + deepestContainerRelativeDepth(child))
    }
  }
  return deepest
}

/** 携带**直接父级 id** 的节点定位：多选对齐/分布需要"同父"判定，仅靠 parentArray 引用不够。 */
interface LocatedNode {
  node: LowcodeComponentNode
  parentArray: LowcodeComponentNode[]
  index: number
  /** 直接父级：区域 id（顶层节点）或容器节点 id（嵌套节点）。 */
  parentId: string
}

function locateNodeDeep(nodes: LowcodeComponentNode[], parentId: string, nodeId: string): LocatedNode | null {
  for (const [index, node] of nodes.entries()) {
    if (String(node.id) === nodeId) return { node, parentArray: nodes, index, parentId }
    if (Array.isArray(node.nodes)) {
      const found = locateNodeDeep(node.nodes, String(node.id), nodeId)
      if (found) return found
    }
  }
  return null
}

export function useLowcodeDocument(initial: LowcodePageSchemaV3 | null = null) {
  const page = ref<LowcodePageSchemaV3 | null>(initial ? clonePage(initial) : null)
  const selectedRegionId = ref<string | null>(null)
  const selectedNodeId = ref<string | null>(null)
  // 多选集合（Figma 式）：`selectedNodeId` 恒为集合末位（主选中，属性面板/面包屑读它），
  // 二者由 setPrimarySelection / selectNode 统一维护，外部不得单独改写集合以免主选中失联。
  const selectedNodeIds = ref<string[]>([])
  const dirty = ref(false)
  const history = ref<LowcodePageSchemaV3[]>([])
  const future = ref<LowcodePageSchemaV3[]>([])
  // 与 history/future 平行的操作摘要标签（历史面板列出"每一步做了什么"，支持跳转）。
  // 序列语义：states = history + [page]（共 history.length+1 个），stateLabels[i] 描述"产生第 i 个状态的操作"。
  const stateLabels = ref<HistoryStepLabel[]>([STEP_LABEL.initial])
  const futureLabels = ref<HistoryStepLabel[]>([])
  // 最近一次合并提交的键（节点+槽位+字段）：颜色拖动等连续同键修改只占用一条撤销记录
  let lastCoalesceKey: string | null = null
  // 最近一次保存/载入/实例化时的文档对象：COW 保证快照不可变，撤销穿越时按引用比对
  let savedSnapshot: LowcodePageSchemaV3 | null = page.value

  /**
   * @param mutate 直接改写 draft；draft 与改动前文档**值相等**（`sameJsonValue`）即视为"什么都没改"——
   *   目标不可达的失败路径、值未变化的写入都不会入历史、不置脏。
   *   这样无需让每个 mutate 显式 return false：基于"文档到底变没变"判据，覆盖所有调用点，
   *   也顺带修掉了"值未变化仍点亮未保存"（如 updatePageMeta 无幂等守卫）的同类缺陷。
   */
  function commit(mutate: (draft: LowcodePageSchemaV3) => void, coalesceKey?: string, label?: HistoryStepLabel): void {
    if (!page.value) return
    const before = page.value
    const draft = cloneDocForEdit(before)
    mutate(draft)
    if (sameJsonValue(draft, before)) return
    if (coalesceKey !== undefined && coalesceKey === lastCoalesceKey) {
      page.value = draft
      dirty.value = true
      return
    }
    history.value.push(page.value)
    stateLabels.value.push(label ?? STEP_LABEL.edit)
    if (history.value.length > MAX_HISTORY) {
      history.value.shift()
      stateLabels.value.shift()
    }
    future.value = []
    futureLabels.value = []
    lastCoalesceKey = coalesceKey ?? null
    page.value = draft
    dirty.value = true
  }

  const canUndo = computed(() => history.value.length > 0)
  const canRedo = computed(() => future.value.length > 0)

  /** 历史面板条目（旧→新）；撤销穿越/保存/载入后 selectedNodeId 可能指向已不存在的节点，统一修剪。 */
  const historyEntries = computed<Array<{ index: number; label: HistoryStepLabel; current: boolean }>>(() => {
    const total = history.value.length + 1
    const out: Array<{ index: number; label: HistoryStepLabel; current: boolean }> = []
    for (let i = 0; i < total; i += 1) {
      out.push({
        index: i,
        // 兜底（序列被裁剪后缺标签）：按序号命名，同样带键
        label: stateLabels.value[i] ?? stepLabel('historySteps.step', `步骤 ${i + 1}`, { n: i + 1 }),
        current: i === history.value.length,
      })
    }
    return out
  })

  /**
   * 单选收敛点：同时维护多选集合与主选中。
   * 内部所有"选中某个新节点/清空选中"的路径都必须经此，否则集合与主选中会失联
   * （属性面板读主选中、批量操作读集合，两者不一致时会删除/对齐到错误的节点）。
   */
  function setPrimarySelection(nodeId: string | null): void {
    selectedNodeIds.value = nodeId === null ? [] : [nodeId]
    selectedNodeId.value = nodeId
  }

  /** 选中节点在当前文档中已不存在（撤销穿越/历史跳转/载入）时清除，避免属性面板错位。 */
  function pruneSelection(): void {
    const alive = selectedNodeIds.value.filter((id) => locateNode(id) !== null)
    if (alive.length !== selectedNodeIds.value.length) selectedNodeIds.value = alive
    if (selectedNodeId.value && !locateNode(selectedNodeId.value)) {
      selectedNodeId.value = alive.length > 0 ? alive[alive.length - 1]! : null
    }
  }

  function syncDirtyFromHistory(): void {
    dirty.value = savedSnapshot === null || page.value !== savedSnapshot
  }

  function undo(): void {
    if (!page.value || history.value.length === 0) return
    future.value.push(page.value)
    futureLabels.value.push(stateLabels.value[stateLabels.value.length - 1] ?? STEP_LABEL.edit)
    page.value = history.value.pop()!
    stateLabels.value.pop()
    lastCoalesceKey = null
    pruneSelection()
    syncDirtyFromHistory()
  }

  function redo(): void {
    if (!page.value || future.value.length === 0) return
    history.value.push(page.value)
    stateLabels.value.push(futureLabels.value.pop() ?? STEP_LABEL.edit)
    page.value = future.value.pop()!
    lastCoalesceKey = null
    pruneSelection()
    syncDirtyFromHistory()
  }

  /** 跳转到历史序列中的任意状态（index 语义同 historyEntries）：跳过的前方状态转入 redo 栈。 */
  function restoreTo(index: number): void {
    if (!page.value) return
    const total = history.value.length + 1
    if (index < 0 || index >= total || index === history.value.length) return
    // splice(index+1) 带走目标之后的所有状态及其标签（含当前状态的标签），与 movedStates 一一对应
    const movedStates = history.value.splice(index + 1)
    const movedLabels = stateLabels.value.splice(index + 1)
    movedStates.push(page.value)
    future.value = movedStates.reverse()
    futureLabels.value = movedLabels.reverse()
    // splice(index+1) 后 history = states[0..index]，目标状态在栈顶：pop 取走它当当前页，
    // 维持 states = history + [page]（原 `history[index]` 只读不取，目标被复制成两份，撤销历史错乱）
    page.value = history.value.pop()!
    lastCoalesceKey = null
    pruneSelection()
    syncDirtyFromHistory()
  }

  /** 保存成功后由视图层调用：记录快照并清脏。同时清合并键——否则保存后继续
   *  同键微调（如拖同一颜色滑块）会沿用保存前的合并链，撤销将一步跨过保存点，
   *  回不到"保存时刻"的状态。 */
  function markSaved(): void {
    savedSnapshot = page.value
    dirty.value = false
    lastCoalesceKey = null
  }

  function instantiateFromTemplate(templateKey: string, overrides: LowcodeTemplateInstantiateOptions = {}): void {
    page.value = instantiateTemplate(templateKey, overrides)
    history.value = []
    future.value = []
    stateLabels.value = [STEP_LABEL.fromTemplate]
    futureLabels.value = []
    lastCoalesceKey = null
    savedSnapshot = page.value
    dirty.value = false
    selectedRegionId.value = page.value.regions[0]?.id ?? null
    setPrimarySelection(null)
  }

  function locateNode(nodeId: string): LocatedNode | null {
    if (!page.value) return null
    for (const region of page.value.regions) {
      const found = locateNodeDeep(region.nodes, region.id, nodeId)
      if (found) return found
    }
    return null
  }

  /** @param reserved 调用方已在本轮生成、尚未写回 draft 的 id 集（子树重生成时累积）。
   *  不看它 ⇒ 复制含**同类型兄弟**的子树时，两次调用都基于同一份 draft 算出同一个 id（同层重复）。 */
  function uniqueNodeId(draft: LowcodePageSchemaV3, componentType: string, reserved?: ReadonlySet<string>): string {
    const taken = new Set<string>()
    for (const region of draft.regions) {
      forEachNodeDeep(region.nodes, (node) => taken.add(String(node.id)))
    }
    if (reserved) for (const id of reserved) taken.add(id)
    if (!taken.has(componentType)) return componentType
    let seq = 2
    while (taken.has(`${componentType}-${seq}`)) seq += 1
    return `${componentType}-${seq}`
  }

  /** 子树 id 全量重生成（跨文档粘贴/容器复制共用）：逐节点换新 id，结构深拷贝。
   *  容器复制若沿用子节点原 id，文档内出现两个同 id 节点——选中/定位/校验全部错乱。
   *  `reserved` 累积本轮已生成 id：同层同类型兄弟否则会撞成同一个 id（2026-10-14 回归修复）。
   *  `idMap` 记录 源id → 新id：数据绑定按 targetNodeId 指向节点，id 换了绑定必须同步改写，
   *  否则副本要么**静默无数据**（绑定仍在源节点上，副本渲染为空）要么悬垂（源节点被删后才暴露）。 */
  function regenSubtreeIds(
    node: LowcodeComponentNode,
    draft: LowcodePageSchemaV3,
    reserved: Set<string> = new Set<string>(),
    idMap?: Map<string, string>,
  ): LowcodeComponentNode {
    const copy = JSON.parse(JSON.stringify(node)) as LowcodeComponentNode
    copy.id = uniqueNodeId(draft, node.componentType, reserved)
    reserved.add(String(copy.id))
    if (idMap) idMap.set(String(node.id), String(copy.id))
    if (Array.isArray(copy.nodes)) copy.nodes = copy.nodes.map((child) => regenSubtreeIds(child, draft, reserved, idMap))
    return copy
  }

  /** 按 idMap 克隆一批数据绑定：只搬运**目标落在本次复制子树内**的绑定，
   *  targetNodeId 改写为新 id。调用方按来源不同传 草稿现有绑定（复制/批量复制）
   *  或 剪贴板快照绑定（粘贴）——两者的 id 域分别是"当前文档"与"复制时文档"。 */
  function cloneBindingsForSubtree(
    bindings: readonly LowcodeDataBinding[],
    idMap: ReadonlyMap<string, string>,
  ): LowcodeDataBinding[] {
    if (idMap.size === 0) return []
    const out: LowcodeDataBinding[] = []
    for (const binding of bindings) {
      const mapped = idMap.get(String(binding.targetNodeId))
      if (mapped !== undefined) out.push({ ...binding, targetNodeId: mapped } as LowcodeDataBinding)
    }
    return out
  }

  /**
   * 插入组件。目标数组按优先级解析：parentNodeId（容器）> regionId > 选中区域 > 首个区域；
   * beforeNodeId 给出插入锚点（拖到指定位置），找不到锚点或缺省 = 追加到末尾。
   */
  function addNode(componentType: string, regionId?: string | null,
                   beforeNodeId?: string | null, parentNodeId?: string | null): { ok: boolean; message: string; code?: string; params?: Record<string, unknown> } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面', code: 'messages.noTemplate' }
    const resolution = resolveComponent(componentType)
    if (resolution.status !== 'ok') return { ok: false, message: `组件 ${componentType} 不在注册表或版本不兼容`, code: 'messages.unregistered', params: { type: componentType } }
    const targetRegionId = regionId ?? selectedRegionId.value ?? page.value.regions[0]?.id ?? null
    if (!targetRegionId && !parentNodeId) return { ok: false, message: '没有可插入的区域', code: 'messages.noRegion' }
    // 嵌套深度上限（契约 MAX_NODE_DEPTH=4；区域直属为第 1 层）：新节点落在父容器下一层。
    // 契约对"带 nodes 键的节点"要求 `depth < MAX_NODE_DEPTH`（空数组也照判）⇒
    // 新节点若是容器（addNode 会带 `nodes: []`）只能落到第 3 层，叶子可到第 4 层。
    // 无此判据时动作返回 messages.inserted（"已插入"）而文档已被契约判 NODE_DEPTH_EXCEEDED
    // ——与 §四十四 同族：动作谎称成功、合同不接受。复用契约键 validationMsgs.nodeDepthMax（四语言已有抄本）。
    if (parentNodeId) {
      const parentDepth = depthOfNode(page.value.regions, parentNodeId)
      if (parentDepth !== null) {
        const nextDepth = parentDepth + 1
        const carriesChildren = resolution.manifest.supportsChildren === true
        const allowed = carriesChildren
          ? LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH - 1
          : LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH
        if (nextDepth > allowed) {
          return { ok: false, message: `容器嵌套最多 ${LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH} 层`, code: 'validationMsgs.nodeDepthMax', params: { max: LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH } }
        }
      }
    }
    let createdId = ''
    commit((draft) => {
      let targetArray: LowcodeComponentNode[] | null = null
      if (parentNodeId) {
        // 容器父节点：在整个草稿树中定位
        for (const region of draft.regions) {
          const slot = findNodeSlot(region.nodes, parentNodeId)
          if (slot) {
            if (!Array.isArray(slot.node.nodes)) slot.node.nodes = []
            targetArray = slot.node.nodes
            break
          }
        }
        if (!targetArray) return
      } else {
        const region = draft.regions.find((r) => r.id === targetRegionId)
        if (!region) return
        targetArray = region.nodes
      }
      createdId = uniqueNodeId(draft, componentType)
      const node: LowcodeComponentNode = {
        id: createdId,
        componentType,
        componentVersion: resolution.manifest.componentVersion,
        props: defaultPropsFor(resolution.manifest),
        style: {},
        events: [],
        visibleWhen: null,
        ...(resolution.manifest.supportsChildren === true ? { nodes: [] as LowcodeComponentNode[] } : {}),
      }
      const insertAt = beforeNodeId
        ? targetArray.findIndex((candidate) => String(candidate.id) === beforeNodeId)
        : -1
      if (insertAt >= 0) targetArray.splice(insertAt, 0, node)
      else targetArray.push(node)
    }, undefined, stepLabel('historySteps.insert', `插入 ${componentType}`, { type: componentType }))
    if (createdId) {
      setPrimarySelection(createdId)
      if (!parentNodeId) selectedRegionId.value = targetRegionId
    }
    return { ok: createdId !== '', message: createdId ? `已插入 ${createdId}` : '插入失败：目标不存在', code: createdId ? 'messages.inserted' : 'messages.insertFailed', params: createdId ? { id: createdId } : undefined }
  }

  // shallowRef：剪贴板是整体替换语义（无深层响应式需求）；ref 的 UnwrapRef 会把
  // visibleWhen 的 { value } 形状误判为嵌套 Ref 递归解包，产出与 LowcodeComponentNode
  // 不兼容的变体类型（TS2345 的真实根因）。
  //
  // 剪贴板结构 = 节点快照 + **该子树内节点的数据绑定快照**。绑定必须随剪贴板一起走：
  // 粘贴时子树 id 全量重生成，若不带过来，粘出的副本就是"静默无数据"（渲染为空且无报错）。
  // 绑定快照的 id 域是**复制时**的文档；粘贴时由 idMap 逐条改写 targetNodeId。
  interface LowcodeClipboard {
    nodes: LowcodeComponentNode[]
    bindings: LowcodeDataBinding[]
  }
  const clipboard = shallowRef<LowcodeClipboard | null>(null)

  /** 复制一批节点入内部剪贴板（深拷贝快照；跨 loadFromJson/保存保留——Figma 式剪贴板语义）。 */
  function copyNodes(nodeIds: string[]): { ok: boolean; message: string; code?: string; params?: Record<string, unknown> } {
    const uniqueIds = [...new Set(nodeIds.map(String))].filter(Boolean)
    if (uniqueIds.length === 0) return { ok: false, message: '目标节点不存在', code: 'messages.nodeNotFound' }
    const snapshots: LowcodeComponentNode[] = []
    // 被复制子树（含嵌套后代）的全部 id：绑定只有 targetNodeId 落在其中才与本次复制相关
    const subtreeIds = new Set<string>()
    for (const nodeId of uniqueIds) {
      const located = locateNode(nodeId)
      if (!located) return { ok: false, message: '目标节点不存在', code: 'messages.nodeNotFound' }
      snapshots.push(JSON.parse(JSON.stringify(located.node)) as LowcodeComponentNode)
      forEachNodeDeep([located.node], (n) => subtreeIds.add(String(n.id)))
    }
    clipboard.value = {
      nodes: snapshots,
      bindings: ((page.value?.dataBindings ?? []) as LowcodeDataBinding[])
        .filter((b) => subtreeIds.has(String(b.targetNodeId)))
        .map((b) => JSON.parse(JSON.stringify(b)) as LowcodeDataBinding),
    }
    return {
      ok: true,
      message: snapshots.length > 1 ? `已复制 ${snapshots.length} 个节点` : '已复制',
      code: 'messages.nodeCopied',
      params: snapshots.length > 1 ? { count: snapshots.length } : undefined,
    }
  }

  /** 单节点复制：多选复制的兼容入口。 */
  function copyNode(nodeId: string) {
    return copyNodes([nodeId])
  }

  /** 副本子树 id 全部重新生成：剪贴板可能来自另一文档，不得与现存 id 冲突。
   *  `idMap`（源id → 新id）供调用方改写随剪贴板搬运的数据绑定。 */
  function pasteCloneTree(node: LowcodeComponentNode, draft: LowcodePageSchemaV3, idMap: Map<string, string>): LowcodeComponentNode {
    return regenSubtreeIds(node, draft, new Set<string>(), idMap)
  }

  /**
   * 粘贴剪贴板节点：目标解析与 addNode 同优先级（parentNodeId > regionId > 选中区域 > 首个区域）；
   * beforeNodeId 锚点缺省 = 追加末尾。粘贴后选区接管新副本。剪贴板本体不变（可反复粘贴）。
   * 随剪贴板搬运的数据绑定按 idMap 改写 targetNodeId——副本有自己的一条绑定，源节点那条不动。
   */
  function pasteNode(
    targetParentId?: string | null,
    beforeNodeId?: string | null,
    targetRegionId?: string | null,
  ): { ok: boolean; message: string; code?: string; params?: Record<string, unknown>; nodeId?: string } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面', code: 'messages.noTemplate' }
    if (!clipboard.value) return { ok: false, message: '剪贴板为空：请先复制节点', code: 'messages.clipboardEmpty' }
    // 收窄落局部 const：ref.value 的属性收窄跨 commit 回调闭包失效（TS2345 的真实根因）
    const clipboardEntry: LowcodeClipboard = clipboard.value
    const clipboardNodes: LowcodeComponentNode[] = clipboardEntry.nodes
    if (clipboardNodes.length === 0) return { ok: false, message: '剪贴板为空：请先复制节点', code: 'messages.clipboardEmpty' }
    for (const clipboardNode of clipboardNodes) {
      const resolution = resolveComponent(String(clipboardNode.componentType), clipboardNode.componentVersion)
      if (resolution.status !== 'ok') return { ok: false, message: '剪贴板组件类型未在注册表登记', code: 'messages.clipboardTypeUnregistered' }
    }
    const resolvedRegionId = targetRegionId ?? selectedRegionId.value ?? page.value.regions[0]?.id ?? null
    if (!resolvedRegionId && !targetParentId) return { ok: false, message: '没有可粘贴的区域', code: 'messages.noPasteRegion' }

    let pastedId = ''
    commit((draft) => {
      let targetArray: LowcodeComponentNode[] | null = null
      if (targetParentId) {
        for (const region of draft.regions) {
          const slot = findNodeSlot(region.nodes, targetParentId)
          if (slot) {
            if (!Array.isArray(slot.node.nodes)) slot.node.nodes = []
            targetArray = slot.node.nodes
            break
          }
        }
        if (!targetArray) return
      } else {
        const region = draft.regions.find((r) => r.id === resolvedRegionId)
        if (!region) return
        targetArray = region.nodes
      }
      const pastedIds: string[] = []
      const carried: LowcodeDataBinding[] = []
      for (const clipboardNode of clipboardNodes) {
        const idMap = new Map<string, string>()
        const pasted = pasteCloneTree(clipboardNode, draft, idMap)
        // 每轮重算锚点：多节点按原选中顺序插在同一锚点前，不会互相顶到前面变成倒序
        const insertAt = beforeNodeId
          ? targetArray.findIndex((candidate) => String(candidate.id) === beforeNodeId)
          : -1
        if (insertAt >= 0) targetArray.splice(insertAt, 0, pasted)
        else targetArray.push(pasted)
        pastedIds.push(String(pasted.id))
        // 绑定随剪贴板搬运：targetNodeId 按 idMap 改写为新副本内的 id，否则副本静默无数据
        carried.push(...cloneBindingsForSubtree(clipboardEntry.bindings, idMap))
      }
      pastedId = pastedIds[pastedIds.length - 1] ?? ''
      if (carried.length > 0) draft.dataBindings = [...((draft.dataBindings ?? []) as LowcodeDataBinding[]), ...carried]
    }, undefined, STEP_LABEL.paste)
    if (pastedId) {
      setPrimarySelection(pastedId)
      if (!targetParentId) selectedRegionId.value = resolvedRegionId
    }
    return {
      ok: pastedId !== '',
      message: pastedId ? `已粘贴 ${pastedId}` : '粘贴失败：目标不存在', code: pastedId ? 'messages.pasted' : 'messages.pasteFailed', params: pastedId ? { id: pastedId } : undefined,
      nodeId: pastedId || undefined,
    }
  }

  /**
   * 插入外部节点快照（用户自定义模板）。与 pasteNode 同一套写路径：
   * 目标解析（parentNodeId > regionId > 选中区域 > 首个区域）、子树 id 全量重生成、
   * 随快照搬运的数据绑定按 idMap 改写 targetNodeId。
   *
   * 为什么不直接复用 clipboard：用户模板来自本机存储而非复制动作，
   * 注入内部剪贴板会污染"Ctrl+V 紧接着粘贴"的预期；独立入口语义更清楚。
   * 快照来自旧 schema 版本时，resolveComponent 的版本不兼容守卫会拦下，
   * 与粘贴非登记组件同一失败口径。
   */
  function insertNodeSnapshot(
    snapshot: LowcodeComponentNode,
    targetParentId?: string | null,
    beforeNodeId?: string | null,
    targetRegionId?: string | null,
  ): { ok: boolean; message: string; code?: string; params?: Record<string, unknown>; nodeId?: string } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面', code: 'messages.noTemplate' }
    const resolution = resolveComponent(String(snapshot.componentType), snapshot.componentVersion)
    if (resolution.status !== 'ok') return { ok: false, message: '模板组件类型未在注册表登记', code: 'messages.clipboardTypeUnregistered' }
    const resolvedRegionId = targetRegionId ?? selectedRegionId.value ?? page.value.regions[0]?.id ?? null
    if (!resolvedRegionId && !targetParentId) return { ok: false, message: '没有可插入的区域', code: 'messages.noRegion' }

    let insertedId = ''
    commit((draft) => {
      let targetArray: LowcodeComponentNode[] | null = null
      if (targetParentId) {
        for (const region of draft.regions) {
          const slot = findNodeSlot(region.nodes, targetParentId)
          if (slot) {
            if (!Array.isArray(slot.node.nodes)) slot.node.nodes = []
            targetArray = slot.node.nodes
            break
          }
        }
        if (!targetArray) return
      } else {
        const region = draft.regions.find((r) => r.id === resolvedRegionId)
        if (!region) return
        targetArray = region.nodes
      }
      const idMap = new Map<string, string>()
      const inserted = pasteCloneTree(snapshot, draft, idMap)
      const insertAt = beforeNodeId
        ? targetArray.findIndex((candidate) => String(candidate.id) === beforeNodeId)
        : -1
      if (insertAt >= 0) targetArray.splice(insertAt, 0, inserted)
      else targetArray.push(inserted)
      insertedId = String(inserted.id)
      // 模板快照不随带数据绑定（绑定是页面级 targetNodeId 引用，跨页面/跨文档无意义）
    }, undefined, STEP_LABEL.fromTemplate)
    if (insertedId) {
      setPrimarySelection(insertedId)
      if (!targetParentId) selectedRegionId.value = resolvedRegionId
    }
    return {
      ok: insertedId !== '',
      message: insertedId ? `已插入模板 ${insertedId}` : '模板插入失败：目标不存在', code: insertedId ? 'messages.inserted' : 'messages.insertFailed', params: insertedId ? { id: insertedId } : undefined,
      nodeId: insertedId || undefined,
    }
  }

  function removeNode(nodeId: string): void {
    commit((draft) => {
      for (const region of draft.regions) {
        const slot = findNodeSlot(region.nodes, nodeId)
        if (slot) {
          // 收集被删子树全部节点 id：容器内子节点若有数据绑定，删除容器也会一并悬垂。
          // 页面级 dataBindings 按 targetNodeId 指向节点，删除节点必须同步剪除指向它的绑定，
          // 否则留下悬垂引用——下一次保存/校验会以 DATA_BINDING_TARGET_UNKNOWN 把人挡住，且编辑器不会自动清理。
          const removedIds = new Set<string>()
          forEachNodeDeep([slot.node], (n) => removedIds.add(String(n.id)))
          slot.array.splice(slot.index, 1)
          if (draft.dataBindings && removedIds.size > 0) {
            draft.dataBindings = (draft.dataBindings as LowcodeDataBinding[])
              .filter((b) => !removedIds.has(String(b.targetNodeId)))
          }
          return
        }
      }
    }, undefined, STEP_LABEL.remove)
    // 选中态清理：多选集合与主选中都要摘掉被删节点。
    // 主选中可能由外部直接写入（历史调用点/测试），故两条判据都查，不依赖集合一定包含它。
    const remaining = selectedNodeIds.value.filter((id) => id !== nodeId)
    if (remaining.length !== selectedNodeIds.value.length) selectedNodeIds.value = remaining
    if (selectedNodeId.value === nodeId) {
      selectedNodeId.value = remaining.length > 0 ? remaining[remaining.length - 1]! : null
    }
  }

  /** 复制节点：副本紧随原节点之后并**接管选中态**（复制后用户紧接着改文案/拖位是主路径）。
   *  子树 id 全量重生成：容器复制不得把子节点原 id 带进文档（否则与源子树 id 冲突，
   *  选中/定位/校验全部错乱——2026-10-12 回归修复）。
   *  数据绑定随子树搬运并改写 targetNodeId：副本是**独立节点**，源节点那条绑定不能兼祧，
   *  否则副本渲染为空且不报错（2026-10-14 修复）。 */
  function duplicateNode(nodeId: string): void {
    let duplicatedId = ''
    commit((draft) => {
      for (const region of draft.regions) {
        const slot = findNodeSlot(region.nodes, nodeId)
        if (!slot) continue
        const taken = new Set<string>()
        for (const r of draft.regions) forEachNodeDeep(r.nodes, (n) => taken.add(String(n.id)))
        let candidate = `${nodeView(slot.node).id}-copy`
        let seq = 2
        while (taken.has(candidate)) {
          candidate = `${nodeView(slot.node).id}-copy-${seq}`
          seq += 1
        }
        // regenSubtreeIds 已深拷贝并重生成全部子 id；根 id 再覆盖为 -copy 命名（运营可读）
        const idMap = new Map<string, string>()
        const copy = regenSubtreeIds(slot.node, draft, new Set<string>(), idMap)
        copy.id = candidate
        // 根 id 被 -copy 命名覆盖：idMap 的根条目必须同步改写，否则根级绑定会指到一个已被丢弃的生成 id
        idMap.set(String(slot.node.id), candidate)
        slot.array.splice(slot.index + 1, 0, copy)
        const carried = cloneBindingsForSubtree((draft.dataBindings ?? []) as LowcodeDataBinding[], idMap)
        if (carried.length > 0) draft.dataBindings = [...((draft.dataBindings ?? []) as LowcodeDataBinding[]), ...carried]
        duplicatedId = candidate
        return
      }
    }, undefined, STEP_LABEL.duplicate)
    if (duplicatedId) setPrimarySelection(duplicatedId)
  }

  function moveNode(nodeId: string, delta: -1 | 1): void {
    commit((draft) => {
      for (const region of draft.regions) {
        const slot = findNodeSlot(region.nodes, nodeId)
        const target = slot ? slot.index + delta : -1
        if (slot && target >= 0 && target < slot.array.length) {
          const [node] = slot.array.splice(slot.index, 1)
          slot.array.splice(target, 0, node)
          return
        }
      }
    }, undefined, STEP_LABEL.move)
  }

  /**
   * 拖拽排序/跨容器移动：目标 targetId 可以是区域 id 或容器节点 id，
   * beforeNodeId 为该目标数组内的锚点（null = 追加到末尾）。
   * 等价位置在进入历史**之前**拦截返回 false，不产生空撤销记录；成功后选区跟随。
   */
  function moveNodeTo(nodeId: string, targetId: string, beforeNodeId: string | null): boolean {
    if (!page.value) return false
    const source = locateNode(nodeId)
    if (!source) return false

    // 目标数组：区域 → region.nodes；容器节点 → 该容器的 nodes
    let targetArray: LowcodeComponentNode[] | null = null
    let targetIsContainer = false
    for (const region of page.value.regions) {
      if (region.id === targetId) {
        targetArray = region.nodes
        break
      }
      const slot = findNodeSlot(region.nodes, targetId)
      if (slot && Array.isArray(slot.node.nodes)) {
        targetArray = slot.node.nodes
        targetIsContainer = true
        break
      }
    }
    if (!targetArray) return false

    // 容器不能移入自身或自身子树：commit 内源被移除后目标不可达，会造成节点丢失
    if (targetIsContainer) {
      if (targetId === nodeId) return false
      const inSubtree = (root: LowcodeComponentNode): boolean =>
        (Array.isArray(root.nodes) ? root.nodes : []).some(
          (child) => String(child.id) === targetId || inSubtree(child),
        )
      if (inSubtree(source.node)) return false
      // 移动会改变整棵子树的层数：目标容器深度 + 子树内最深"容器层"不得越过 MAX_NODE_DEPTH - 1
      // （契约对带 nodes 键的节点要求 depth < MAX_NODE_DEPTH；空容器也算）。
      // 与 addNode 的深度守卫同源；无此判据则可把深子树拖进深容器造出过深结构，
      // 视图层只会说"该目标位置不可用"，而真正原因是深度超限（契约 NODE_DEPTH_EXCEEDED）。
      const targetDepth = depthOfNode(page.value.regions, targetId)
      if (targetDepth !== null
        && targetDepth + deepestContainerRelativeDepth(source.node) > LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH - 1) {
        return false
      }
    }

    const sameArray = source.parentArray === targetArray
    if (sameArray) {
      const afterSelf = source.index + 1 < source.parentArray.length
        ? String(source.parentArray[source.index + 1].id)
        : null
      if (beforeNodeId === nodeId || (beforeNodeId === null && source.index === source.parentArray.length - 1)
        || (beforeNodeId !== null && afterSelf === beforeNodeId)) {
        return false
      }
    }

    let inserted = false
    let targetWasRegion = false
    commit((draft) => {
      let from: NodeSlot | null = null
      for (const region of draft.regions) {
        const slot = findNodeSlot(region.nodes, nodeId)
        if (slot) {
          from = slot
          break
        }
      }
      if (!from) return
      let target: LowcodeComponentNode[] | null = null
      for (const region of draft.regions) {
        if (region.id === targetId) {
          target = region.nodes
          targetWasRegion = true
          break
        }
        const slot = findNodeSlot(region.nodes, targetId)
        if (slot && Array.isArray(slot.node.nodes)) {
          target = slot.node.nodes
          break
        }
      }
      if (!target) return
      const [node] = from.array.splice(from.index, 1)
      let insertAt = beforeNodeId
        ? target.findIndex((candidate) => String(candidate.id) === beforeNodeId)
        : target.length
      if (insertAt < 0) insertAt = target.length
      target.splice(insertAt, 0, node)
      inserted = true
    }, undefined, STEP_LABEL.move)
    if (inserted) {
      setPrimarySelection(nodeId)
      if (targetWasRegion) selectedRegionId.value = targetId
    }
    return inserted
  }

  function updateNodeProps(nodeId: string, key: string, value: unknown): void {
    const located = locateNode(nodeId)
    if (!located) return
    const current = (located.node.props as Record<string, unknown> | undefined)?.[key]
    if (sameJsonValue(current, value)) return
    commit((draft) => {
      for (const region of draft.regions) {
        const slot = findNodeSlot(region.nodes, nodeId)
        if (!slot) continue
        const props: Record<string, unknown> = { ...(slot.node.props as Record<string, unknown> | undefined) }
        props[key] = value
        // 手改文案即脱离模板 i18n：保留 key 会让端上继续用翻译覆盖用户输入。
        const companion = ({ content: 'contentI18nKey', label: 'labelI18nKey', alt: 'altI18nKey', hint: 'hintI18nKey' } as Record<string, string>)[key]
        if (companion) delete props[companion]
        slot.array[slot.index] = { ...slot.node, props }
        return
      }
    }, `${nodeId}:props:${key}`, stepLabel('historySteps.updateProps', `修改属性 ${key}`, { key }))
  }

  /** visibleWhen 的 operator 白名单（与契约 LowcodeCondition 枚举同源）。 */
  const VISIBLE_WHEN_OPERATORS: readonly string[] = ['eq', 'ne', 'exists', 'not_exists']
  /** fieldPath 形态与契约 FIELD_PATH pattern 同源（受限字段路径，`.` 分层）。 */
  const VISIBLE_WHEN_FIELD_RE = /^[a-zA-Z0-9_][a-zA-Z0-9_.]{0,63}$/
  /** 循环条目字段路径：只允许 `$item.` + 受限路径，且节点必须在循环子树内。 */
  const VISIBLE_WHEN_ITEM_FIELD_RE = /^\$item\.[a-zA-Z0-9_][a-zA-Z0-9_.]{0,56}$/
  /**
   * 交易关键组件禁止条件显隐（与契约 TRANSACTION_CRITICAL_COMPONENT_TYPES / 服务端
   * LowcodeSchemaPrecheck 逐字同步）：报名/购买/登录/订单状态入口一旦被条件隐藏，
   * 页面"预检通过、线上入口消失"是 fail-open 的静默业务损失，必须始终可见。
   */
  const TRANSACTION_CRITICAL_TYPES: readonly string[] = [
    'signup-entry', 'product-purchase-entry', 'login-gate', 'native-order-status',
  ]

  /**
   * 条件显隐（visibleWhen）编辑：condition=null 清除条件，恢复无条件常显。
   * 白名单守卫：operator 枚举、eq/ne 必带标量 value、fieldPath 受限形态、
   * 交易关键组件禁止挂条件——非法入参直接拒绝（不改文档），与 Schema 校验器同口径。
   */
  function updateNodeVisibleWhen(
    nodeId: string,
    condition: { fieldPath: string; operator: string; value?: string | number | boolean } | null,
  ): { ok: boolean; message: string; code?: string; params?: Record<string, unknown> } {
    const located = locateNode(nodeId)
    if (!located) return { ok: false, message: '目标节点不存在', code: 'messages.nodeNotFound' }
    const componentType = String((located.node as { componentType?: unknown }).componentType ?? '')
    // condition=null 是"解除显隐"：始终放行，让历史脏文档能被就地修好
    if (condition !== null && TRANSACTION_CRITICAL_TYPES.includes(componentType)) {
      return { ok: false, message: `交易关键组件 ${componentType} 禁止条件隐藏（入口必须始终可见）`, code: 'messages.transactionCriticalHidden', params: { type: componentType } }
    }
    if (condition === null) {
      if (located.node.visibleWhen === undefined || located.node.visibleWhen === null) return { ok: true, message: '条件未变化', code: 'messages.conditionUnchanged' }
      commit((draft) => {
        for (const region of draft.regions) {
          const slot = findNodeSlot(region.nodes, nodeId)
          if (!slot) continue
          slot.array[slot.index] = { ...slot.node, visibleWhen: null }
          return
        }
      }, `${nodeId}:visibleWhen:clear`, STEP_LABEL.clearVisibleWhen)
      return { ok: true, message: '已清除显示条件', code: 'messages.conditionCleared' }
    }
    const fieldPath = String(condition.fieldPath ?? '').trim()
    const operator = String(condition.operator ?? '')
    const itemPath = fieldPath.startsWith('$item.')
    const insideRepeat = ancestorChain(nodeId).slice(0, -1).some((node) => node.componentType === 'repeat-container')
    if (!VISIBLE_WHEN_FIELD_RE.test(fieldPath) && !(itemPath && insideRepeat && VISIBLE_WHEN_ITEM_FIELD_RE.test(fieldPath))) {
      return {
        ok: false,
        message: itemPath && !insideRepeat
          ? 'visibleWhen 的 $item. 字段只能出现在循环容器子树内'
          : '字段路径必须是受限形态（字母/数字开头，`.` 分层）',
        code: itemPath && !insideRepeat ? 'messages.conditionItemFieldOutsideRepeat' : 'messages.conditionFieldInvalid',
      }
    }
    if (!VISIBLE_WHEN_OPERATORS.includes(operator)) {
      return { ok: false, message: `operator 只允许 ${VISIBLE_WHEN_OPERATORS.join('/')}`, code: 'messages.conditionOperatorInvalid', params: { ops: VISIBLE_WHEN_OPERATORS.join('/') } }
    }
    if ((operator === 'eq' || operator === 'ne') && condition.value === undefined) {
      return { ok: false, message: 'eq/ne 必须提供比较值', code: 'messages.conditionValueRequired' }
    }
    if ((operator === 'exists' || operator === 'not_exists') && condition.value !== undefined) {
      return { ok: false, message: 'exists/not_exists 不允许携带比较值', code: 'messages.conditionValueForbidden' }
    }
    const next = {
      fieldPath,
      operator: operator as 'eq' | 'ne' | 'exists' | 'not_exists',
      ...(condition.value !== undefined ? { value: condition.value } : {}),
    }
    const current = located.node.visibleWhen
    if (current && typeof current === 'object'
      && (current as { fieldPath?: unknown }).fieldPath === next.fieldPath
      && (current as { operator?: unknown }).operator === next.operator
      && sameJsonValue((current as { value?: unknown }).value, next.value)) {
      return { ok: true, message: '条件未变化', code: 'messages.conditionUnchanged' }
    }
    commit((draft) => {
      for (const region of draft.regions) {
        const slot = findNodeSlot(region.nodes, nodeId)
        if (!slot) continue
        slot.array[slot.index] = { ...slot.node, visibleWhen: next }
          return
        }
      }, `${nodeId}:visibleWhen`, STEP_LABEL.setVisibleWhen)
    return { ok: true, message: '显示条件已更新', code: 'messages.conditionUpdated' }
  }

  function updateNodeStyle(nodeId: string, key: string, value: unknown): void {
    const located = locateNode(nodeId)
    if (!located) return
    const current = (located.node.style as Record<string, unknown> | undefined)?.[key]
    if (sameJsonValue(current, value)) return
    commit((draft) => {
      for (const region of draft.regions) {
        const slot = findNodeSlot(region.nodes, nodeId)
        if (!slot) continue
        const style: Record<string, unknown> = { ...(slot.node.style as Record<string, unknown> | undefined) }
        style[key] = value
        slot.array[slot.index] = { ...slot.node, style }
        return
      }
    }, `${nodeId}:style:${key}`, stepLabel('historySteps.updateStyle', `修改样式 ${key}`, { key }))
  }

  /**
   * 多选批量套用样式：把一个样式键值同时写入所有"manifest 白名单允许该键"的选中节点，
   * **一次提交整体撤销**（与 updateNodeStyle 单点写的差别只在规模与白名单过滤）。
   *
   * 设计取舍：
   * - 键不在某组件 styleSchema 白名单 = 该组件没有这项样式能力，跳过而非整组失败——
   *   批量操作不该因个别组件的能力差异全盘报错；但跳过的节点必须**如实计数**
   *   （skipped = 选中数 - applied，覆盖全部未写入原因：组件不允许 / 解析失败 / 值未变化），
   *   视图层原样展示，不粉饰成"全部成功"。
   * - 合并键带上（归一化后的）选区 id 集合：同一选区内连续同键修改（如颜色滑条连拖）
   *   只占一条撤销记录；换一轮选区则各自独立，保证撤销语义精确。
   */
  function applyStyleToSelection(styleKey: string, value: unknown): LowcodeBatchStyleResult {
    const ids = [...selectedNodeIds.value]
    if (ids.length === 0) {
      return { ok: false, code: 'messages.batchStyleNoSelection', message: '请先选中节点再批量设置样式', applied: 0, skipped: 0 }
    }
    const key = styleKey.trim()
    if (!key) {
      return { ok: false, code: 'messages.batchStyleKeyEmpty', message: '样式键不能为空', applied: 0, skipped: 0 }
    }
    const eligible: Array<{ id: string; changed: boolean }> = []
    for (const id of ids) {
      const located = locateNode(id)
      if (!located) continue
      const resolution = resolveComponent(String(located.node.componentType), located.node.componentVersion)
      if (resolution.status !== 'ok') continue
      const properties = resolution.manifest.styleSchema.properties
      if (!properties || !(key in properties)) continue
      const current = (located.node.style as Record<string, unknown> | undefined)?.[key]
      eligible.push({ id, changed: !sameJsonValue(current, value) })
    }
    if (eligible.length === 0) {
      return {
        ok: false,
        code: 'messages.batchStyleKeyRejected',
        message: '所选组件均不允许该样式项',
        params: { key },
        applied: 0,
        skipped: ids.length,
      }
    }
    const patches = eligible.filter((e) => e.changed)
    if (patches.length === 0) {
      return {
        ok: false,
        code: 'messages.batchStyleUnchanged',
        message: '样式未变化',
        params: { key },
        applied: 0,
        skipped: ids.length,
      }
    }
    commit((draft) => {
      for (const patch of patches) {
        for (const region of draft.regions) {
          const slot = findNodeSlot(region.nodes, patch.id)
          if (!slot) continue
          const style: Record<string, unknown> = { ...(slot.node.style as Record<string, unknown> | undefined) }
          style[key] = value
          slot.array[slot.index] = { ...slot.node, style }
          break
        }
      }
    }, `selection:style:${key}:${[...ids].sort().join(',')}`, stepLabel('historySteps.batchStyle', `批量样式 ${key}`, { key }))
    return {
      ok: true,
      code: 'messages.batchStyleApplied',
      message: `已批量套用样式 ${key}`,
      params: { key },
      applied: patches.length,
      skipped: ids.length - patches.length,
    }
  }

  function updatePageMeta(patch: LowcodePageMetaPatch): void {
    commit((draft) => {
      if (patch.title !== undefined) draft.pageMeta.title = patch.title
      if (patch.titleI18nKey !== undefined) {
        if (patch.titleI18nKey === null) delete draft.pageMeta.titleI18nKey
        else draft.pageMeta.titleI18nKey = patch.titleI18nKey
      }
      if (patch.routeH5 !== undefined || patch.routeMiniProgram !== undefined) {
        if (!draft.pageMeta.route) draft.pageMeta.route = {}
        if (patch.routeH5 !== undefined) draft.pageMeta.route.h5 = patch.routeH5
        if (patch.routeMiniProgram !== undefined) draft.pageMeta.route.miniProgram = patch.routeMiniProgram
      }
      // 页面级外观三项：`null` 走 delete（真正从 schema 移除），不写空对象——
      // 空对象 `{}` 会占着 navigation 但缺必填 style，发布校验必然失败。
      if (patch.pageBackground !== undefined) {
        if (patch.pageBackground === null) delete draft.pageMeta.pageBackground
        else draft.pageMeta.pageBackground = patch.pageBackground
      }
      if (patch.navigation !== undefined) {
        if (patch.navigation === null) delete draft.pageMeta.navigation
        else draft.pageMeta.navigation = { ...patch.navigation }
      }
      if (patch.share !== undefined) {
        if (patch.share === null) delete draft.pageMeta.share
        else draft.pageMeta.share = { ...patch.share }
      }
    }, undefined, STEP_LABEL.updatePageMeta)
  }

  function updatePageKey(pageKey: string): void {
    if (page.value && page.value.pageKey === pageKey) return
    commit((draft) => {
      draft.pageKey = pageKey
    }, undefined, STEP_LABEL.updatePageKey)
  }

  /**
   * 设置页面主题（root.themeRef）。空串/undefined 表示"不指定主题"（端侧回退默认主题）。
   *
   * 只接受**已登记主题**：ref 不在注册表内一律拒绝——否则编辑器可以选出一个端侧解析不出的
   * 主题，端侧静默回退默认色，失败被掩盖。主题库出处见 api-contract/lowcode/theme-registry。
   */
  function updatePageTheme(themeRef: string | undefined): LowcodePageSettingResult {
    const next = themeRef && themeRef.trim() ? themeRef.trim() : undefined
    if (next !== undefined && !findThemeDefinition(next)) {
      return { ok: false, code: 'messages.pageThemeUnregistered', message: '主题未登记', params: { ref: next } }
    }
    if ((page.value?.themeRef ?? undefined) === next) {
      return { ok: false, code: 'messages.pageThemeUnchanged', message: '主题未变化', params: { ref: next ?? '' } }
    }
    commit((draft) => {
      if (next === undefined) delete draft.themeRef
      else draft.themeRef = next
    }, undefined, STEP_LABEL.updatePageTheme)
    return { ok: true, code: 'messages.pageThemeApplied', message: '已设置页面主题', params: { ref: next ?? '' } }
  }

  /**
   * 设置页面投放端（root.target）。约束与 schema 一致：至少 1 项、至多 2 项、去重、仅白名单枚举。
   * 结果按白名单顺序归一化——同一集合无论点选次序都产出同一份 schema，避免无谓脏标记。
   */
  function updatePageTarget(targets: readonly string[]): LowcodePageSettingResult {
    const unique = [...new Set(targets)]
    const invalid = unique.filter((t) => !LOWCODE_PAGE_TARGETS.includes(t as LowcodePageTarget))
    if (invalid.length > 0) {
      return { ok: false, code: 'messages.pageTargetInvalid', message: '投放端取值非法', params: { targets: invalid.join(', ') } }
    }
    if (unique.length === 0) {
      return { ok: false, code: 'messages.pageTargetEmpty', message: '至少选择一个投放端', params: {} }
    }
    const next = LOWCODE_PAGE_TARGETS.filter((t) => unique.includes(t)) as LowcodePageTarget[]
    if (sameJsonValue(page.value?.target ?? [], next)) {
      return { ok: false, code: 'messages.pageTargetUnchanged', message: '投放端未变化', params: { targets: next.join(', ') } }
    }
    commit((draft) => {
      draft.target = next
    }, undefined, STEP_LABEL.updatePageTarget)
    return { ok: true, code: 'messages.pageTargetApplied', message: '已设置投放端', params: { targets: next.join(', ') } }
  }

  /** 页面级设置视图（标题/主题/投放端/路由/模板来源 + 页面级外观），供面板一次性读取。 */
  const pageSettings = computed(() => {
    const doc = page.value
    if (!doc) return null
    return {
      title: doc.pageMeta.title,
      themeRef: doc.themeRef,
      target: (doc.target ?? []) as readonly LowcodePageTarget[],
      routeH5: doc.pageMeta.route?.h5,
      routeMiniProgram: doc.pageMeta.route?.miniProgram,
      templateKey: doc.pageMeta.templateKey,
      pageBackground: doc.pageMeta.pageBackground,
      navigation: doc.pageMeta.navigation,
      share: doc.pageMeta.share,
    }
  })

  // ---------- 事件与动作编排（表单由 action-registry 派生，约束以校验器为准） ----------
  const pageActions = computed<LowcodeAction[]>(() => (page.value?.actions ?? []) as LowcodeAction[])

  function uniqueActionId(draft: LowcodePageSchemaV3, actionType: string): string {
    const taken = new Set((draft.actions ?? []).map((a) => String(a.id)))
    if (!taken.has(actionType)) return actionType
    let seq = 2
    while (taken.has(`${actionType}-${seq}`)) seq += 1
    return `${actionType}-${seq}`
  }

  function actionReferencedIn(doc: LowcodePageSchemaV3, actionId: string): boolean {
    for (const region of doc.regions) {
      // 递归整棵子树：旧实现只扫 region.nodes 顶层，容器内的子节点事件引用会被漏检，
      // 导致"被容器内按钮事件引用的动作"仍可被删除——回归点见 useLowcodeDocument.spec 同名用例。
      let hit = false
      forEachNodeDeep(region.nodes, (node) => {
        if ((node.events ?? []).some((e) => String(e.actionId) === actionId)) hit = true
      })
      if (hit) return true
    }
    for (const action of doc.actions ?? []) {
      if (action.actionType === 'login-gate' && String((action.config as Record<string, unknown>).continueActionId) === actionId) return true
    }
    return false
  }

  /** 事件是否在该组件 manifest 的 eventSchema 白名单内。 */
  function eventAllowedOnNode(nodeId: string, event: string): boolean {
    const located = locateNode(nodeId)
    if (!located) return false
    const resolution = resolveComponent(String(located.node.componentType), located.node.componentVersion)
    return resolution.status === 'ok' && resolution.manifest.eventSchema.some((e) => e.event === event)
  }

  /**
   * 绑定节点事件：一次提交完成（单条撤销记录）。
   * action.id 缺省 = 创建新动作并绑定（需 actionType+config）；
   * 给 action.id = 仅引用已有动作（不动动作本体，编辑走 upsertAction）。
   */
  function bindNodeEvent(
    nodeId: string,
    event: string,
    action: { id?: string; actionType?: string; config?: Record<string, unknown> },
  ): { ok: boolean; message: string; code?: string; params?: Record<string, unknown>; actionId?: string } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面', code: 'messages.noTemplate' }
    if (!eventAllowedOnNode(nodeId, event)) return { ok: false, message: `事件 ${event} 不在该组件声明的事件白名单内`, code: 'messages.eventNotAllowed', params: { event } }
    if (!action.id && (!action.actionType || resolveActionType(action.actionType).status !== 'ok')) {
      return { ok: false, message: `动作类型 ${action.actionType ?? ''} 未登记`, code: 'messages.actionTypeUnregistered', params: { type: action.actionType ?? '' } }
    }
    let result: { ok: boolean; message: string; code?: string; params?: Record<string, unknown>; actionId?: string } = { ok: false, message: '绑定失败', code: 'messages.bindFailed' }
    commit((draft) => {
      let slot: NodeSlot | null = null
      for (const region of draft.regions) {
        const found = findNodeSlot(region.nodes, nodeId)
        if (found) {
          slot = found
          break
        }
      }
      if (!slot) return
      const actions: LowcodeAction[] = [...((draft.actions ?? []) as LowcodeAction[])]
      let actionId = action.id ?? ''
      if (actionId) {
        if (!actions.some((a) => String(a.id) === actionId)) {
          result = { ok: false, message: `动作 ${actionId} 不存在`, code: 'messages.actionNotFound', params: { id: actionId } }
          return
        }
        // 引用已有：动作本体保持原样
      } else {
        actionId = uniqueActionId(draft, action.actionType!)
        actions.push({ id: actionId, actionType: action.actionType!, config: action.config ?? {} } as LowcodeAction)
      }
      draft.actions = actions
      const events = (slot.node.events ?? []).filter((e) => e.event !== event)
      events.push({ event, actionId } as NonNullable<LowcodeComponentNode['events']>[number])
      slot.array[slot.index] = { ...slot.node, events }
      result = { ok: true, message: `已绑定 ${event} → ${actionId}`, code: 'messages.bound', params: { event, actionId }, actionId }
    }, undefined, stepLabel('historySteps.bindEvent', `绑定事件 ${event}`, { event }))
    return result
  }

  /** 解绑节点事件（动作本体保留，供其他事件引用）。 */
  function unbindNodeEvent(nodeId: string, event: string): void {
    commit((draft) => {
      for (const region of draft.regions) {
        const slot = findNodeSlot(region.nodes, nodeId)
        if (!slot) continue
        const events = (slot.node.events ?? []).filter((e) => e.event !== event)
        slot.array[slot.index] = { ...slot.node, events }
        return
      }
    }, undefined, stepLabel('historySteps.unbindEvent', `解绑事件 ${event}`, { event }))
  }

  /** 创建/更新页面动作（不改动事件绑定）。 */
  function upsertAction(
    actionType: string,
    config: Record<string, unknown>,
    actionId?: string,
  ): { ok: boolean; message: string; code?: string; params?: Record<string, unknown>; actionId?: string } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面', code: 'messages.noTemplate' }
    if (resolveActionType(actionType).status !== 'ok') return { ok: false, message: `动作类型 ${actionType} 未登记`, code: 'messages.actionTypeUnregistered', params: { type: actionType } }
    let result: { ok: boolean; message: string; code?: string; params?: Record<string, unknown>; actionId?: string } = { ok: false, message: '保存失败', code: 'messages.actionSaveFailed' }
    commit((draft) => {
      const actions: LowcodeAction[] = [...((draft.actions ?? []) as LowcodeAction[])]
      if (actionId) {
        const index = actions.findIndex((a) => String(a.id) === actionId)
        if (index < 0) {
          result = { ok: false, message: `动作 ${actionId} 不存在`, code: 'messages.actionNotFound', params: { id: actionId } }
          return
        }
        actions[index] = { ...actions[index], actionType, config } as LowcodeAction
        draft.actions = actions
        result = { ok: true, message: `动作 ${actionId} 已更新`, code: 'messages.actionUpdated', params: { id: actionId }, actionId }
        return
      }
      const id = uniqueActionId(draft, actionType)
      actions.push({ id, actionType, config } as LowcodeAction)
      draft.actions = actions
      result = { ok: true, message: `已创建动作 ${id}`, code: 'messages.actionCreated', params: { id }, actionId: id }
    }, undefined, actionId ? STEP_LABEL.saveAction : STEP_LABEL.newAction)
    return result
  }

  /** 删除页面动作：仍被事件或其他动作（login-gate 续链）引用时拒绝。 */
  function removeAction(actionId: string): { ok: boolean; message: string; code?: string; params?: Record<string, unknown> } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面', code: 'messages.noTemplate' }
    if (!(page.value.actions ?? []).some((a) => String(a.id) === actionId)) return { ok: false, message: `动作 ${actionId} 不存在`, code: 'messages.actionNotFound', params: { id: actionId } }
    if (actionReferencedIn(page.value, actionId)) return { ok: false, message: `动作 ${actionId} 仍被引用，请先解绑事件`, code: 'messages.actionReferenced', params: { id: actionId } }
    commit((draft) => {
      draft.actions = ((draft.actions ?? []) as LowcodeAction[]).filter((a) => String(a.id) !== actionId)
    }, undefined, STEP_LABEL.removeAction)
    return { ok: true, message: `动作 ${actionId} 已删除`, code: 'messages.actionDeleted', params: { id: actionId } }
  }

  // ---------- 数据绑定（数据源/字段白名单以 data-source-registry 与组件 manifest 为准） ----------
  const pageDataBindings = computed<LowcodeDataBinding[]>(
    () => (page.value?.dataBindings ?? []) as LowcodeDataBinding[],
  )

  /** 可绑定数据的节点候选：**任意深度**，按文档顺序（区域序 → 深度优先）。
   *  为什么不能只看区域顶层：契约对绑定目标只要求"本页存在的节点 id"（存在性，非顶层），
   *  运行时 overlay 也已按任意深度注入（`apply-overlays.ts`）——UI 候选列表若仍只列顶层，
   *  用户就无法给容器内的 data-list 建绑定，能力与契约/运行时不一致。
   *  重复 id 由校验器单独报（ID_DUPLICATED），此处不去重以免掩盖问题。 */
  const dataBindableNodes = computed<Array<{ id: string; componentType: string }>>(() => {
    const out: Array<{ id: string; componentType: string }> = []
    if (!page.value) return out
    for (const region of page.value.regions) {
      forEachNodeDeep(region.nodes, (node) => {
        const componentType = String(node.componentType)
        const resolution = resolveComponent(componentType, node.componentVersion)
        if (resolution.status === 'ok' && resolution.manifest.dataBindingSchema) {
          out.push({ id: String(node.id), componentType })
        }
      })
    }
    return out
  })

  /** 每个目标节点只保留一条绑定：同 targetNodeId 再保存 = 覆盖；与现存绑定完全相同时不产生撤销记录。
   *  映射按集合语义比较（逐条 from/to 匹配，顺序无关）——用户在面板里调整行序不产生冗余撤销记录。 */
  function upsertDataBinding(
    targetNodeId: string,
    sourceId: string,
    fieldMapping: ReadonlyArray<{ from: string; to: string }>,
  ): { ok: boolean; message: string; code?: string; params?: Record<string, unknown> } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面', code: 'messages.noTemplate' }
    const normalized = fieldMapping.map((m) => ({ from: m.from, to: m.to }))
    const existing = (page.value.dataBindings ?? []).find((b) => String(b.targetNodeId) === targetNodeId)
    if (existing && existing.sourceId === sourceId
      && existing.fieldMapping.length === normalized.length
      && normalized.every((m) => existing.fieldMapping.some((e) => e.from === m.from && e.to === m.to))) {
      return { ok: true, message: '绑定未变化', code: 'messages.bindingUnchanged' }
    }
    const registration = findDataSource(sourceId)
    if (!registration) return { ok: false, message: `数据源 ${sourceId} 未在白名单登记`, code: 'messages.bindingSourceUnknown', params: { source: sourceId } }
    const located = locateNode(targetNodeId)
    if (!located) return { ok: false, message: `目标节点 ${targetNodeId} 不存在`, code: 'messages.bindingTargetNodeMissing', params: { node: targetNodeId } }
    const resolution = resolveComponent(String(located.node.componentType), located.node.componentVersion)
    if (resolution.status !== 'ok') return { ok: false, message: '目标组件未在注册表登记', code: 'messages.bindingComponentUnregistered' }
    const bindingSchema = resolution.manifest.dataBindingSchema
    if (!bindingSchema) return { ok: false, message: `组件 ${located.node.componentType} 不支持数据绑定`, code: 'messages.bindingUnsupported', params: { type: located.node.componentType } }
    if (fieldMapping.length === 0) return { ok: false, message: '至少需要一条字段映射', code: 'messages.bindingNoMapping' }
    if (fieldMapping.length > LOWCODE_SCHEMA_LIMITS.MAX_FIELD_MAPPINGS) {
      return { ok: false, message: `字段映射最多 ${LOWCODE_SCHEMA_LIMITS.MAX_FIELD_MAPPINGS} 条`, code: 'messages.bindingTooManyMappings', params: { max: LOWCODE_SCHEMA_LIMITS.MAX_FIELD_MAPPINGS } }
    }
    // 全页绑定条数配额：契约按 `dataBindings.length > MAX_DATA_BINDINGS` 判定（32 条合法），
    // 编辑器此前只在 fieldMapping 上做了配额预检 ⇒ 可建到第 33 条，**保存时才**被契约拒绝
    // （"编辑器收下了合同不接受的状态"，与 §四十一 同族的能力/契约不一致）。
    // 判据用 `existing === undefined`：更新已有目标不增加条数，不应受配额限制；
    // 用 `>=`：已有 32 条时再新增第 33 条必然越界。
    // 复用契约的 `validationMsgs.dataBindingsMax`（四语言已有抄本）⇒ 与校验器文案同键，不漂移、不新增 i18n 键。
    if (existing === undefined && (page.value.dataBindings ?? []).length >= LOWCODE_SCHEMA_LIMITS.MAX_DATA_BINDINGS) {
      return { ok: false, message: `全页数据绑定最多 ${LOWCODE_SCHEMA_LIMITS.MAX_DATA_BINDINGS} 条`, code: 'validationMsgs.dataBindingsMax', params: { max: LOWCODE_SCHEMA_LIMITS.MAX_DATA_BINDINGS } }
    }
    for (const mapping of fieldMapping) {
      if (!registration.fields.some((f) => String(mapping.from) === f.name || String(mapping.from).startsWith(`${f.name}.`))) {
        return { ok: false, message: `字段 "${String(mapping.from)}" 不在数据源 ${sourceId} 白名单内`, code: 'messages.bindingFieldForbidden', params: { field: String(mapping.from), source: sourceId } }
      }
      if (!bindingSchema.fieldMappingTargets.includes(String(mapping.to))) {
        return { ok: false, message: `写入目标 "${String(mapping.to)}" 不在组件声明的绑定面 [${bindingSchema.fieldMappingTargets.join(', ')}] 内`, code: 'messages.bindingTargetInvalid', params: { target: String(mapping.to), targets: bindingSchema.fieldMappingTargets.join(', ') } }
      }
    }
    commit((draft) => {
      const bindings: LowcodeDataBinding[] = [...((draft.dataBindings ?? []) as LowcodeDataBinding[])]
      const binding: LowcodeDataBinding = {
        sourceId,
        targetNodeId,
        fieldMapping: fieldMapping.map((m) => ({ from: m.from, to: m.to })),
      } as LowcodeDataBinding
      const index = bindings.findIndex((b) => String(b.targetNodeId) === targetNodeId)
      if (index >= 0) bindings[index] = binding
      else bindings.push(binding)
      draft.dataBindings = bindings
    }, undefined, STEP_LABEL.saveBinding)
    return { ok: true, message: `已绑定 ${targetNodeId} ← ${sourceId}`, code: 'messages.bindingSaved', params: { node: targetNodeId, source: sourceId } }
  }

  function removeDataBinding(targetNodeId: string): { ok: boolean; message: string; code?: string; params?: Record<string, unknown> } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面', code: 'messages.noTemplate' }
    if (!(page.value.dataBindings ?? []).some((b) => String(b.targetNodeId) === targetNodeId)) {
      return { ok: false, message: `节点 ${targetNodeId} 没有数据绑定`, code: 'messages.bindingNotFound', params: { node: targetNodeId } }
    }
    commit((draft) => {
      draft.dataBindings = ((draft.dataBindings ?? []) as LowcodeDataBinding[])
        .filter((b) => String(b.targetNodeId) !== targetNodeId)
    }, undefined, STEP_LABEL.removeBinding)
    return { ok: true, message: `已解除 ${targetNodeId} 的数据绑定`, code: 'messages.bindingRemoved', params: { node: targetNodeId } }
  }

  const selectedNode = computed<LowcodeComponentNode | null>(() => {
    if (!selectedNodeId.value || !page.value) return null
    return locateNode(selectedNodeId.value)?.node ?? null
  })

  /** 选中节点到根（含自身）的节点链；用于判断它是否落在循环容器子树内。 */
  function ancestorChain(nodeId: string): LowcodeComponentNode[] {
    if (!page.value) return []
    const chain: LowcodeComponentNode[] = []
    const walk = (nodes: readonly LowcodeComponentNode[]): boolean => {
      for (const node of nodes) {
        chain.push(node)
        if (String(node.id) === nodeId) return true
        if (Array.isArray(node.nodes) && walk(node.nodes)) return true
        chain.pop()
      }
      return false
    }
    for (const region of page.value.regions) {
      if (walk(region.nodes ?? [])) return chain
    }
    return []
  }

  // ---------- 多选、几何对齐/分布与批量操作（对标 Figma / Webflow 的多选动线） ----------

  /** 选中节点：additive=true 为加选（重复命中即反选，Figma 的 Ctrl/Shift 点选语义）。 */
  function selectNode(nodeId: string, additive = false): void {
    if (!locateNode(nodeId)) return
    if (!additive) {
      setPrimarySelection(nodeId)
      return
    }
    const next = selectedNodeIds.value.includes(nodeId)
      ? selectedNodeIds.value.filter((id) => id !== nodeId)
      : [...selectedNodeIds.value, nodeId]
    selectedNodeIds.value = next
    selectedNodeId.value = next.length > 0 ? next[next.length - 1]! : null
  }

  function clearSelection(): void {
    setPrimarySelection(null)
  }

  /** 全选（当前页面所有节点，深度优先顺序）。 */
  function selectAll(): void {
    if (!page.value) return
    const ids: string[] = []
    for (const region of page.value.regions) forEachNodeDeep(region.nodes, (node) => ids.push(String(node.id)))
    selectedNodeIds.value = ids
    selectedNodeId.value = ids.length > 0 ? ids[ids.length - 1]! : null
  }

  /** 同级上下界：上下文菜单据此决定「上移/下移/置顶/置底」是否可用。 */
  function siblingBounds(nodeId: string): { canMoveUp: boolean; canMoveDown: boolean } {
    const located = locateNode(nodeId)
    if (!located) return { canMoveUp: false, canMoveDown: false }
    return {
      canMoveUp: located.index > 0,
      canMoveDown: located.index < located.parentArray.length - 1,
    }
  }

  /** 直接父级信息：parentIsRegion 决定「选中父级」在菜单里是否指向容器节点。 */
  function nodeParentInfo(nodeId: string): { parentId: string; parentIsRegion: boolean } | null {
    const located = locateNode(nodeId)
    if (!located) return null
    const parentIsRegion = (page.value?.regions ?? []).some((region) => region.id === located.parentId)
    return { parentId: located.parentId, parentIsRegion }
  }

  /** 读取长度样式（数字 / 数字串 / {value,unit}）的数值部分；读不出返回 null。 */
  function readLength(value: unknown): number | null {
    if (typeof value === 'number' && Number.isFinite(value)) return value
    if (typeof value === 'string') {
      const parsed = Number.parseFloat(value)
      return Number.isFinite(parsed) ? parsed : null
    }
    if (typeof value === 'object' && value !== null) {
      const inner = (value as { value?: unknown }).value
      if (typeof inner === 'number' && Number.isFinite(inner)) return inner
    }
    return null
  }

  interface SelectionGeometryEntry {
    id: string
    parentId: string
    /** left/top 均可读 = 参与几何运算（自由定位子集）。 */
    absolute: boolean
    left: number
    top: number
    width: number
    height: number
  }

  /**
   * 选区几何：对齐/分布只对「同父 + left/top 可读」的子集成立（混合父级无明确语义）。
   * `absolute` 为 false 的节点不参与运算，但仍计入 `count`——能力位据此整组禁用，
   * 而不是悄悄只对齐其中一部分（那会让运营以为"对齐坏了"）。
   */
  const selectionGeometry = computed(() => {
    const entries: SelectionGeometryEntry[] = selectedNodeIds.value.map((id) => {
      const located = locateNode(id)
      const style = (located?.node.style ?? {}) as Record<string, unknown>
      const left = readLength(style.left)
      const top = readLength(style.top)
      return {
        id,
        parentId: located?.parentId ?? '',
        absolute: left !== null && top !== null,
        left: left ?? 0,
        top: top ?? 0,
        width: readLength(style.width) ?? 0,
        height: readLength(style.height) ?? 0,
      }
    })
    const flags = multiSelectGeometry(entries.map((e) => ({ parentId: e.parentId, absolute: e.absolute })))
    return { count: selectedNodeIds.value.length, entries, ...flags }
  })

  /** 草稿内的节点槽位定位（写路径用；`locateNode` 只读当前 page）。 */
  function findSlotInDraft(draft: LowcodePageSchemaV3, nodeId: string): NodeSlot | null {
    for (const region of draft.regions) {
      const slot = findNodeSlot(region.nodes, nodeId)
      if (slot) return slot
    }
    return null
  }

  /** 批量写样式（一次提交 = 单条撤销记录）；patch 值为 undefined 表示该轴不动。 */
  function applyStylePatches(
    patches: ReadonlyMap<string, { left?: number; top?: number }>,
    label: HistoryStepLabel,
  ): boolean {
    if (patches.size === 0) return false
    commit((draft) => {
      for (const [id, patch] of patches) {
        const slot = findSlotInDraft(draft, id)
        if (!slot) continue
        const style: Record<string, unknown> = { ...(slot.node.style as Record<string, unknown> | undefined) }
        if (patch.left !== undefined) style.left = patch.left
        if (patch.top !== undefined) style.top = patch.top
        slot.array[slot.index] = { ...slot.node, style }
      }
    }, undefined, label)
    return true
  }

  /** 几何子集 + 同父守卫：不满足时返回 null（不产生空撤销记录）。 */
  function geometrySiblings(): SelectionGeometryEntry[] | null {
    const eligible = selectionGeometry.value.entries.filter((entry) => entry.absolute)
    if (eligible.length < 2) return null
    const parent = eligible[0]!.parentId
    if (!eligible.every((entry) => entry.parentId === parent)) return null
    return eligible
  }

  /** 对齐选中节点（仅同父绝对定位子集）：一次提交完成。返回是否真的产生变更。 */
  function alignSelected(axis: LowcodeAlignAxis): boolean {
    const entries = geometrySiblings()
    if (!entries) return false
    const minLeft = Math.min(...entries.map((e) => e.left))
    const maxRight = Math.max(...entries.map((e) => e.left + e.width))
    const minTop = Math.min(...entries.map((e) => e.top))
    const maxBottom = Math.max(...entries.map((e) => e.top + e.height))
    const patches = new Map<string, { left?: number; top?: number }>()
    for (const entry of entries) {
      let next: { left?: number; top?: number }
      switch (axis) {
        case 'left': next = { left: minLeft }; break
        case 'right': next = { left: maxRight - entry.width }; break
        case 'top': next = { top: minTop }; break
        case 'bottom': next = { top: maxBottom - entry.height }; break
        case 'center-h': next = { left: (minLeft + maxRight) / 2 - entry.width / 2 }; break
        default: next = { top: (minTop + maxBottom) / 2 - entry.height / 2 }
      }
      const changed = (next.left !== undefined && Math.abs(next.left - entry.left) > 1e-6)
        || (next.top !== undefined && Math.abs(next.top - entry.top) > 1e-6)
      if (changed) patches.set(entry.id, next)
    }
    return applyStylePatches(patches, stepLabel('historySteps.align', `对齐 ${axis}`, { axis }))
  }

  /** 等距分布（≥3 个同父绝对定位节点）：首尾不动，中间节点按锚点均分。 */
  function distributeSelected(axis: 'h' | 'v'): boolean {
    const entries = geometrySiblings()
    if (!entries || entries.length < 3) return false
    const sorted = [...entries].sort((a, b) => (axis === 'h' ? a.left - b.left : a.top - b.top))
    const first = sorted[0]!
    const last = sorted[sorted.length - 1]!
    const span = axis === 'h' ? last.left - first.left : last.top - first.top
    const step = span / (sorted.length - 1)
    const patches = new Map<string, { left?: number; top?: number }>()
    sorted.forEach((entry, index) => {
      if (index === 0 || index === sorted.length - 1) return
      const value = (axis === 'h' ? first.left : first.top) + step * index
      const current = axis === 'h' ? entry.left : entry.top
      if (Math.abs(value - current) <= 1e-6) return
      patches.set(entry.id, axis === 'h' ? { left: value } : { top: value })
    })
    return applyStylePatches(patches, stepLabel('historySteps.distribute', `分布 ${axis}`, { axis }))
  }

  /** 方向键微调：对选区中 left/top 可读的节点逐点偏移（不强制同父，符合"移动选中项"直觉）。 */
  function nudgeSelected(dx: number, dy: number): boolean {
    if (dx === 0 && dy === 0) return false
    const eligible = selectionGeometry.value.entries.filter((entry) => entry.absolute)
    if (eligible.length === 0) return false
    const patches = new Map<string, { left?: number; top?: number }>()
    // 负坐标会被发布校验放行，但运行时表现为溢出/裁切到画布外；键盘微调先在下界兜住（AD-5）。
    for (const entry of eligible) patches.set(entry.id, { left: Math.max(0, entry.left + dx), top: Math.max(0, entry.top + dy) })
    return applyStylePatches(patches, stepLabel('historySteps.nudge', `微调 ${dx},${dy}`, { dx, dy }))
  }

  /** 批量删除选中节点：一次提交；同步剪除指向被删子树的悬垂数据绑定。 */
  function removeSelected(): boolean {
    const ids = [...selectedNodeIds.value]
    if (ids.length === 0) return false
    commit((draft) => {
      const removed = new Set<string>()
      for (const id of ids) {
        const slot = findSlotInDraft(draft, id)
        if (!slot) continue
        forEachNodeDeep([slot.node], (node) => removed.add(String(node.id)))
        slot.array.splice(slot.index, 1)
      }
      if (draft.dataBindings && removed.size > 0) {
        draft.dataBindings = (draft.dataBindings as LowcodeDataBinding[])
          .filter((binding) => !removed.has(String(binding.targetNodeId)))
      }
    }, undefined, stepLabel('historySteps.removeMany', `删除 ${ids.length} 个节点`, { n: ids.length }))
    clearSelection()
    return true
  }

  /** 批量复制选中节点：每个副本紧随其源之后；选区接管全部副本。
   *  与 duplicateNode 同口径——数据绑定随子树搬运并改写 targetNodeId。
   *  同时选中容器与其子节点时，两者各自的副本都会拿到一份绑定（共 2 条），这是正确的：
   *  确实产生了两个需要数据的节点。 */
  function duplicateSelected(): boolean {
    const ids = [...selectedNodeIds.value]
    if (ids.length === 0) return false
    const created: string[] = []
    commit((draft) => {
      for (const id of ids) {
        const slot = findSlotInDraft(draft, id)
        if (!slot) continue
        const taken = new Set<string>()
        for (const region of draft.regions) forEachNodeDeep(region.nodes, (node) => taken.add(String(node.id)))
        let candidate = `${String(slot.node.id)}-copy`
        let seq = 2
        while (taken.has(candidate)) {
          candidate = `${String(slot.node.id)}-copy-${seq}`
          seq += 1
        }
        const idMap = new Map<string, string>()
        const copy = regenSubtreeIds(slot.node, draft, new Set<string>(), idMap)
        copy.id = candidate
        idMap.set(String(slot.node.id), candidate)
        slot.array.splice(slot.index + 1, 0, copy)
        const carried = cloneBindingsForSubtree((draft.dataBindings ?? []) as LowcodeDataBinding[], idMap)
        if (carried.length > 0) draft.dataBindings = [...((draft.dataBindings ?? []) as LowcodeDataBinding[]), ...carried]
        created.push(candidate)
      }
    }, undefined, stepLabel('historySteps.duplicateMany', `复制 ${ids.length} 个节点`, { n: ids.length }))
    if (created.length > 0) {
      selectedNodeIds.value = created
      selectedNodeId.value = created[created.length - 1]!
    }
    return created.length > 0
  }

  interface NodeSummaryNode {
    id: string
    componentType: string
    isContainer: boolean
    nodes: NodeSummaryNode[]
  }

  const nodeSummaries = computed(() => {
    if (!page.value) return []
    const summarize = (node: LowcodeComponentNode): NodeSummaryNode => ({
      id: String(node.id),
      componentType: String(node.componentType),
      isContainer: Array.isArray(node.nodes),
      nodes: (Array.isArray(node.nodes) ? node.nodes : []).map(summarize),
    })
    return page.value.regions.map((region) => ({
      id: region.id,
      layoutType: region.layout?.type ?? 'stack',
      nodes: region.nodes.map(summarize),
    }))
  })

  const validationReport = computed<LowcodeValidationReport>(() => {
    if (!page.value) return { errors: [], warnings: [] }
    const errors: LowcodeSchemaIssue[] = []
    // validateLowcodePageSchema 是纯校验（不改输入、value 返回原引用），无需深拷贝防御
    const structural = validateLowcodePageSchema(page.value)
    if (!structural.ok) errors.push(...structural.issues)
    const { blocking, advisories } = checkSchemaAgainstRegistry(page.value)
    errors.push(...blocking)
    return { errors, warnings: advisories }
  })

  const byteSize = computed(() => (page.value ? utf8ByteLength(JSON.stringify(page.value)) : 0))

  function toJson(): string {
    if (!page.value) throw new Error('页面未初始化：请先从模板新建')
    // 3.1 升版判据：出现容器节点即声明 3.1，纯 3.0 文档保持原版本（字节兼容）
    return JSON.stringify(upgradeSchemaVersion(page.value as { schemaVersion: string }))
  }

  function loadFromJson(text: string): { ok: boolean; message: string; code?: string; params?: Record<string, unknown> } {
    let parsed: unknown
    try {
      parsed = JSON.parse(text)
    } catch {
      return { ok: false, message: '草稿不是合法 JSON', code: 'messages.draftNotJson' }
    }
    const result = validateLowcodePageSchema(parsed)
    if (!result.ok) {
      return { ok: false, message: `草稿未通过 Schema 校验（${result.issues.length} 个问题），已拒绝载入`, code: 'messages.draftSchemaRejected', params: { n: result.issues.length } }
    }
    page.value = clonePage(result.value)
    // 旧草稿可能仍声明 maxNodes:300 / maxSchemaBytes:262144（模板在 2026-11-29 之前的历史值）。
    // 平台现在支持 1000 节点 / 512KB，若原样保留，运营在旧页面加节点后会被自己的
    // compatibility 字段挡住保存——载入时抬到平台当前上限，下一次保存即完成迁移。
    raiseCompatibilityToPlatform(page.value)
    history.value = []
    future.value = []
    stateLabels.value = [STEP_LABEL.loadDraft]
    futureLabels.value = []
    lastCoalesceKey = null
    savedSnapshot = page.value
    dirty.value = false
    selectedRegionId.value = page.value.regions[0]?.id ?? null
    setPrimarySelection(null)
    return { ok: true, message: '草稿已载入', code: 'messages.draftLoaded' }
  }

  return {
    page,
    dirty,
    selectedRegionId,
    selectedNodeId,
    selectedNodeIds,
    selectedNode,
    ancestorChain,
    selectionGeometry,
    nodeSummaries,
    validationReport,
    byteSize,
    canUndo,
    canRedo,
    historyEntries,
    restoreTo,
    locateNode,
    selectNode,
    clearSelection,
    selectAll,
    siblingBounds,
    nodeParentInfo,
    alignSelected,
    distributeSelected,
    nudgeSelected,
    removeSelected,
    duplicateSelected,
    instantiateFromTemplate,
    addNode,
    removeNode,
    duplicateNode,
    copyNode,
    copyNodes,
    pasteNode,
    insertNodeSnapshot,
    moveNode,
    moveNodeTo,
    updateNodeProps,
    updateNodeStyle,
    applyStyleToSelection,
    updateNodeVisibleWhen,
    updatePageMeta,
    updatePageKey,
    updatePageTheme,
    updatePageTarget,
    pageSettings,
    pageActions,
    bindNodeEvent,
    unbindNodeEvent,
    upsertAction,
    removeAction,
    pageDataBindings,
    dataBindableNodes,
    upsertDataBinding,
    removeDataBinding,
    undo,
    redo,
    markSaved,
    toJson,
    loadFromJson,
  }
}

export type LowcodeDocumentStore = ReturnType<typeof useLowcodeDocument>
