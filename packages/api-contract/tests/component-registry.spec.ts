/**
 * Lowcode 组件注册表契约测试（工程手册 §4.5）。
 *
 * 必须覆盖：注册表自检、free/controlled 标注不变量、版本解析规则、
 * Schema×注册表交叉校验（未知组件/版本/端/事件/props/样式/数据绑定）、
 * 注册表重复与违规登记被拒绝、弃用与迁移字段约束。
 */
import { describe, expect, it } from 'vitest'
import {
  checkSchemaAgainstRegistry,
  FULL_STYLE,
  LOWCODE_COMPONENTS,
  resolveComponent,
  validateAgainstLowcodeJsonSchema,
  validateComponentRegistry,
  type LowcodeComponentManifest,
} from '../src/lowcode/component-registry'
import type { LowcodeSchemaIssue } from '../src/lowcode/page-schema-v3'
import type { LowcodePageSchemaV3 } from '../src/lowcode/page-schema-v3'

type Json = Record<string, unknown>

function manifestOf(componentType: string): LowcodeComponentManifest {
  const m = LOWCODE_COMPONENTS.find((c) => c.componentType === componentType)
  if (!m) throw new Error(`组件 ${componentType} 未登记`)
  return m
}

function node(componentType: string, extra: Json = {}): Json {
  return { id: `${componentType}-n`, componentType, componentVersion: '1.0.0', ...extra }
}

function schemaOf(nodes: Json[], extra: Json = {}): LowcodePageSchemaV3 {
  return {
    target: ['h5', 'mini-program'],
    regions: [{ id: 'r1', nodes }],
    dataBindings: [],
    ...extra,
  } as unknown as LowcodePageSchemaV3
}

function blockingCodes(schema: LowcodePageSchemaV3, registry?: readonly LowcodeComponentManifest[]): string[] {
  const result = checkSchemaAgainstRegistry(schema, registry)
  return result.blocking.map((i) => i.code)
}

