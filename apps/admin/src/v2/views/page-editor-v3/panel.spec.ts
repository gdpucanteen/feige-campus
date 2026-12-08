/**
 * 低代码编辑器面板派生测试（阶段三）——面板必须完全由注册表驱动。
 */
import { describe, expect, it } from 'vitest'
import {
  componentPanelGroups,
  customPanelGroup,
  defaultPropsFor,
  hasInnerSurface,
  lockedStyleDescriptors,
  panelItemsForTypes,
  propFieldDescriptors,
  recordRecentComponent,
  searchPanelItems,
  styleFieldDescriptors,
  styleFieldKeys,
  toggleFavoriteComponent,
  RECENT_COMPONENT_LIMIT,
} from './panel'
import { LOWCODE_COMPONENTS, resolveComponent } from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import { LOWCODE_STYLE_KEYS } from '../../../../../../packages/api-contract/src/lowcode/style-spec'

function manifestOf(componentType: string) {
  const resolution = resolveComponent(componentType)
  if (resolution.status !== 'ok') throw new Error(`未登记组件 ${componentType}`)
  return resolution.manifest
}

describe('componentPanelGroups', () => {
  it('四个分组与注册表分层一致，受控组件带标注', () => {
    const groups = componentPanelGroups()
    expect(groups.map((g) => g.category)).toEqual(['basic', 'layout', 'data', 'business'])
    const counts = Object.fromEntries(groups.map((g) => [g.category, g.items.length]))
    // 2026-10-24 实跑基数：注册表扩到 46 个组件（basic 19 / layout 9 / data 10 / business 8），
    // 其中 basic 新增 address-picker（地址选择器）。
    // 2026-11-10 设置写回组件入册：switch-row + radio-group（basic 19 → 21，总数 48）。
    // 同日并线再入册 4 个设置组件（basic 21 → 25，总数 48 → 52）；分层本身不变。
    // 2026-11-12 并线再入册 7 个数据类组件（data 10 → 17，总数 52 → 59）；basic/layout/business 不变。
    // 2026-11-28 Phase 1 循环容器入册（layout 9 → 10，总数 59 → 60）。
    expect(counts).toEqual({ basic: 25, layout: 10, data: 17, business: 8 })
    const business = groups.find((g) => g.category === 'business')!
    expect(business.items.every((i) => i.orchestration === 'controlled')).toBe(true)
  })

  it('目标端过滤：只要一端支持即出现在面板（发布前再按端阻断/降级）', () => {
    const groups = componentPanelGroups(['mini-program'])
    const total = groups.reduce((sum, g) => sum + g.items.length, 0)
    expect(total).toBe(LOWCODE_COMPONENTS.filter((m) => m.supportedTargets.includes('mini-program')).length)
  })
})

describe('searchPanelItems（P0 组件检索）', () => {
  const groups = componentPanelGroups()

  it('空关键词原样返回全量分组', () => {
    expect(searchPanelItems(groups, '')).toEqual(groups)
    expect(searchPanelItems(groups, '   ')).toEqual(groups)
  })

  it('按显示名中文匹配（如"轮播"命中 swiper-banner）', () => {
    const hit = searchPanelItems(groups, '轮播')
    expect(hit).toHaveLength(1)
    expect(hit[0]!.items.map((i) => i.componentType)).toContain('swiper-banner')
  })

  it('按类型 key 英文大小写不敏感匹配（如 DATA 命中 data-list）', () => {
    const flattened = searchPanelItems(groups, 'data-list').flatMap((g) => g.items)
    expect(flattened.map((i) => i.componentType)).toContain('data-list')
  })

  it('按类目中文标签匹配整组（如"布局"命中 layout 全组）', () => {
    const hit = searchPanelItems(groups, '布局')
    expect(hit).toHaveLength(1)
    expect(hit[0]!.category).toBe('layout')
  })

  it('类目标签由调用方注入（i18n 出口），搜索按注入后的标签与语言无关的 key 双路命中', () => {
    const localized = componentPanelGroups(undefined, (category) => `X-${category}`)
    expect(localized.map((g) => g.label)).toEqual(['X-basic', 'X-layout', 'X-data', 'X-business'])
    // 注入的标签参与匹配：日文/英文界面下输入本地化类目名也能命中整组
    const byLabel = searchPanelItems(localized, 'X-DATA')
    expect(byLabel).toHaveLength(1)
    expect(byLabel[0]!.category).toBe('data')
    // 协议 key 也参与匹配（语言无关）：输入 layout 命中 layout 全组
    const byKey = searchPanelItems(localized, 'layout')
    expect(byKey).toHaveLength(1)
    expect(byKey[0]!.category).toBe('layout')
  })

  it('无命中返回空数组（不保留空分组）', () => {
    expect(searchPanelItems(groups, '不存在的组件')).toEqual([])
  })
})

