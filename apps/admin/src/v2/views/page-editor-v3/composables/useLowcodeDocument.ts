/**
 * 低代码编辑器文档核心（阶段三，工程手册 §5.1）。
 *
 * 职责：文档状态、选中态、插入/排序/复制/删除、撤销/重做、
 * Schema+注册表双校验报告、草稿 JSON 序列化。
 * 刻意不含 DOM/网络：网络保存由视图层注入（createPageDraft/appendPageDraft）。
 */
import { computed, ref } from 'vue'
import type { components } from '../../../../../../../packages/api-contract/generated/typescript/schema'
import {
  checkSchemaAgainstRegistry,
  resolveComponent,
} from '../../../../../../../packages/api-contract/src/lowcode/component-registry'
import {
  utf8ByteLength,
  validateLowcodePageSchema,
  type LowcodeSchemaIssue,
} from '../../../../../../../packages/api-contract/src/lowcode/page-schema-v3'
import { instantiateTemplate, type LowcodeTemplateInstantiateOptions } from '../../../../../../../packages/api-contract/src/lowcode/templates'
import { defaultPropsFor } from '../panel'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']
type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

const MAX_HISTORY = 50

export interface LowcodeValidationReport {
  errors: LowcodeSchemaIssue[]
  warnings: LowcodeSchemaIssue[]
}

export interface LowcodePageMetaPatch {
  title?: string
  routeH5?: string
  routeMiniProgram?: string
}

function clonePage(page: LowcodePageSchemaV3): LowcodePageSchemaV3 {
  return JSON.parse(JSON.stringify(page)) as LowcodePageSchemaV3
}

function nodeView(node: LowcodeComponentNode): { id: string; componentType: string } {
  return { id: String(node.id), componentType: String(node.componentType) }
}

