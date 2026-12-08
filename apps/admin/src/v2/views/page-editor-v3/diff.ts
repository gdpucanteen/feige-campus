/**
 * 低代码页面 schema 的修订对比（纯函数）。
 *
 * 背景：修订列表此前只能"载入"——运营想回滚，得先把历史版本覆盖到编辑器里，再靠肉眼比对
 * 改了什么；覆盖即丢失当前未保存的改动，于是没人敢用。对比把"看差异"与"换文档"拆开：
 * 先看清楚再决定要不要载入。
 *
 * 边界：
 *  - 输入是两份任意 JSON（历史修订可能来自旧 schema 版本），本模块只做**结构比对**，
 *    不解释语义、不判断合法性——合法性由 loadFromJson 的门禁负责。
 *  - 只输出 id 级别的增删改，不输出字段级 diff：字段级差异在面板里读不动，运营真正要回答的
 *    是"哪些节点动了"，再点进去看。
 *  - 顺序按文档遍历序输出，便于和页面树对照。
 */

export interface PageDiffSummary {
  /** 当前文档有、历史修订没有的节点 id（按当前文档序）。 */
  nodesAdded: string[]
  /** 历史修订有、当前文档没有的节点 id（按历史文档序）。 */
  nodesRemoved: string[]
  /** 两边都有但内容不同的节点 id（按当前文档序）。 */
  nodesChanged: string[]
  /** 页面级设置里发生变化的项（themeRef / target / pageMeta.title 等，按固定顺序）。 */
  settingsChanged: string[]
  regionCountBefore: number
  regionCountAfter: number
}

interface FlatNode {
  id: string
  fingerprint: string
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/**
 * 扁平化节点表：id → 指纹。
 *
 * 指纹用整节点 JSON（**去掉 children**）：子节点的增删改会单独计入自己的 id，
 * 若父节点指纹也带上 children，改一个叶子会让整条祖先链都变成"已修改"，
 * 摘要立刻失真。这是本模块最容易写错的一处。
 */
function flattenNodes(schema: unknown): FlatNode[] {
  const out: FlatNode[] = []
  if (!isPlainObject(schema) || !Array.isArray(schema.regions)) return out

  const walk = (nodes: unknown): void => {
    if (!Array.isArray(nodes)) return
    for (const node of nodes) {
      if (!isPlainObject(node)) continue
      const id = typeof node.id === 'string' ? node.id : ''
      if (!id) continue
      const { nodes: children, ...rest } = node
      out.push({ id, fingerprint: stableStringify(rest) })
      walk(children)
    }
  }

  for (const region of schema.regions) {
    if (!isPlainObject(region)) continue
    walk(region.nodes)
  }
  return out
}

/** 键序稳定的序列化：同一份文档经不同 JSON 解析路径后键序可能不同，直接 stringify 会假阳性。 */
function stableStringify(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(stableStringify).join(',')}]`
  if (isPlainObject(value)) {
    const keys = Object.keys(value).sort()
    return `{${keys.map((key) => `${JSON.stringify(key)}:${stableStringify(value[key])}`).join(',')}}`
  }
  return JSON.stringify(value) ?? 'null'
}

function regionCountOf(schema: unknown): number {
  return isPlainObject(schema) && Array.isArray(schema.regions) ? schema.regions.length : 0
}

/**
 * 页面级设置的变化项。
 *
 * 只列**语义上运营认得**的键，不做整份 pageMeta 的字段级展开：运营看的是"主题变了""背景变了"，
 * 而不是 "pageMeta.navigation.backgroundColor 变了"。
 */
function settingsChangedOf(before: unknown, after: unknown): string[] {
  const changed: string[] = []
  const b = isPlainObject(before) ? before : {}
  const a = isPlainObject(after) ? after : {}
  const metaB = isPlainObject(b.pageMeta) ? b.pageMeta : {}
  const metaA = isPlainObject(a.pageMeta) ? a.pageMeta : {}

  if (stableStringify(b.themeRef) !== stableStringify(a.themeRef)) changed.push('themeRef')
  if (stableStringify(b.target) !== stableStringify(a.target)) changed.push('target')
  if (stableStringify(metaB.title) !== stableStringify(metaA.title)) changed.push('title')
  // route/templateKey 也在 pageMeta：路由改动运营认得（"页面地址变了"），漏比会让纯路由变更被误判"无差异"
  if (stableStringify(metaB.route) !== stableStringify(metaA.route)) changed.push('route')
  if (stableStringify(metaB.templateKey) !== stableStringify(metaA.templateKey)) changed.push('templateKey')
  if (stableStringify(metaB.pageBackground) !== stableStringify(metaA.pageBackground)) changed.push('pageBackground')
  if (stableStringify(metaB.navigation) !== stableStringify(metaA.navigation)) changed.push('navigation')
  if (stableStringify(metaB.share) !== stableStringify(metaA.share)) changed.push('share')
  return changed
}

/**
 * 对比两份页面 schema。
 *
 * `before` = 历史修订，`after` = 当前文档。命名刻意用 before/after 而不是 old/new：
 * 面板上要回答的是"从历史到现在发生了什么"。
 */
export function diffPageSchemas(before: unknown, after: unknown): PageDiffSummary {
  const beforeNodes = flattenNodes(before)
  const afterNodes = flattenNodes(after)
  const beforeMap = new Map(beforeNodes.map((node) => [node.id, node.fingerprint]))
  const afterMap = new Map(afterNodes.map((node) => [node.id, node.fingerprint]))

  return {
    nodesAdded: afterNodes.filter((node) => !beforeMap.has(node.id)).map((node) => node.id),
    nodesRemoved: beforeNodes.filter((node) => !afterMap.has(node.id)).map((node) => node.id),
    nodesChanged: afterNodes
      .filter((node) => beforeMap.has(node.id) && beforeMap.get(node.id) !== node.fingerprint)
      .map((node) => node.id),
    settingsChanged: settingsChangedOf(before, after),
    regionCountBefore: regionCountOf(before),
    regionCountAfter: regionCountOf(after),
  }
}

/** 摘要是否为空（无任何变化）——面板据此显示"无差异"而不是一张全零的表。 */
export function isEmptyDiff(diff: PageDiffSummary): boolean {
  return diff.nodesAdded.length === 0
    && diff.nodesRemoved.length === 0
    && diff.nodesChanged.length === 0
    && diff.settingsChanged.length === 0
    && diff.regionCountBefore === diff.regionCountAfter
}