describe('propFieldDescriptors / defaultPropsFor', () => {
  it('文本组件：content 必填且带长度约束', () => {
    const fields = propFieldDescriptors(manifestOf('text'))
    const content = fields.find((f) => f.key === 'content')
    expect(content?.required).toBe(true)
    expect(content?.minLength).toBe(1)
  })

  it('按钮组件：枚举字段派生为下拉', () => {
    const fields = propFieldDescriptors(manifestOf('button'))
    const tone = fields.find((f) => f.key === 'tone')
    expect(tone?.enumValues).toEqual(['primary', 'secondary', 'ghost', 'danger', 'success'])
    const label = fields.find((f) => f.key === 'label')
    expect(label?.required).toBe(true)
  })

  it('默认 props 只含必填项骨架（空字符串触发校验面板引导补齐）', () => {
    expect(defaultPropsFor(manifestOf('button'))).toEqual({ label: '' })
    expect(defaultPropsFor(manifestOf('divider'))).toEqual({})
  })

  it('样式白名单派生：icon = 视觉三项 + 上下间距 + left/top（2026-10-28 起图标可独立设距前一行/后面空行）', () => {
    expect(styleFieldKeys(manifestOf('icon')).sort()).toEqual(['color', 'left', 'margin', 'marginBottom', 'marginTop', 'opacity', 'top'])
  })

  it('字段描述透出：manifest 注记的描述进入描述符 desc 字段（属性面板悬浮提示）', () => {
    const fields = propFieldDescriptors(manifestOf('text'))
    expect(fields.find((f) => f.key === 'content')?.desc).toContain('2000')
    expect(fields.find((f) => f.key === 'ellipsis')?.desc).toBeTruthy()
    // 改名护栏：描述符字段叫 desc 而**不叫** description——注册表原文对象（schema）用的
    // 就是 description，同名会让"模板里读的是原文还是已映射文本"语法不可判
    // （BUG-6 门禁曾因此被迫整类不收）。谁把字段改回 description，这条先红。
    expect(fields.find((f) => f.key === 'content')).not.toHaveProperty('description')
  })

  it('数组字段结构化描述：扁平标量 itemSchema 透出 itemProperties，looseObj 回退 JSON', () => {
    const tabsItems = propFieldDescriptors(manifestOf('tabs')).find((f) => f.key === 'items')
    expect(tabsItems?.desc).toBeTruthy()
    expect(tabsItems?.itemProperties?.map((p) => p.key).sort()).toEqual(['key', 'label'])
    // obj(properties, maxProperties) 的条目 schema 不带 required 列表，约束走 minLength
    expect(tabsItems?.itemProperties?.every((p) => !p.required)).toBe(true)
    expect(tabsItems?.itemProperties?.every((p) => p.minLength === 1)).toBe(true)
    expect(tabsItems?.itemMaxItems).toBe(6)
    // 条目级描述也透出（结构化编辑器 cell 悬浮提示）
    expect(tabsItems?.itemProperties?.find((p) => p.key === 'label')?.desc).toBeTruthy()

    const dataListItems = propFieldDescriptors(manifestOf('data-list')).find((f) => f.key === 'items')
    expect(dataListItems?.itemProperties).toBeUndefined()
    expect(dataListItems?.desc).toBeTruthy()
  })

  it('描述解析器注入：顶层/条目级 desc 均可被调用方本地化，无描述字段不造空串', () => {
    const seen: Array<[string, string | undefined, string | undefined]> = []
    const resolveDesc = (fieldKey: string, itemKey: string | undefined, fallback: string | undefined) => {
      seen.push([fieldKey, itemKey, fallback])
      // 无描述的字段：解析器收到 undefined 且必须原样返回 undefined（不造 «key» 空挂件）
      return fallback === undefined ? undefined : `«${fieldKey}${itemKey ? `.${itemKey}` : ''}»`
    }
    const fields = propFieldDescriptors(manifestOf('tabs'), resolveDesc)
    const items = fields.find((f) => f.key === 'items')!
    expect(items.desc).toBe('«items»')
    expect(items.itemProperties?.find((p) => p.key === 'label')?.desc).toBe('«items.label»')
    // 解析器的 fallback 入参就是注册表原文（本地化决策归调用方）
    expect(seen).toContainEqual(['items', 'label', '选项卡展示文案'])
    // 不传解析器：原样透出注册表中文（纯函数默认路径，供单测/未来运行时）
    expect(propFieldDescriptors(manifestOf('tabs')).find((f) => f.key === 'items')?.desc).toBe('选项卡条目列表')
  })
})