export function useLowcodeDocument(initial: LowcodePageSchemaV3 | null = null) {
  const page = ref<LowcodePageSchemaV3 | null>(initial ? clonePage(initial) : null)
  const selectedRegionId = ref<string | null>(null)
  const selectedNodeId = ref<string | null>(null)
  const dirty = ref(false)
  const history = ref<string[]>([])
  const future = ref<string[]>([])

  function commit(mutate: (draft: LowcodePageSchemaV3) => void): void {
    if (!page.value) return
    history.value.push(JSON.stringify(page.value))
    if (history.value.length > MAX_HISTORY) history.value.shift()
    future.value = []
    mutate(page.value)
    dirty.value = true
  }

  const canUndo = computed(() => history.value.length > 0)
  const canRedo = computed(() => future.value.length > 0)

  function undo(): void {
    if (!page.value || history.value.length === 0) return
    future.value.push(JSON.stringify(page.value))
    page.value = JSON.parse(history.value.pop()!) as LowcodePageSchemaV3
  }

  function redo(): void {
    if (!page.value || future.value.length === 0) return
    history.value.push(JSON.stringify(page.value))
    page.value = JSON.parse(future.value.pop()!) as LowcodePageSchemaV3
  }

  function instantiateFromTemplate(templateKey: string, overrides: LowcodeTemplateInstantiateOptions = {}): void {
    page.value = instantiateTemplate(templateKey, overrides)
    history.value = []
    future.value = []
    dirty.value = false
    selectedRegionId.value = page.value.regions[0]?.id ?? null
    selectedNodeId.value = null
  }

  function locateNode(nodeId: string): { regionIndex: number; nodeIndex: number; node: LowcodeComponentNode } | null {
    const regions = page.value?.regions ?? []
    for (const [regionIndex, region] of regions.entries()) {
      const nodeIndex = region.nodes.findIndex((n) => String(n.id) === nodeId)
      if (nodeIndex >= 0) return { regionIndex, nodeIndex, node: region.nodes[nodeIndex] }
    }
    return null
  }

  function uniqueNodeId(draft: LowcodePageSchemaV3, componentType: string): string {
    const taken = new Set<string>()
    for (const region of draft.regions) {
      for (const node of region.nodes) taken.add(String(node.id))
    }
    if (!taken.has(componentType)) return componentType
    let seq = 2
    while (taken.has(`${componentType}-${seq}`)) seq += 1
    return `${componentType}-${seq}`
  }

  function addNode(componentType: string, regionId?: string | null,
                   beforeNodeId?: string | null): { ok: boolean; message: string } {
    if (!page.value) return { ok: false, message: '请先从模板新建页面' }
    const resolution = resolveComponent(componentType)
    if (resolution.status !== 'ok') return { ok: false, message: `组件 ${componentType} 不在注册表或版本不兼容` }
    const targetRegionId = regionId ?? selectedRegionId.value ?? page.value.regions[0]?.id ?? null
    if (!targetRegionId) return { ok: false, message: '没有可插入的区域' }
    let createdId = ''
    commit((draft) => {
      const region = draft.regions.find((r) => r.id === targetRegionId)
      if (!region) return
      createdId = uniqueNodeId(draft, componentType)
      const node: LowcodeComponentNode = {
        id: createdId,
        componentType,
        componentVersion: resolution.manifest.componentVersion,
        props: defaultPropsFor(resolution.manifest),
        style: {},
        events: [],
        visibleWhen: null,
      }
      // beforeNodeId 给出插入锚点（拖到指定位置）；找不到锚点或缺省 = 追加到末尾
      const insertAt = beforeNodeId
        ? region.nodes.findIndex((candidate) => String(candidate.id) === beforeNodeId)
        : -1
      if (insertAt >= 0) region.nodes.splice(insertAt, 0, node)
      else region.nodes.push(node)
    })
    if (createdId) {
      selectedRegionId.value = targetRegionId
      selectedNodeId.value = createdId
    }
    return { ok: createdId !== '', message: createdId ? `已插入 ${createdId}` : '插入失败：区域不存在' }
  }

  function removeNode(nodeId: string): void {
    commit((draft) => {
      for (const region of draft.regions) {
        const index = region.nodes.findIndex((n) => String(n.id) === nodeId)
        if (index >= 0) {
          region.nodes.splice(index, 1)
          return
        }
      }
    })
    if (selectedNodeId.value === nodeId) selectedNodeId.value = null
  }

  function duplicateNode(nodeId: string): void {
    commit((draft) => {
      for (const region of draft.regions) {
        const index = region.nodes.findIndex((n) => String(n.id) === nodeId)
        if (index >= 0) {
          const copy = JSON.parse(JSON.stringify(region.nodes[index])) as LowcodeComponentNode
          const taken = new Set<string>()
          for (const r of draft.regions) for (const n of r.nodes) taken.add(String(n.id))
          let candidate = `${nodeView(copy).id}-copy`
          let seq = 2
          while (taken.has(candidate)) {
            candidate = `${nodeView(copy).id}-copy-${seq}`
            seq += 1
          }
          copy.id = candidate
          region.nodes.splice(index + 1, 0, copy)
          return
        }
      }
    })
  }

  function moveNode(nodeId: string, delta: -1 | 1): void {
    commit((draft) => {
      for (const region of draft.regions) {
        const index = region.nodes.findIndex((n) => String(n.id) === nodeId)
        const target = index + delta
        if (index >= 0 && target >= 0 && target < region.nodes.length) {
          const [node] = region.nodes.splice(index, 1)
          region.nodes.splice(target, 0, node)
          return
        }
      }
    })
  }

  /**
   * 拖拽排序/跨区移动：把节点移动到目标区域中 beforeNodeId 之前（null = 追加到末尾）。
   * 等价位置（同区放到自身之前之后、同区追加到末尾）在进入历史**之前**拦截返回 false，
   * 不产生空撤销记录；成功后选区跟随到新位置。
   */
  function moveNodeTo(nodeId: string, targetRegionId: string, beforeNodeId: string | null): boolean {
    if (!page.value) return false
    const located = locateNode(nodeId)
    if (!located) return false
    const sourceRegion = page.value.regions[located.regionIndex]
    const targetRegion = page.value.regions.find((region) => region.id === targetRegionId)
    if (!targetRegion) return false
    const sameRegion = sourceRegion.id === targetRegionId
    if (sameRegion) {
      const afterSelf = located.nodeIndex + 1 < sourceRegion.nodes.length
        ? String(sourceRegion.nodes[located.nodeIndex + 1].id)
        : null
      if (beforeNodeId === nodeId || (beforeNodeId === null && located.nodeIndex === sourceRegion.nodes.length - 1)
        || (beforeNodeId !== null && afterSelf === beforeNodeId)) {
        return false
      }
    }
    commit((draft) => {
      let source: (typeof draft.regions)[number] | null = null
      let from = -1
      for (const region of draft.regions) {
        const index = region.nodes.findIndex((node) => String(node.id) === nodeId)
        if (index >= 0) {
          source = region
          from = index
          break
        }
      }
      if (!source) return
      const target = draft.regions.find((region) => region.id === targetRegionId)
      if (!target) return
      const [node] = source.nodes.splice(from, 1)
      let insertAt = beforeNodeId
        ? target.nodes.findIndex((candidate) => String(candidate.id) === beforeNodeId)
        : target.nodes.length
      if (insertAt < 0) insertAt = target.nodes.length
      target.nodes.splice(insertAt, 0, node)
    })
    selectedRegionId.value = targetRegionId
    selectedNodeId.value = nodeId
    return true
  }

  function updateNodeProps(nodeId: string, key: string, value: unknown): void {
    commit((draft) => {
      const located = locateNodeInDraft(draft, nodeId)
      if (!located) return
      if (!located.node.props || typeof located.node.props !== 'object') located.node.props = {}
      ;(located.node.props as Record<string, unknown>)[key] = value
    })
  }

  function updateNodeStyle(nodeId: string, key: string, value: unknown): void {
    commit((draft) => {
      const located = locateNodeInDraft(draft, nodeId)
      if (!located) return
      if (!located.node.style || typeof located.node.style !== 'object') located.node.style = {}
      ;(located.node.style as Record<string, unknown>)[key] = value
    })
  }

  function locateNodeInDraft(draft: LowcodePageSchemaV3, nodeId: string): { node: LowcodeComponentNode } | null {
    for (const region of draft.regions) {
      const node = region.nodes.find((n) => String(n.id) === nodeId)
      if (node) return { node }
    }
    return null
  }

  function updatePageMeta(patch: LowcodePageMetaPatch): void {
    commit((draft) => {
      if (patch.title !== undefined) draft.pageMeta.title = patch.title
      if (patch.routeH5 !== undefined || patch.routeMiniProgram !== undefined) {
        if (!draft.pageMeta.route) draft.pageMeta.route = {}
        if (patch.routeH5 !== undefined) draft.pageMeta.route.h5 = patch.routeH5
        if (patch.routeMiniProgram !== undefined) draft.pageMeta.route.miniProgram = patch.routeMiniProgram
      }
    })
  }

  function updatePageKey(pageKey: string): void {
    commit((draft) => {
      draft.pageKey = pageKey
    })
  }

  const selectedNode = computed<LowcodeComponentNode | null>(() => {
    if (!selectedNodeId.value || !page.value) return null
    return locateNode(selectedNodeId.value)?.node ?? null
  })

  const nodeSummaries = computed(() => {
    if (!page.value) return []
    return page.value.regions.map((region) => ({
      id: region.id,
      layoutType: region.layout?.type ?? 'stack',
      nodes: region.nodes.map(nodeView),
    }))
  })

  const validationReport = computed<LowcodeValidationReport>(() => {
    if (!page.value) return { errors: [], warnings: [] }
    const errors: LowcodeSchemaIssue[] = []
    const structural = validateLowcodePageSchema(clonePage(page.value))
    if (!structural.ok) errors.push(...structural.issues)
    const { blocking, advisories } = checkSchemaAgainstRegistry(page.value)
    errors.push(...blocking)
    return { errors, warnings: advisories }
  })

  const byteSize = computed(() => (page.value ? utf8ByteLength(JSON.stringify(page.value)) : 0))

  function toJson(): string {
    if (!page.value) throw new Error('页面未初始化：请先从模板新建')
    return JSON.stringify(page.value)
  }

  function loadFromJson(text: string): { ok: boolean; message: string } {
    let parsed: unknown
    try {
      parsed = JSON.parse(text)
    } catch {
      return { ok: false, message: '草稿不是合法 JSON' }
    }
    const result = validateLowcodePageSchema(parsed)
    if (!result.ok) {
      return { ok: false, message: `草稿未通过 Schema 校验（${result.issues.length} 个问题），已拒绝载入` }
    }
    page.value = clonePage(result.value)
    history.value = []
    future.value = []
    dirty.value = false
    selectedRegionId.value = page.value.regions[0]?.id ?? null
    selectedNodeId.value = null
    return { ok: true, message: '草稿已载入' }
  }

  return {
    page,
    dirty,
    selectedRegionId,
    selectedNodeId,
    selectedNode,
    nodeSummaries,
    validationReport,
    byteSize,
    canUndo,
    canRedo,
    instantiateFromTemplate,
    addNode,
    removeNode,
    duplicateNode,
    moveNode,
    moveNodeTo,
    updateNodeProps,
    updateNodeStyle,
    updatePageMeta,
    updatePageKey,
    undo,
    redo,
    toJson,
    loadFromJson,
  }
}

export type LowcodeDocumentStore = ReturnType<typeof useLowcodeDocument>
