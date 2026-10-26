/**
 * 用户自定义组件模板（本机 localStorage 持久化）。
 *
 * 背景：低代码编辑器的内置模板（LOWCODE_TEMPLATES）是整页级的、随契约发布；
 * 运营高频动线是"把刚调好的一个 Banner / 卡片 / 列表块存下来，下一个页面直接拖出来"。
 * 这是组件级复用，与整页模板不同源，故单独存本机浏览器（无后端 API，跨设备同步非本阶段范围）。
 *
 * 形状：命名 + 节点快照（props/style/events/visibleWhen/nodes 全量深拷贝）。
 * 插入时由 composable 走 COW + 子树 id 全量重生成 + 绑定搬运——与粘贴同一套路径，
 * 本模块只负责"存取列表"，不碰文档。
 */
import type { components } from '@api-schema'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

export interface UserComponentTemplate {
  /** 用户命名（运行时容错：历史脏数据可能缺名，展示层兜底）。 */
  name: string
  /** 快照保存时的组件类型（仅用于面板分组图标/搜索，插入以 node 为准）。 */
  componentType: string
  /** 节点快照（深拷贝，存取路径上不得与现行文档共享引用）。 */
  node: LowcodeComponentNode
  savedAt: string
}

const STORAGE_KEY = 'feige-lowcode-v3-user-templates'
/** 上限：本机配额与面板可视高度双约束。 */
export const USER_TEMPLATE_LIMIT = 24

function readRaw(): unknown[] {
  try {
    const parsed: unknown = JSON.parse(window.localStorage.getItem(STORAGE_KEY) ?? '[]')
    return Array.isArray(parsed) ? parsed : []
  } catch {
    return []
  }
}

/** 从 localStorage 读出并做形状守卫：历史脏数据/已下线组件快照不炸面板。 */
export function loadUserTemplates(): UserComponentTemplate[] {
  const out: UserComponentTemplate[] = []
  for (const item of readRaw()) {
    if (typeof item !== 'object' || item === null) continue
    const candidate = item as Partial<UserComponentTemplate>
    if (typeof candidate.name !== 'string' || !candidate.name) continue
    if (typeof candidate.componentType !== 'string') continue
    if (typeof candidate.node !== 'object' || candidate.node === null) continue
    if (typeof (candidate.node as LowcodeComponentNode).id !== 'string') continue
    out.push({
      name: candidate.name,
      componentType: candidate.componentType,
      node: JSON.parse(JSON.stringify(candidate.node)) as LowcodeComponentNode,
      savedAt: typeof candidate.savedAt === 'string' ? candidate.savedAt : '',
    })
  }
  return out.slice(0, USER_TEMPLATE_LIMIT)
}

function persist(templates: readonly UserComponentTemplate[]): void {
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(templates))
  } catch {
    // 配额满 / 隐私模式：静默降级（本会话内存态仍在，只是不跨会话）
  }
}

/**
 * 保存一条模板：同名覆盖（调同款组件反复存 = 升级快照），最新置前，超限裁剪。
 * 返回保存后的完整列表（视图层直接 ref 替换）。
 */
export function upsertUserTemplate(
  templates: readonly UserComponentTemplate[],
  name: string,
  node: LowcodeComponentNode,
): UserComponentTemplate[] {
  const trimmed = name.trim()
  if (!trimmed) return [...templates]
  const snapshot: UserComponentTemplate = {
    name: trimmed,
    componentType: String(node.componentType),
    node: JSON.parse(JSON.stringify(node)) as LowcodeComponentNode,
    savedAt: new Date().toISOString(),
  }
  const next = [snapshot, ...templates.filter((item) => item.name !== trimmed)]
  persist(next)
  return next.slice(0, USER_TEMPLATE_LIMIT)
}

/** 删除一条模板（按名；同名已被 upsert 去重）。 */
export function removeUserTemplate(
  templates: readonly UserComponentTemplate[],
  name: string,
): UserComponentTemplate[] {
  const next = templates.filter((item) => item.name !== name)
  persist(next)
  return next
}