describe('组件注册表自检', () => {
  it('60 个组件全部通过注册表自检（首期 30 + 页面壳 6 + 业务展示族 7 + 表单族 2 + 地址选择器 1 + 设置控件 2 + 设置语义区块 4 + 钱包账本行 1 + 反馈会话列表 1 + 邀请阶梯 1 + 帮助 FAQ 1 + 跑腿订单卡片 1 + 二手订单卡片 1 + 骑手入驻卡片 1 + 循环容器 1）', () => {
    expect(LOWCODE_COMPONENTS).toHaveLength(60)
    expect(validateComponentRegistry(LOWCODE_COMPONENTS)).toEqual([])
  })

  it('分层规模与手册 §4.2 一致：基础25/布局9/数据17/业务8（3.1 容器归入布局；3.3 页面壳 5 入基础、banner-carousel 入布局；3.4 业务展示族 7 入基础/数据；表单族 2 入基础；2026-10-24 新增地址选择器入基础；2026-11-10 新增设置控件 2 与设置语义区块 4 入基础；2026-11-11 新增钱包账本行、反馈会话列表、邀请阶梯、帮助 FAQ 与骑手入驻卡片入数据）', () => {
    const byCategory = (c: string) => LOWCODE_COMPONENTS.filter((m) => m.category === c).length
    expect(byCategory('basic')).toBe(25)
    expect(byCategory('layout')).toBe(10)
    expect(byCategory('data')).toBe(17)
    expect(byCategory('business')).toBe(8)
  })

  it('骑手入驻卡片恰好 32 字段，14 个绑定目标全部命中注册表', () => {
    const manifest = manifestOf('rider-onboarding-card')
    expect(Object.keys(manifest.propsSchema.properties!)).toHaveLength(32)
    expect(manifest.dataBindingSchema!.fieldMappingTargets).toEqual([
      'props.state', 'props.online', 'props.serviceAreas', 'props.completedCount', 'props.updatedAt',
      'props.eligible', 'props.reasons', 'props.requiredDocuments', 'props.submittedDocuments',
      'props.deniedReason', 'props.evaluatedAt', 'props.today', 'props.week', 'props.month',
    ])
  })

  it('children 容器族：container + repeat-container + 布局四件套（stack/row/grid/card）声明 supportsChildren', () => {
    const childrenCapable = LOWCODE_COMPONENTS.filter((m) => m.supportsChildren === true)
    expect(childrenCapable.map((m) => m.componentType)).toEqual(['container', 'repeat-container', 'stack', 'row', 'grid', 'card'])
    const container = manifestOf('container')
    expect((container.propsSchema.properties as { direction: unknown }).direction).toBeDefined()
    expect(container.propsSchema.required).toContain('direction')
    // 网格列数是布局必填能力：children 容器族之外的 grid 仍须携带 columns
    expect(manifestOf('grid').propsSchema.required).toContain('columns')
  })

  it('布局表达力：容器可配间距/对齐/分布/换行，按钮可配图标/通栏/成功态', () => {
    const containerProps = manifestOf('container').propsSchema.properties ?? {}
    expect(containerProps.gap).toMatchObject({ type: 'number', minimum: 0, maximum: 64 })
    expect(containerProps.align).toMatchObject({ enum: ['start', 'center', 'end', 'stretch'] })
    expect(containerProps.justify).toMatchObject({ enum: ['start', 'center', 'end', 'between', 'around'] })
    expect(containerProps.wrap).toMatchObject({ type: 'boolean' })

    const buttonProps = manifestOf('button').propsSchema.properties ?? {}
    expect((buttonProps.tone as { enum: string[] }).enum).toEqual(['primary', 'secondary', 'ghost', 'danger', 'success'])
    expect((buttonProps.iconKey as { enum: string[] }).enum).toEqual(['arrow-right', 'close', 'location', 'clock', 'fire', 'star'])
    expect(buttonProps.block).toMatchObject({ type: 'boolean' })
expect(buttonProps.confirmText).toMatchObject({ type: 'string', maxLength: 40 })

    // 旧节点没有这些字段也必须继续通过（默认值由渲染端兜底，而不是 schema 必填）。
    const codes = blockingCodes(schemaOf([
      node('container', { props: { direction: 'vertical' }, nodes: [node('button', { props: { label: '旧按钮' } })] }),
    ]))
    expect(codes).toEqual([])
  })

  it('可完全编排与受控业务组件的标注不变量成立', () => {
    for (const m of LOWCODE_COMPONENTS) {
      if (m.category === 'business') {
        expect(m.orchestration, m.componentType).toBe('controlled')
        expect(m.securityClass, m.componentType).toBe('business')
      } else {
        expect(m.orchestration, m.componentType).toBe('free')
        expect(m.securityClass, m.componentType).not.toBe('business')
      }
      expect(m.fallback, m.componentType).toBeDefined()
      expect(m.owner.length, m.componentType).toBeGreaterThan(0)
      expect(m.sizeBudgetKb, m.componentType).toBeGreaterThan(0)
      expect(m.supportedTargets.length, m.componentType).toBeGreaterThan(0)
    }
  })

  it('每个组件的每个事件都声明在 eventSchema 白名单内', () => {
    for (const m of LOWCODE_COMPONENTS) {
      for (const e of m.eventSchema) {
        expect(['tap', 'long-press']).toContain(e.event)
      }
    }
  })

  it('重复登记与违规标注被自检拒绝', () => {
    const dup = [...LOWCODE_COMPONENTS, manifestOf('text')]
    expect(validateComponentRegistry(dup).some((i) => i.code === 'REGISTRY_DUPLICATE')).toBe(true)

    const freeBusiness: LowcodeComponentManifest = {
      ...manifestOf('activity-entry'),
      orchestration: 'free',
      securityClass: 'business',
    }
    const codes = validateComponentRegistry([freeBusiness]).map((i) => i.code)
    expect(codes).toContain('REGISTRY_INVALID')
  })

  it('弃用与迁移字段必须带合法时间/版本与策略', () => {
    const deprecated: LowcodeComponentManifest = {
      ...manifestOf('text'),
      componentVersion: '2.0.0',
      deprecation: { deprecatedAt: 'not-a-time' },
      migration: { from: 'bad', to: 'also-bad', strategy: '' },
    }
    const issues = validateComponentRegistry([deprecated])
    expect(issues.some((i) => i.path.includes('deprecatedAt'))).toBe(true)
    expect(issues.some((i) => i.path.includes('migration'))).toBe(true)
  })

  it('交互/业务/状态族失败走可见 placeholder 兜底；纯装饰/布局类保留 hidden（#9）', () => {
    const placeholderFamilies = [
      'form-input', 'switch-row', 'radio-group', 'form-button', 'address-picker',
      'settings-appearance', 'settings-notification', 'settings-consent', 'settings-account',
      'page-header', 'page-footer', 'quick-entry-grid', 'operation-slot', 'notice-bar',
      'badge', 'post-card', 'order-card', 'user-card', 'topic-chip', 'stats-row', 'price-tag',
      'empty-state', 'loading-state', 'error-state', 'load-more',
    ]
    const hiddenDecoration = ['container', 'text', 'icon', 'divider', 'spacer', 'stack', 'row', 'grid', 'card']
    for (const type of placeholderFamilies) {
      const m = manifestOf(type)
      expect(m.fallback.mode, type).toBe('placeholder')
      expect(m.fallback.message?.length ?? 0, type).toBeGreaterThan(0)
    }
    for (const type of hiddenDecoration) {
      expect(manifestOf(type).fallback.mode, type).toBe('hidden')
    }
  })
})

