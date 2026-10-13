/**
 * 编辑器右键上下文菜单（对标 Figma / Webflow 的画布上下文操作）。
 *
 * 设计取舍：
 * - **纯函数**：给定目标与能力位（由视图层按当前文档/选区算好），产出菜单项；
 *   视图层只负责渲染浮层与派发动作 id，不做任何判定，便于单测。
 * - **全量展示、不适用置灰**：与 Figma 一致——菜单结构稳定，运营不必"记哪一项在哪个位置才出现"；
 *   不可用项保留并置灰（`disabled`），把"当前为什么不能对齐"变成可读的界面，而非凭空少一项。
 * - **能力位而非原始文档**：模块不认识 schema，只吃布尔/计数，避免把文档形状耦合进 UI 菜单。
 * - 菜单文案一律携带 **i18n 键**（`admin.v2.pageEditor.<labelKey>`），视图层按当前语言解析。
 */

/** 上下文目标：节点（画布/页面树的行）或区域（region 行）。 */
export type ContextMenuTargetKind = 'node' | 'region'

/** 菜单动作 id：视图层按 id 派发，不解析文案。 */
export type ContextMenuActionId =
  | 'copy'
  | 'paste'
  | 'duplicate'
  | 'remove'
  | 'move-up'
  | 'move-down'
  | 'move-top'
  | 'move-bottom'
  | 'align-left'
  | 'align-right'
  | 'align-top'
  | 'align-bottom'
  | 'distribute-h'
  | 'distribute-v'
  | 'select-parent'
  | 'select-region'

export interface ContextMenuCapabilities {
  kind: ContextMenuTargetKind
  /** 当前选中节点数（多选时 > 1；区域右键恒为 1）。 */
  selectionCount: number
  /** 内部剪贴板是否有内容（决定「粘贴」是否可用）。 */
  hasClipboard: boolean
  /** 目标（单选节点）能否在兄弟序列里上移/下移。 */
  canMoveUp: boolean
  canMoveDown: boolean
  /** 目标节点是否有父容器（顶层节点为区域，故可选中区域）。 */
  canSelectParent: boolean
  canSelectRegion: boolean
  /** 多选节点是否同属一个绝对定位容器（决定对齐/分布是否可用）。 */
  canAlignHorizontal: boolean
  canAlignVertical: boolean
  /** 至少 3 个同父绝对定位节点才谈得上分布。 */
  canDistribute: boolean
}

export interface ContextMenuItem {
  id: ContextMenuActionId
  /** 相对 `admin.v2.pageEditor` 的 i18n 键。 */
  labelKey: string
  disabled: boolean
  /** 危险操作（删除）：视图层渲染成红色。 */
  danger: boolean
  /** 该组第一项：视图层在其前画分隔线。 */
  dividerBefore: boolean
}

interface ContextMenuSpec {
  id: ContextMenuActionId
  labelKey: string
  /** 分组序号：同组之间不画分隔线，跨组画。 */
  group: number
  danger?: boolean
  enabled: (capabilities: ContextMenuCapabilities) => boolean
}

const isNode = (c: ContextMenuCapabilities): boolean => c.kind === 'node'
const isSingleNode = (c: ContextMenuCapabilities): boolean => c.kind === 'node' && c.selectionCount === 1

/**
 * 菜单规格：顺序即渲染顺序，`group` 决定分隔线。
 * 「复制/粘贴/副本/删除」是结构操作，「排序」是同级重排，「对齐分布」是多选几何，
 * 「层级导航」是选中父/区域——四组动线与 Figma 的右键菜单一致。
 */
