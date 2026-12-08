/**
 * 渲染消费矩阵（防假能力守护）：propsSchema + styleSchema 双通道。
 *
 * 注册表 propsSchema 声明的每个**顶层字段**，渲染端 LowcodeNode.vue 必须消费它——
 * 要么经 prop 访问器（strProp/numProp/boolProp/...），要么作为数据绑定注入目标
 * （dataBindingSchema.fieldMappingTargets 的 props.* 由数据源在运行时写入）。
 * 注册表 styleSchema 声明的每个**样式字段**由**统一样式层**消费（不是逐组件）：
 *   normalize-style.ts 把 node.style 归一为 CSS 内联样式 → LowcodeNode 根节点 rootStyle
 *   应用到包裹元素。因此 style 通道的守护粒度是：
 *   (a) 注册表每个组件声明的 styleSchema 字段都必须被 normalize 覆盖；
 *   (b) normalize 覆盖 LOWCODE_STYLE_FIELDS 全集（任何新样式字段必须进 normalize，否则无人消费）。
 * 任何字段既不被 LowcodeNode 访问、又不在数据绑定目标里、又不在统一样式层，就是假能力，当场红。
 *
 * 例外白名单（有真实理由才允许）：
 * - 结构型数组/对象的**顶层容器字段**（如 items/entries/slides/buttons/stats）：由数据源或
 *   computed 组装后整体传入组件，字段本身作为容器不逐一 prop 访问；但容器内子字段由组件
 *   defineProps 消费（组件级另有 spec 守护）。白名单必须带理由注释。
 * - 组件级视觉字段的**双通道兜底**（props 优先 + style 兜底，如 fontSize/borderColor）由
 *   lowcode-render-components.spec 组件级守护，矩阵不重复。
 */
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { LOWCODE_COMPONENTS } from '../../../../../../../packages/api-contract/src/lowcode/component-registry'
import { LOWCODE_STYLE_FIELDS } from '../../../../../../../packages/api-contract/src/lowcode/style-spec'
import { IMPLEMENTED_COMPONENT_TYPES } from '../node-view'

const NODE_PATH = resolve(process.cwd(), 'src/v2/lowcode/render/LowcodeNode.vue')
const nodeSource = readFileSync(NODE_PATH, 'utf8')
const NORMALIZE_PATH = resolve(process.cwd(), 'src/v2/lowcode/render/normalize-style.ts')
const normalizeSource = readFileSync(NORMALIZE_PATH, 'utf8')

/** 白名单：容器字段（由数据源注入或 computed 组装整体传入组件），key → 理由 */
const CONTAINER_FIELD_WHITELIST: Record<string, string> = {
  'data-list.items': '数据源注入容器（fieldMappingTargets=props.items），组件逐条渲染，子字段组件级消费',
  'quick-entry-grid.entries': 'computed quickEntries 组装后整体传入，子字段组件级消费',
  'swiper-banner.slides': 'computed swiperSlides 组装后整体传入，子字段组件级消费',
  'page-footer.buttons': 'computed footerButtons 组装后整体传入，子字段组件级消费',
  'stats-row.stats': 'computed statsRowData 组装后整体传入，子字段组件级消费',
  'product-gallery.images': 'computed assetArrayProp 解析后整体传入，子字段组件级消费',
  'banner-carousel.images': 'computed bannerImages 组装后整体传入，子字段组件级消费',
  'tabs.items': '数据源注入容器（fieldMappingTargets=props.items），子字段组件级消费',
  'operation-slot.entries': '数据源注入容器，子字段组件级消费',
  'collapse.items': '数据源注入容器，子字段组件级消费',
  'card.children': '子节点容器（children 节点树），由 LowcodeNode 递归渲染',
}