describe('组件版本解析', () => {
  it('未登记类型返回 unknown-type', () => {
    expect(resolveComponent('image-banner').status).toBe('unknown-type')
  })

  it('同主版本且注册表版本 ≥ 请求版本 → 兼容', () => {
    expect(resolveComponent('text', '1.0.0').status).toBe('ok')
  })

  it('请求版本高于注册表或跨主版本 → 不兼容', () => {
    const newer = resolveComponent('text', '1.1.0')
    expect(newer).toMatchObject({ status: 'version-incompatible', registeredVersion: '1.0.0' })
    expect(resolveComponent('text', '2.0.0').status).toBe('version-incompatible')
  })
})

describe('JSON Schema 子集校验器', () => {
  it('required / additionalProperties / maxLength / enum 全部生效', () => {
    const issues: LowcodeSchemaIssue[] = []
    validateAgainstLowcodeJsonSchema({}, manifestOf('text').propsSchema, 'props', issues)
    expect(issues.some((i) => i.path === 'props.content')).toBe(true)

    const issues2: LowcodeSchemaIssue[] = []
    validateAgainstLowcodeJsonSchema({ content: 'ok', hacker: true }, manifestOf('text').propsSchema, 'props', issues2)
    expect(issues2.some((i) => i.path === 'props.hacker')).toBe(true)

    const issues3: LowcodeSchemaIssue[] = []
    validateAgainstLowcodeJsonSchema(
      { iconKey: 'not-in-enum', size: 24 },
      manifestOf('icon').propsSchema,
      'props',
      issues3,
    )
    expect(issues3).toHaveLength(1)
    expect(issues3[0].path).toBe('props.iconKey')
  })

  it('FULL_STYLE 覆盖 Page Schema 全部样式字段', () => {
    const properties = FULL_STYLE.properties ?? {}
    expect(Object.keys(properties).sort()).toEqual([
      'backgroundColor', 'borderColor', 'borderRadius', 'borderBottomLeftRadius',
      'borderBottomRightRadius', 'borderTopLeftRadius', 'borderTopRightRadius', 'borderWidth',
      'borderBottomColor', 'borderBottomWidth', 'borderLeftColor', 'borderLeftWidth',
      'borderRightColor', 'borderRightWidth', 'borderStyle', 'borderTopColor', 'borderTopWidth',
      'boxShadow', 'color', 'fontFamily', 'fontSize', 'fontWeight', 'height', 'left',
      'letterSpacing', 'lineHeight', 'margin', 'marginBottom', 'marginLeft', 'marginRight',
      'marginTop', 'opacity', 'overflow', 'padding', 'paddingBottom', 'paddingLeft',
      'paddingRight', 'paddingTop', 'textAlign', 'top', 'width',
    ].sort())
  })

  it('自由定位（3.2）：每个登记组件的 styleSchema 都声明 left/top（画布内任意组件可自由拖拽定位）', () => {
    const missing = LOWCODE_COMPONENTS.filter((manifest) => {
      const props = manifest.styleSchema.properties ?? {}
      return !('left' in props) || !('top' in props)
    })
    expect(missing.map((m) => m.componentType), '以下组件缺 left/top，无法在 absolute 容器内自由定位').toEqual([])
  })

  it('form-input：styleSchema 放行 borderStyle（运行时读 style.borderStyle 画线型，后台必须能配）', () => {
    const props = manifestOf('form-input').styleSchema.properties ?? {}
    expect('borderStyle' in props).toBe(true)
  })

  it('关键字段注记运营描述（编辑器属性面板悬浮提示的数据源，不允许清空）', () => {
    const descriptionOf = (componentType: string, key: string): string | undefined =>
      manifestOf(componentType).propsSchema.properties?.[key]?.description

    for (const [componentType, key] of [
      ['text', 'content'], ['badge', 'text'], ['button', 'label'],
      ['tabs', 'items'], ['swiper-banner', 'slides'], ['data-list', 'items'],
      ['product-gallery', 'images'], ['native-order-status', 'timeline'],
    ] as const) {
      expect(descriptionOf(componentType, key), `${componentType}.${key} 缺少 description`).toBeTruthy()
    }
  })

  it('3.1 children：children 容器族放行并递归校验，非容器组件仍被阻断', () => {
    const ok = schemaOf([
      node('container', { props: { direction: 'vertical' }, nodes: [node('text', { props: { content: '容器内文本' } })] }),
      // 布局族（stack/row/grid/card）同样可携带子节点，子树递归校验
      node('stack', { props: { gap: 8 }, nodes: [node('badge', { props: { text: '角标' } })] }),
      node('grid', { props: { columns: 3 }, nodes: [node('text', { props: { content: '格子' } })] }),
    ])
    expect(blockingCodes(ok)).toEqual([])

    const forbidden = schemaOf([
      node('text', { props: { content: 'x' }, nodes: [node('text', { props: { content: 'y' } })] }),
    ])
    expect(blockingCodes(forbidden)).toContain('COMPONENT_CHILDREN_FORBIDDEN')

    // 子节点自身的 props 违约同样被递归阻断
    const invalidChild = schemaOf([
      node('container', { props: { direction: 'vertical' }, nodes: [node('button', { props: {} })] }),
    ])
    expect(blockingCodes(invalidChild)).toContain('COMPONENT_PROPS_INVALID')
  })
})