const CONTEXT_MENU_SPECS: readonly ContextMenuSpec[] = [
  { id: 'copy', labelKey: 'contextMenu.copy', group: 0, enabled: isNode },
  { id: 'paste', labelKey: 'contextMenu.paste', group: 0, enabled: (c) => c.hasClipboard },
  { id: 'duplicate', labelKey: 'contextMenu.duplicate', group: 0, enabled: isNode },
  { id: 'remove', labelKey: 'contextMenu.remove', group: 0, danger: true, enabled: isNode },
  { id: 'move-up', labelKey: 'contextMenu.moveUp', group: 1, enabled: (c) => isSingleNode(c) && c.canMoveUp },
  { id: 'move-down', labelKey: 'contextMenu.moveDown', group: 1, enabled: (c) => isSingleNode(c) && c.canMoveDown },
  { id: 'move-top', labelKey: 'contextMenu.moveTop', group: 1, enabled: (c) => isSingleNode(c) && c.canMoveUp },
  { id: 'move-bottom', labelKey: 'contextMenu.moveBottom', group: 1, enabled: (c) => isSingleNode(c) && c.canMoveDown },
  { id: 'align-left', labelKey: 'contextMenu.alignLeft', group: 2, enabled: (c) => c.canAlignHorizontal },
  { id: 'align-right', labelKey: 'contextMenu.alignRight', group: 2, enabled: (c) => c.canAlignHorizontal },
  { id: 'align-top', labelKey: 'contextMenu.alignTop', group: 2, enabled: (c) => c.canAlignVertical },
  { id: 'align-bottom', labelKey: 'contextMenu.alignBottom', group: 2, enabled: (c) => c.canAlignVertical },
  { id: 'distribute-h', labelKey: 'contextMenu.distributeH', group: 2, enabled: (c) => c.canDistribute },
  { id: 'distribute-v', labelKey: 'contextMenu.distributeV', group: 2, enabled: (c) => c.canDistribute },
  { id: 'select-parent', labelKey: 'contextMenu.selectParent', group: 3, enabled: (c) => isSingleNode(c) && c.canSelectParent },
  { id: 'select-region', labelKey: 'contextMenu.selectRegion', group: 3, enabled: (c) => isNode(c) && c.canSelectRegion },
]

/**
 * 派生菜单项。**恒返回全量结构**（不适用项 `disabled: true`），
 * 因此菜单高度稳定、可被键盘/指针预测；只有 `dividerBefore` 随分组首项标记。
 */
export function buildContextMenu(capabilities: ContextMenuCapabilities): ContextMenuItem[] {
  let lastGroup = -1
  return CONTEXT_MENU_SPECS.map((spec) => {
    const dividerBefore = lastGroup !== -1 && spec.group !== lastGroup
    lastGroup = spec.group
    return {
      id: spec.id,
      labelKey: spec.labelKey,
      disabled: !spec.enabled(capabilities),
      danger: spec.danger === true,
      dividerBefore,
    }
  })
}

export interface ContextMenuPosition {
  left: number
  top: number
}

/**
 * 浮层定位：以点击点为左上角，超出视口右/下边时向左/上翻转，并夹在 [margin, viewport - size - margin] 内。
 * 纯函数：jsdom 零尺寸矩形下行为确定可测。
 */
export function contextMenuPosition(
  point: { x: number; y: number },
  size: { width: number; height: number },
  viewport: { width: number; height: number },
  margin = 8,
): ContextMenuPosition {
  let left = point.x
  let top = point.y
  if (left + size.width + margin > viewport.width) left = point.x - size.width
  if (top + size.height + margin > viewport.height) top = point.y - size.height
  const maxLeft = Math.max(margin, viewport.width - size.width - margin)
  const maxTop = Math.max(margin, viewport.height - size.height - margin)
  return {
    left: Math.min(Math.max(left, margin), maxLeft),
    top: Math.min(Math.max(top, margin), maxTop),
  }
}

/**
 * 多选几何可用性判定：选中 ≥2 个节点、且**同属一个绝对定位容器**时，
 * 对齐（≥2）与分布（≥3）才成立。混合父级/流式容器内的对齐没有明确语义，故一律置灰。
 *
 * `positions` 由视图层从文档解析（只给可用的节点），模块不做树遍历。
 */
export function multiSelectGeometry(
  positions: ReadonlyArray<{ parentId: string; absolute: boolean }>,
): { canAlignHorizontal: boolean; canAlignVertical: boolean; canDistribute: boolean } {
  const eligible = positions.length >= 2
    && positions.every((p) => p.absolute)
    && positions.every((p) => p.parentId === positions[0]!.parentId)
  return {
    canAlignHorizontal: eligible,
    canAlignVertical: eligible,
    canDistribute: eligible && positions.length >= 3,
  }
}