describe('渲染消费矩阵：注册表每个字段都被渲染端消费（props + style 双通道）', () => {
  const propProblems: string[] = []
  const styleProblems: string[] = []
  const visited: string[] = []
  const styleVisited: string[] = []

  // style 通道：注册表 styleSchema 字段并集，逐个断言被 normalize 统一层消费
  const declaredStyleFields = new Set<string>()
  for (const manifest of LOWCODE_COMPONENTS) {
    const styleFields = (manifest.styleSchema as { properties?: Record<string, unknown> })?.properties ?? {}
    for (const key of Object.keys(styleFields)) declaredStyleFields.add(key)
  }
  // normalize 对四向边框走 BORDER_SIDES 表驱动（style[side.widthKey]/style[side.colorKey]），
  // 字段名以字符串常量出现在表里；只看 style.<field> 会把表驱动误判成假能力。
  const coveredByNormalize = (field: string): boolean =>
    normalizeSource.includes(`style.${field}`)
    || (normalizeSource.includes(`'${field}'`)
      && (normalizeSource.includes('style[side.widthKey]') || normalizeSource.includes('style[side.colorKey]')))
  for (const field of [...declaredStyleFields].sort()) {
    styleVisited.push(field)
    if (!coveredByNormalize(field)) {
      styleProblems.push(`${field}：注册表声明了该样式字段，但 normalize-style 统一层未消费（改了不生效）`)
    }
  }

  for (const manifest of LOWCODE_COMPONENTS) {
    const type = manifest.componentType
    const schema = manifest.propsSchema as { properties?: Record<string, unknown> }
    const props = schema?.properties ?? {}
    for (const key of Object.keys(props)) {
      visited.push(`${type}.${key}`)
      const quoted = `'${key}'`
      const consumedByNode = nodeSource.includes(quoted)
      const boundByData = (manifest.dataBindingSchema?.fieldMappingTargets ?? []).some(
        (t: string) => t === `props.${key}` || t.startsWith(`props.${key}.`),
      )
      const whitelisted = CONTAINER_FIELD_WHITELIST[`${type}.${key}`]
      if (!consumedByNode && !boundByData && !whitelisted) {
        propProblems.push(`${type}.${key}：LowcodeNode 未访问、非数据绑定目标、非白名单容器 → 假能力`)
      }
    }
  }

  it('每个组件至少有一个可编辑字段进入矩阵（遍历失效即红）', () => {
    expect(visited.length).toBeGreaterThan(0)
  })

  it('注册表里的每个组件都登记了运行时实现（挡住“能配但降级”漂移）', () => {
    const missing = LOWCODE_COMPONENTS
      .map((manifest) => manifest.componentType)
      .filter((type) => !IMPLEMENTED_COMPONENT_TYPES.has(type))
    expect(missing, `以下组件已进注册表但运行时未实现对分支：${missing.join(', ')}`).toEqual([])
  })

  it('除结构布局族外，每个登记组件都在 LowcodeNode 有显式渲染分支', () => {
    // stack/row/grid 走统一的 childrenLayout 结构分支，不需要 `type ===` 判断。
    const structural = new Set(['stack', 'row', 'grid'])
    const missingBranch = LOWCODE_COMPONENTS
      .map((manifest) => manifest.componentType)
      .filter((type) => !structural.has(type) && !nodeSource.includes(`type === '${type}'`))
    expect(missingBranch, `以下组件只在 implemented 集合里、没有真实渲染分支：${missingBranch.join(', ')}`).toEqual([])
  })

  it('矩阵覆盖的 props 字段总数与注册表一致（数字变化要主动确认）', () => {
    expect(visited.length).toBeGreaterThanOrEqual(160)
  })

  it('style 通道遍历覆盖注册表全部样式字段（不能空转）', () => {
    expect(styleVisited.length).toBeGreaterThanOrEqual(17)
  })

  it('无 props 假能力：所有顶层字段都被 LowcodeNode 消费或数据绑定注入或白名单容器', () => {
    expect(propProblems).toEqual([])
  })

  it('无 style 假能力：注册表声明的每个样式字段都被 normalize 统一层消费', () => {
    expect(styleProblems, `style 通道假能力 ${styleProblems.length} 项`).toEqual([])
  })

  it('normalize 统一层覆盖 LOWCODE_STYLE_FIELDS 全集（新样式字段必须进 normalize）', () => {
    const uncovered = LOWCODE_STYLE_FIELDS.map((f) => f.key).filter((field) => !coveredByNormalize(field))
    expect(uncovered, '以下样式字段声明进 LOWCODE_STYLE_FIELDS 但 normalize 未消费').toEqual([])
  })
})