describe('Schema × 注册表交叉校验', () => {
  it('合法 Schema：无阻断、无降级', () => {
    const schema = schemaOf([
      node('text', { props: { content: '欢迎来到校园' } }),
      node('button', { props: { label: '查看活动', size: 'medium', tone: 'primary' }, events: [{ event: 'tap', actionId: 'go' }] }),
    ])
    const result = checkSchemaAgainstRegistry(schema)
    expect(result.blocking).toEqual([])
    expect(result.advisories).toEqual([])
  })

  it('未知组件被阻断', () => {
    const codes = blockingCodes(schemaOf([node('image-banner', { props: {} })]))
    expect(codes).toContain('COMPONENT_NOT_REGISTERED')
  })

  it('版本不兼容被阻断', () => {
    const codes = blockingCodes(schemaOf([node('text', { componentVersion: '9.0.0' })]))
    expect(codes).toContain('COMPONENT_VERSION_INCOMPATIBLE')
  })

  it('props 违反组件 manifest 被阻断', () => {
    const codes = blockingCodes(schemaOf([node('text', { props: { content: 123 } })]))
    expect(codes).toContain('COMPONENT_PROPS_INVALID')

    const codes2 = blockingCodes(schemaOf([node('button', { props: { size: 'medium' } })]))
    expect(codes2).toContain('COMPONENT_PROPS_INVALID')
  })

  it('文案语言键（*I18nKey）在 props 上放行、值非法仍阻断', () => {
    // 语言键与字面值成对：组件 propsSchema 不必逐组件登记后缀，校验器统一放行。
    const valid = checkSchemaAgainstRegistry(schemaOf([
      node('text', { props: { content: '设置', contentI18nKey: 'mini.tpl.settings.title' } }),
    ]))
    expect(valid.blocking).toEqual([])

    const badValue = blockingCodes(schemaOf([node('text', { props: { content: '设置', contentI18nKey: 123 } })]))
    expect(badValue).toContain('COMPONENT_PROPS_INVALID')

    for (const bad of ['not a key!', 'mini..tpl', '.leading', 'mini.tpl.']) {
      const badKey = blockingCodes(schemaOf([
        node('text', { props: { content: '设置', contentI18nKey: bad } }),
      ]))
      expect(badKey, bad).toContain('COMPONENT_PROPS_INVALID')
    }

    // 空串 = 未配置（编辑器清空后不留校验红点），运行时回退字面值。
    expect(checkSchemaAgainstRegistry(schemaOf([
      node('text', { props: { content: '设置', contentI18nKey: '' } }),
    ])).blocking).toEqual([])

    // 语言键只在 props 放行；样式对象不接受 `<style>I18nKey`。
    const styleBypass = blockingCodes(schemaOf([
      node('icon', { props: { iconKey: 'star', size: 24 }, style: { colorI18nKey: 'mini.tpl.icon.color' } }),
    ]))
    expect(styleBypass).toContain('COMPONENT_STYLE_INVALID')

    // 非语言键后缀仍按原有白名单阻断。
    expect(blockingCodes(schemaOf([node('text', { props: { content: '设置', titleI18n: 'mini.tpl' } })])))
      .toContain('COMPONENT_PROPS_INVALID')
  })

  it('组件未声明的样式字段被阻断', () => {
    const codes = blockingCodes(schemaOf([node('icon', { props: { iconKey: 'star', size: 24 }, style: { fontSize: 30 } })]))
    expect(codes).toContain('COMPONENT_STYLE_INVALID')
  })

  it('组件未声明的事件被阻断', () => {
    const codes = blockingCodes(schemaOf([node('text', { props: { content: 'x' }, events: [{ event: 'long-press', actionId: 'a' }] })]))
    expect(codes).toContain('EVENT_NOT_ALLOWED')
  })

  it('普通组件在未支持端降级为 advisory（按声明的 fallback 渲染）', () => {
    const h5OnlyRegistry = [
      { ...manifestOf('text'), supportedTargets: ['h5'] as const },
      ...LOWCODE_COMPONENTS.filter((m) => m.componentType !== 'text'),
    ]
    const result = checkSchemaAgainstRegistry(
      schemaOf([node('text', { props: { content: 'x' } })]),
      h5OnlyRegistry,
    )
    expect(result.blocking).toEqual([])
    expect(result.advisories.map((i) => i.code)).toContain('COMPONENT_TARGET_FALLBACK')
  })

  it('业务组件在未支持端直接阻断（不允许 fallback 顶替业务入口）', () => {
    const h5OnlyPurchase = [
      { ...manifestOf('product-purchase-entry'), supportedTargets: ['h5'] as const },
      ...LOWCODE_COMPONENTS.filter((m) => m.componentType !== 'product-purchase-entry'),
    ]
    const codes = blockingCodes(
      schemaOf([node('product-purchase-entry', { props: { purchaseActionKey: 'trade:secondhand:order-create', label: '立即购买' } })]),
      h5OnlyPurchase,
    )
    expect(codes).toContain('COMPONENT_TARGET_UNSUPPORTED')
  })

  it('数据绑定：未声明绑定能力的组件被阻断，写入面之外的字段被阻断', () => {
    const divider = node('divider', {})
    const list = node('data-list', { props: { itemLayout: 'card' } })
    const codes = blockingCodes(schemaOf([divider, list], {
      dataBindings: [{ sourceId: 'ds-activity-list', targetNodeId: 'divider-n', fieldMapping: [{ from: 'items', to: 'props.items' }] }],
    }))
    expect(codes).toContain('DATA_BINDING_NOT_ALLOWED')

    const codes2 = blockingCodes(schemaOf([node('data-list', {})], {
      dataBindings: [{ sourceId: 'ds-activity-list', targetNodeId: 'data-list-n', fieldMapping: [{ from: 'items', to: 'props.rows' }] }],
    }))
    expect(codes2).toContain('DATA_BINDING_TARGET_INVALID')
  })

  it('data-list 绑定到声明的 props.items 面上不阻断', () => {
    const codes = blockingCodes(schemaOf([node('data-list', {})], {
      dataBindings: [{ sourceId: 'ds-activity-list', targetNodeId: 'data-list-n', fieldMapping: [{ from: 'items', to: 'props.items' }] }],
    }))
    expect(codes).toEqual([])
  })
})