/**
 * 样式面板的覆盖面。
 *
 * 背景（实测，不是推测）：编辑器原先抄了一份 11 枚键的硬清单，
 * 而注册表里 **margin 被 11 个组件允许**却一个控件都没有——它的合法形状是
 * `{value, unit}` 结构体，文本框写进去必然过不了发布校验。反过来旧清单里的
 * borderColor/borderWidth 当时没有任何组件允许（对着空集渲染的死控件）。
 *
 * 这一档钉的是"注册表允许的每一枚样式键都必须有控件类别"，
 * 从此加键只改 style-spec + 注册表白名单，面板不可能再悄悄漏。
 */
describe('styleFieldDescriptors（面板控件覆盖注册表允许的全部样式键）', () => {
  it('每个登记组件：可用键与禁用键互斥，并起来正好是协议全集（面板不留没人认领的键）', () => {
    for (const manifest of LOWCODE_COMPONENTS) {
      const open = styleFieldDescriptors(manifest).map((s) => s.key)
      const locked = lockedStyleDescriptors(manifest).map((s) => s.key)
      expect(locked.filter((key) => open.includes(key))).toEqual([])
      expect([...open, ...locked].sort()).toEqual([...LOWCODE_STYLE_KEYS].sort())
    }
    // 至少有一个"存在禁用键"的组件，否则禁用侧的分母是空转的
    expect(LOWCODE_COMPONENTS.some((m) => lockedStyleDescriptors(m).length > 0)).toBe(true)
    // icon 是已知窄白名单：尺寸走 props.size ⇒ width/fontSize 落在禁用侧，color 仍在可用侧
    const iconLocked = lockedStyleDescriptors(manifestOf('icon')).map((s) => s.key)
    expect(iconLocked).toContain('width')
    expect(iconLocked).toContain('fontSize')
    expect(iconLocked).not.toContain('color')
  })

  it('每个登记组件：允许的样式键与拿到的控件描述逐一对应，且都不少于 1 枚', () => {
    for (const manifest of LOWCODE_COMPONENTS) {
      const keys = styleFieldKeys(manifest)
      const specs = styleFieldDescriptors(manifest)
      // 分母自检：一个组件允许 0 枚样式时，下面两条循环都是空转的绿
      expect(keys.length, `${manifest.componentType} 未声明任何样式键`).toBeGreaterThan(0)
      expect(specs.map((s) => s.key).sort()).toEqual([...keys].sort())
      for (const spec of specs) {
        expect(['number', 'styleValue', 'length', 'color', 'enum', 'pattern']).toContain(spec.kind)
        expect(spec.label).toBeTruthy()
        if (spec.kind === 'number') {
          expect(typeof spec.minimum).toBe('number')
          expect(typeof spec.maximum).toBe('number')
        }
        if (spec.kind === 'enum') expect((spec.enumValues ?? []).length).toBeGreaterThan(0)
      }
    }
  })

  it('margin 有控件且是 {value, unit} 那一段（旧 11 键清单漏的就是它）', () => {
    const divider = styleFieldDescriptors(manifestOf('divider'))
    const margin = divider.find((spec) => spec.key === 'margin')
    expect(margin).toBeDefined()
    expect(margin?.kind).toBe('length')
  })

  it('注册表没开白名单的样式键不许凭空出现在面板里（防止面板比协议宽）', () => {
    const allowedByAnyone = new Set(LOWCODE_COMPONENTS.flatMap((m) => styleFieldKeys(m)))
    const paddingAllowed = allowedByAnyone.has('padding')
    for (const manifest of LOWCODE_COMPONENTS) {
      for (const spec of styleFieldDescriptors(manifest)) {
        expect(allowedByAnyone.has(spec.key)).toBe(true)
      }
    }
    // 记下今天的事实：padding/textAlign/fontWeight/boxShadow/overflow 没有任何组件开白名单，
    // 面板显示不出来不是面板的锅，要动的是注册表 + 渲染端 + 发布校验（另卡，别在面板里硬塞）
    if (!paddingAllowed) {
      expect([...allowedByAnyone]).not.toContain('padding')
    }
  })
})

describe('最近使用 / 收藏（组件面板效率层）', () => {
  it('recordRecentComponent：最新置前、去重、超限裁剪', () => {
    expect(recordRecentComponent([], 'text')).toEqual(['text'])
    expect(recordRecentComponent(['text', 'image'], 'text')).toEqual(['text', 'image'])
    expect(recordRecentComponent(['image', 'text'], 'button')).toEqual(['button', 'image', 'text'])
    const many = Array.from({ length: RECENT_COMPONENT_LIMIT + 3 }, (_, i) => `c${i}`)
    expect(recordRecentComponent(many, 'newest')).toHaveLength(RECENT_COMPONENT_LIMIT)
    expect(recordRecentComponent(many, 'newest')[0]).toBe('newest')
  })

  it('recordRecentComponent：空类型不记账（脏 localStorage 兜底）', () => {
    expect(recordRecentComponent(['text'], '')).toEqual(['text'])
  })

  it('toggleFavoriteComponent：加入/移除，保持顺序', () => {
    expect(toggleFavoriteComponent([], 'text')).toEqual(['text'])
    expect(toggleFavoriteComponent(['text', 'image'], 'text')).toEqual(['image'])
    expect(toggleFavoriteComponent(['text'], 'button')).toEqual(['text', 'button'])
  })

  it('panelItemsForTypes：只保留已登记且当前端可用的组件，保持传入顺序并去重', () => {
    const items = panelItemsForTypes(['text', 'ghost-widget', 'image', 'text'])
    expect(items.map((i) => i.componentType)).toEqual(['text', 'image'])
  })

  it('panelItemsForTypes：端过滤生效（仅 h5 的组件在小程序端被剔除）', () => {
    // 注册表里 30 组件双端都支持；用受限 registry 验证过滤逻辑本身
    const registry = LOWCODE_COMPONENTS.map((m) => (
      m.componentType === 'text' ? { ...m, supportedTargets: ['h5'] as const } : m
    ))
    const miniOnly = panelItemsForTypes(['text', 'image'], ['mini-program'], registry)
    expect(miniOnly.map((i) => i.componentType)).toEqual(['image'])
    const h5 = panelItemsForTypes(['text', 'image'], ['h5'], registry)
    expect(h5.map((i) => i.componentType)).toEqual(['text', 'image'])
  })

  it('customPanelGroup：空可用项返回 null（整组不渲染），有项则返回分组', () => {
    expect(customPanelGroup('recent', '最近使用', [])).toBeNull()
    expect(customPanelGroup('recent', '最近使用', ['ghost-widget'])).toBeNull()
    const group = customPanelGroup('favorites', '收藏', ['text', 'image'])
    expect(group).not.toBeNull()
    expect(group!.category).toBe('favorites')
    expect(group!.items.map((i) => i.componentType)).toEqual(['text', 'image'])
  })

  it('hasInnerSurface：只对自带卡面/气泡的组件提示，基础组件不提示', () => {
    // 提示是"背景可能被内层盖住"，不是"组件不支持背景"——基础组件套上背景是真可见的
    expect(hasInnerSurface('data-card')).toBe(true)
    expect(hasInnerSurface('post-card')).toBe(true)
    expect(hasInnerSurface('text')).toBe(false)
    expect(hasInnerSurface('container')).toBe(false)
    expect(hasInnerSurface(undefined)).toBe(false)
  })
})
