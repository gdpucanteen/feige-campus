/**
 * Lowcode Page Schema v3 契约测试（工程手册 §3.4.5）。
 *
 * 必须覆盖：合法、未知字段、非法动作、超限节点、超限体积、非法外链、错误版本。
 * 另加：openapi.yaml Lowcode* 定义与本校验器常量的同步守卫（两侧约束不得分叉）。
 */
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { parse } from 'yaml'
import {
  LOWCODE_SCHEMA_LIMITS,
  LOWCODE_SCHEMA_VERSION,
  LOWCODE_SCHEMA_VERSIONS,
  PAGE_IDENTITY_SOURCES,
  TRANSACTION_CRITICAL_COMPONENT_TYPES,
  TRANSACTION_ENTRY_IDENTITY_SOURCES,
  upgradeSchemaVersion,
  utf8ByteLength,
  validateLowcodePageSchema,
} from '../src/lowcode/page-schema-v3'
import { FULL_STYLE } from '../src/lowcode/component-registry'
import { LOWCODE_STYLE_FIELDS, LOWCODE_STYLE_KEYS } from '../src/lowcode/style-spec'

type Json = Record<string, unknown>

const HERE = dirname(fileURLToPath(import.meta.url))
const ROOT = join(HERE, '..')
const doc = parse(readFileSync(join(ROOT, 'openapi.yaml'), 'utf8')) as Json

function baseSchema(): Json {
  return {
    schemaVersion: '3.0',
    pageKey: 'home',
    target: ['h5', 'mini-program'],
    pageMeta: {
      title: '校园首页',
      route: { h5: '/home', miniProgram: '/v2/pages/home/index' },
      templateKey: 'campus-home-v1',
    },
    themeRef: 'theme-campus-default-v1',
    regions: [
      {
        id: 'hero-region',
        layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
        nodes: [
          {
            id: 'hero-banner',
            componentType: 'image-banner',
            componentVersion: '1.0.0',
            props: { image: { assetId: 'asset_001', alt: '校园活动' } },
            style: { width: '100%', height: 360, borderRadius: 16 },
            events: [{ event: 'tap', actionId: 'go-activity' }],
            visibleWhen: null,
          },
        ],
      },
    ],
    actions: [
      {
        id: 'go-activity',
        actionType: 'navigate',
        config: {
          target: 'internal-page',
          pageKey: 'activity-detail',
          params: { activityId: { type: 'literal', value: 'demo-001' } },
        },
      },
    ],
    dataBindings: [
      {
        sourceId: 'ds-activity-list',
        targetNodeId: 'hero-banner',
        fieldMapping: [{ from: 'items', to: 'props.items' }],
      },
    ],
    compatibility: {
      minSupportedVersion: '1.0.0',
      supportedTargets: ['h5', 'mini-program'],
      maxNodes: 300,
      maxSchemaBytes: 262144,
    },
    fallback: { mode: 'page-safe-fallback', message: '页面暂时无法加载' },
    releaseMeta: { createdBy: 'operator', createdAt: '2026-09-30T00:00:00Z' },
  }
}

function codesOf(input: unknown): string[] {
  const result = validateLowcodePageSchema(input)
  expect(result.ok).toBe(false)
  return (result as { ok: false; issues: { code: string; path: string }[] }).issues.map((i) => i.code)
}

function pathOf(input: unknown, code: string): string {
  const result = validateLowcodePageSchema(input)
  expect(result.ok).toBe(false)
  const issue = (result as { ok: false; issues: { code: string; path: string }[] }).issues
    .find((i) => i.code === code)
  expect(issue, `issue ${code} 不存在`).toBeDefined()
  return issue!.path
}

describe('Lowcode Page Schema v3', () => {
  it('合法 Schema 通过校验并得到归一值', () => {
    const result = validateLowcodePageSchema(baseSchema())
    expect(result.ok).toBe(true)
    if (result.ok) {
      expect(result.value.schemaVersion).toBe('3.0')
      expect(result.value.pageKey).toBe('home')
    }
  })

  it('合法 Schema 不依赖 actions/dataBindings 也能通过', () => {
    const schema = baseSchema()
    delete schema.actions
    delete schema.dataBindings
    ;((((schema.regions as Json[])[0]).nodes as Json[])[0] as Json).events = []
    expect(validateLowcodePageSchema(schema).ok).toBe(true)
  })

  it('未知字段被拒绝且报告路径', () => {
    const schema = baseSchema()
    schema.customCode = 'alert(1)'
    const issues = validateLowcodePageSchema(schema)
    expect(issues.ok).toBe(false)
    if (!issues.ok) {
      const hit = issues.issues.find((i) => i.code === 'UNKNOWN_FIELD')
      expect(hit?.path).toBe('customCode')
    }
  })

  it('嵌套对象里的未知字段同样被拒绝', () => {
    const schema = baseSchema()
    const region = (schema.regions as Json[])[0]
    region.transform = 'rotate(90deg)'
    expect(codesOf(schema)).toContain('UNKNOWN_FIELD')
  })

  it('非法动作类型被白名单拒绝', () => {
    const schema = baseSchema()
    ;(schema.actions as Json[]).push({
      id: 'call-api',
      actionType: 'invoke-api',
      config: { url: 'https://evil.example.com' },
    })
    expect(codesOf(schema)).toContain('ACTION_TYPE_FORBIDDEN')
  })

  it('navigate 缺少 target / internal-page 携带 route 均被拒绝', () => {
    const schema = baseSchema()
    ;(schema.actions as Json[]).push({ id: 'bad-nav', actionType: 'navigate', config: { pageKey: 'home' } })
    expect(codesOf(schema)).toContain('ACTION_CONFIG_INVALID')

    const schema2 = baseSchema()
    ;(schema2.actions as Json[]).push({
      id: 'mixed-nav',
      actionType: 'navigate',
      config: { target: 'internal-page', pageKey: 'home', route: '/evil' },
    })
    expect(codesOf(schema2)).toContain('ACTION_CONFIG_INVALID')
  })

  it('超限节点被拒绝（单区域与总数）', () => {
    const schema = baseSchema()
    schema.compatibility = { ...(schema.compatibility as Json), maxNodes: 2 }
    const region = (schema.regions as Json[])[0]
    region.nodes = [
      ...(region.nodes as Json[]),
      { id: 'n2', componentType: 'text', componentVersion: '1.0.0' },
      { id: 'n3', componentType: 'text', componentVersion: '1.0.0' },
    ]
    expect(codesOf(schema)).toContain('NODE_LIMIT_EXCEEDED')
  })

  it('1000 节点契约上限可接受，1001 节点被拒绝', () => {
    const schema = baseSchema()
    schema.compatibility = { ...(schema.compatibility as Json), maxNodes: 1000 }
    schema.dataBindings = []
    schema.regions = Array.from({ length: 10 }, (_, regionIndex) => ({
      id: `r${regionIndex}`,
      layout: { type: 'stack' },
      nodes: Array.from({ length: 100 }, (_, nodeIndex) => ({
        id: `r${regionIndex}-n${nodeIndex}`,
        componentType: 'text',
        componentVersion: '1.0.0',
        props: { content: `节点 ${regionIndex}-${nodeIndex}` },
      })),
    }))
    const result = validateLowcodePageSchema(schema)
    expect(result.ok).toBe(true)

    ;(schema.regions as Json[]).push({
      id: 'r10',
      layout: { type: 'stack' },
      nodes: [{ id: 'r10-n0', componentType: 'text', componentVersion: '1.0.0', props: { content: '额外节点' } }],
    })
    expect(codesOf(schema)).toContain('NODE_LIMIT_EXCEEDED')
  })

  it('1000 个带常规样式的节点仍在 512KB 字节上限内（避免节点数合法但字节超限）', () => {
    const schema = baseSchema()
    schema.compatibility = {
      ...(schema.compatibility as Json),
      maxNodes: 1000,
      maxSchemaBytes: LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES,
    }
    schema.dataBindings = []
    const style = {
      fontSize: 20,
      color: '#1f2329',
      padding: { value: 16, unit: 'rpx' },
      margin: { value: 8, unit: 'rpx' },
      textAlign: 'left',
      lineHeight: 1.5,
      fontWeight: 'bold',
      backgroundColor: '#ffffff',
      borderRadius: 8,
    }
    schema.regions = Array.from({ length: 10 }, (_, regionIndex) => ({
      id: `r${regionIndex}`,
      layout: { type: 'stack' },
      nodes: Array.from({ length: 100 }, (_, nodeIndex) => ({
        id: `r${regionIndex}-n${nodeIndex}`,
        componentType: 'text',
        componentVersion: '1.0.0',
        props: { content: `节点 ${regionIndex}-${nodeIndex}` },
        style,
      })),
    }))
    const result = validateLowcodePageSchema(schema)
    expect(result.ok).toBe(true)
    const bytes = JSON.stringify(schema).length
    expect(bytes).toBeGreaterThan(262_144)
    expect(bytes).toBeLessThanOrEqual(LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES)
  })

  it('全页零节点（所有区域均空）被拒绝', () => {
    const schema = baseSchema()
    ;(schema.regions as Json[]).forEach((region) => { region.nodes = [] })
    const result = validateLowcodePageSchema(schema)
    expect(result.ok).toBe(false)
    // expect(...) 不带断言签名，收窄不了联合类型：先显式抛，后面那几行才有 issues 可读
    if (result.ok) throw new Error('预期校验失败，实际通过')
    const issue = result.issues.find(
      (i) => i.code === 'NODE_STRUCTURE_INVALID' && i.messageKey === 'validationMsgs.nodesTotalMin',
    )
    expect(issue, '应报零节点下限').toBeDefined()
  })

  it('仅单个区域为空、其余区域有节点时仍合法（空容器/空区域不拦）', () => {
    const schema = baseSchema()
    ;(schema.regions as Json[]).push({
      id: 'empty-region',
      layout: { type: 'stack' },
      nodes: [],
    })
    expect(validateLowcodePageSchema(schema).ok).toBe(true)
  })

  it('超限体积被拒绝', () => {
    const schema = baseSchema()
    schema.compatibility = { ...(schema.compatibility as Json), maxSchemaBytes: 1024 }
    const region = (schema.regions as Json[])[0]
    ;(region.nodes as Json[])[0].props = { filler: 'a'.repeat(4096) }
    expect(codesOf(schema)).toContain('SCHEMA_BYTES_EXCEEDED')
  })

  it('非法外链（javascript:/非 https）被拒绝', () => {
    const schema = baseSchema()
    ;(schema.actions as Json[]).push({
      id: 'evil-link',
      actionType: 'navigate',
      config: { target: 'external-link', externalUrl: 'javascript:alert(1)' },
    })
    expect(codesOf(schema)).toContain('EXTERNAL_LINK_FORBIDDEN')

    const schema2 = baseSchema()
    ;(schema2.actions as Json[]).push({
      id: 'http-link',
      actionType: 'navigate',
      config: { target: 'external-link', externalUrl: 'http://feige.com/x' },
    })
    expect(codesOf(schema2)).toContain('EXTERNAL_LINK_FORBIDDEN')
  })

  it('props 等开放字段中的危险协议被深扫拒绝', () => {
    const schema = baseSchema()
    const region = (schema.regions as Json[])[0]
    ;(region.nodes as Json[])[0].props = { link: 'javascript:void(0)' }
    expect(codesOf(schema)).toContain('DANGEROUS_CONTENT')
  })

  it('3.1 容器嵌套合法且递归校验子节点', () => {
    const schema = baseSchema()
    schema.schemaVersion = '3.1'
    const region = (schema.regions as Json[])[0]
    const childId = 'nested-title'
    ;((region.nodes as Json[])[0] as Json).nodes = [
      { id: childId, componentType: 'text', componentVersion: '1.0.0', props: { content: '容器内文本' }, events: [], visibleWhen: null },
    ]
    const first = validateLowcodePageSchema(schema)
    expect(first.ok).toBe(true)
    // 子节点的未知字段同样被递归拒绝
    ;((((region.nodes as Json[])[0] as Json).nodes as Json[])[0] as Json).ghost = 1
    expect(codesOf(schema)).toContain('UNKNOWN_FIELD')
    expect(pathOf(schema, 'UNKNOWN_FIELD')).toContain('nodes[0].nodes[0].ghost')
  })

  it('容器嵌套超过深度上限被拒绝', () => {
    const schema = baseSchema()
    schema.schemaVersion = '3.1'
    const region = (schema.regions as Json[])[0]
    const makeContainer = (id: string, depth: number): Json => ({
      id, componentType: 'container', componentVersion: '1.0.0',
      props: {}, events: [], visibleWhen: null,
      ...(depth === 0 ? {} : { nodes: [makeContainer(`${id}-d${depth}`, depth - 1)] }),
    })
    ;(region.nodes as Json[])[0] = makeContainer('deep-root', LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH)
    expect(codesOf(schema)).toContain('NODE_DEPTH_EXCEEDED')
  })

  it('upgradeSchemaVersion：含容器升 3.1，纯 3.0 文档保持不变', () => {
    const withContainer = baseSchema() as unknown as { schemaVersion: string; regions: Json[] }
    ;((withContainer.regions[0] as Json).nodes as Json[]).push({
      id: 'box', componentType: 'container', componentVersion: '1.0.0', props: {}, events: [], visibleWhen: null, nodes: [],
    })
    expect(upgradeSchemaVersion(withContainer).schemaVersion).toBe('3.1')

    const plain = baseSchema() as unknown as { schemaVersion: string }
    expect(upgradeSchemaVersion(plain).schemaVersion).toBe('3.0')
  })

  it('3.2 自由坐标：absolute 容器 + 子节点 left/top 合法（嵌套子树同样判别）', () => {
    const schema = baseSchema()
    schema.schemaVersion = '3.2'
    delete schema.dataBindings
    const region = (schema.regions as Json[])[0]
    ;(region.nodes as Json[])[0] = {
      id: 'free-canvas', componentType: 'container', componentVersion: '1.0.0',
      props: { direction: 'absolute' }, events: [], visibleWhen: null,
      nodes: [
        {
          id: 'free-badge', componentType: 'badge', componentVersion: '1.0.0',
          props: { text: '漂浮' }, style: { left: '120px', top: 88 }, events: [], visibleWhen: null,
        },
      ],
    }
    const result = validateLowcodePageSchema(schema)
    expect(result.ok).toBe(true)
    if (result.ok) {
      const child = ((result.value.regions[0].nodes[0]).nodes as Json[])[0] as { style?: Json }
      expect(child.style).toMatchObject({ left: '120px', top: 88 })
    }
  })

  it('3.2 红线：left/top 取值域与 width/height 一致（复用 checkStyleValue）', () => {
    const schema = baseSchema()
    schema.schemaVersion = '3.2'
    const region = (schema.regions as Json[])[0]
    ;((region.nodes as Json[])[0] as Json).style = { left: 'javascript:alert(1)' }
    expect(codesOf(schema)).toContain('DANGEROUS_CONTENT')

    const schema2 = baseSchema()
    schema2.schemaVersion = '3.2'
    ;(((schema2.regions as Json[])[0].nodes as Json[])[0] as Json).style = { top: true }
    expect(codesOf(schema2)).toContain('STYLE_INVALID')

    const schema3 = baseSchema()
    schema3.schemaVersion = '3.2'
    ;(((schema3.regions as Json[])[0].nodes as Json[])[0] as Json).style = { right: 10 }
    expect(codesOf(schema3)).toContain('UNKNOWN_FIELD')
  })

  it('upgradeSchemaVersion：3.2 特征（absolute 容器或 style.left/top）逐级升版', () => {
    const absoluteContainer = baseSchema() as unknown as { schemaVersion: string; regions: Json[] }
    ;((absoluteContainer.regions[0] as Json).nodes as Json[]).push({
      id: 'canvas', componentType: 'container', componentVersion: '1.0.0',
      props: { direction: 'absolute' }, events: [], visibleWhen: null, nodes: [],
    })
    expect(upgradeSchemaVersion(absoluteContainer).schemaVersion).toBe('3.2')

    const withLeft = baseSchema() as unknown as { schemaVersion: string; regions: Json[] }
    ;(((withLeft.regions[0] as Json).nodes as Json[])[0] as Json).style = { left: 42 }
    expect(upgradeSchemaVersion(withLeft).schemaVersion).toBe('3.2')

    // 3.1 文档含容器但无 3.2 特征：保持 3.1，不误升
    const container31 = baseSchema() as unknown as { schemaVersion: string; regions: Json[] }
    container31.schemaVersion = '3.1'
    ;((container31.regions[0] as Json).nodes as Json[]).push({
      id: 'box', componentType: 'container', componentVersion: '1.0.0', props: {}, events: [], visibleWhen: null, nodes: [],
    })
    expect(upgradeSchemaVersion(container31).schemaVersion).toBe('3.1')
  })

  it('错误 schemaVersion 被拒绝', () => {
    const schema = baseSchema()
    schema.schemaVersion = '2.0'
    expect(codesOf(schema)).toContain('SCHEMA_VERSION_UNSUPPORTED')
  })

  it('事件引用未定义动作被拒绝', () => {
    const schema = baseSchema()
    const region = (schema.regions as Json[])[0]
    ;((region.nodes as Json[])[0].events as Json[])[0].actionId = 'missing-action'
    expect(codesOf(schema)).toContain('EVENT_ACTION_UNKNOWN')
  })

  it('数据绑定：非法 sourceId 与未知目标节点被拒绝', () => {
    const schema = baseSchema()
    ;(schema.dataBindings as Json[])[0].sourceId = 'https://evil.example.com/api'
    expect(codesOf(schema)).toContain('DATA_SOURCE_INVALID')

    const schema2 = baseSchema()
    ;(schema2.dataBindings as Json[])[0].targetNodeId = 'ghost-node'
    expect(codesOf(schema2)).toContain('DATA_BINDING_TARGET_UNKNOWN')
  })

  it('数据绑定：目标可以是容器内的嵌套节点（存在性判据不限区域顶层）', () => {
    // 设计文档 §4：targetNodeId "必须是本页存在的节点 id"——存在性，不限定顶层。
    // 上一版实现只遍历 region.nodes ⇒ 容器内真实存在的节点被判"不存在"，
    // 拖拽把已绑定节点放进容器即触发（报错文案还与事实相反）。
    const schema = baseSchema()
    schema.schemaVersion = '3.1'
    const region = (schema.regions as Json[])[0]
    ;(region.nodes as Json[]).push({
      id: 'box',
      componentType: 'container',
      componentVersion: '1.0.0',
      props: {},
      events: [],
      visibleWhen: null,
      nodes: [
        {
          id: 'nested-list',
          componentType: 'data-list',
          componentVersion: '1.0.0',
          props: {},
          events: [],
          visibleWhen: null,
        },
      ],
    })
    ;(schema.dataBindings as Json[])[0].targetNodeId = 'nested-list'

    const result = validateLowcodePageSchema(schema)
    expect(result.ok).toBe(true)
  })

  it('数据绑定：目标是容器内不存在的节点仍被拒绝（深度扩了，存在性没松）', () => {
    const schema = baseSchema()
    schema.schemaVersion = '3.1'
    const region = (schema.regions as Json[])[0]
    ;(region.nodes as Json[]).push({
      id: 'box',
      componentType: 'container',
      componentVersion: '1.0.0',
      props: {},
      events: [],
      visibleWhen: null,
      nodes: [
        {
          id: 'nested-list',
          componentType: 'data-list',
          componentVersion: '1.0.0',
          props: {},
          events: [],
          visibleWhen: null,
        },
      ],
    })
    ;(schema.dataBindings as Json[])[0].targetNodeId = 'ghost-nested'

    expect(codesOf(schema)).toContain('DATA_BINDING_TARGET_UNKNOWN')
  })

  it('页面参数禁止携带租户上下文字段', () => {
    const schema = baseSchema()
    const action = (schema.actions as Json[])[0]
    ;((action.config as Json).params as Json) = { schoolId: { type: 'literal', value: 'hack' } }
    expect(codesOf(schema)).toContain('FORBIDDEN_PARAM_FIELD')
  })

  it('参数类型支持 literal/item/route；未知类型与非法绑定路径被拒绝', () => {
    const schema = baseSchema()
    const action = (schema.actions as Json[])[0]
    ;((action.config as Json).params as Json) = {
      activityId: { type: 'item', value: 'id' },
      from: { type: 'route', value: 'from' },
    }
    expect(validateLowcodePageSchema(schema).ok).toBe(true)

    const badType = baseSchema()
    const badTypeAction = (badType.actions as Json[])[0]
    ;((badTypeAction.config as Json).params as Json) = { activityId: { type: 'script', value: 'id' } }
    expect(codesOf(badType)).toContain('ACTION_CONFIG_INVALID')

    const badField = baseSchema()
    const badFieldAction = (badField.actions as Json[])[0]
    ;((badFieldAction.config as Json).params as Json) = { activityId: { type: 'item', value: '../../etc' } }
    expect(codesOf(badField)).toContain('ACTION_CONFIG_INVALID')
  })

  it('accepts the registered mini-program lowcode host route with its pageKey query', () => {
    const schema = baseSchema()
    ;((schema.pageMeta as Json).route as Json).miniProgram = '/v2/pages/lowcode/index?pageKey=home'
    const result = validateLowcodePageSchema(schema)
    expect(result.ok).toBe(true)
  })
  it('target 声明的端必须有对应路由', () => {
    const schema = baseSchema()
    schema.target = ['mini-program']
    ;((schema.pageMeta as Json).route as Json) = { h5: '/home' }
    expect(codesOf(schema)).toContain('ROUTE_INVALID')
  })

  it('重复节点/动作 id 被拒绝', () => {
    const schema = baseSchema()
    const region = (schema.regions as Json[])[0]
    region.nodes = [
      ...(region.nodes as Json[]),
      { id: 'hero-banner', componentType: 'text', componentVersion: '1.0.0' },
    ]
    expect(codesOf(schema)).toContain('ID_DUPLICATED')
  })

  it('交易关键组件禁止携带 visibleWhen（报名/购买/登录/订单状态必须始终可见）', () => {
    for (const type of TRANSACTION_CRITICAL_COMPONENT_TYPES) {
      const schema = baseSchema()
      const region = (schema.regions as Json[])[0]
      ;(region.nodes as Json[])[0] = {
        id: 'crit-entry',
        componentType: type,
        componentVersion: '1.0.0',
        props: {},
        style: {},
        events: [],
        visibleWhen: { fieldPath: 'items', operator: 'exists' },
      }
      const result = validateLowcodePageSchema(schema)
      expect(result.ok).toBe(false)
      if (!result.ok) {
        expect(result.issues.map((i) => i.code)).toContain('TRANSACTION_CRITICAL_HIDDEN')
        expect(result.issues.find((i) => i.code === 'TRANSACTION_CRITICAL_HIDDEN')).toEqual(
          expect.objectContaining({ path: 'regions[0].nodes[0].visibleWhen', messageKey: 'validationMsgs.transactionCriticalHidden' }),
        )
      }
    }
  })

  it('交易关键组件 visibleWhen 为 null 放行；普通展示组件条件显隐不受影响', () => {
    // 沿用 hero-banner：baseSchema 的 dataBindings 绑定该 id，改名会引入 DATA_BINDING_TARGET_UNKNOWN 干扰判据
    for (const type of TRANSACTION_CRITICAL_COMPONENT_TYPES) {
      const schema = baseSchema()
      const region = (schema.regions as Json[])[0]
      ;(region.nodes as Json[])[0] = {
        id: 'hero-banner', componentType: type, componentVersion: '1.0.0',
        props: {}, style: {}, events: [], visibleWhen: null,
      }
      expect(validateLowcodePageSchema(schema).ok).toBe(true)
    }
    const schema = baseSchema()
    const region = (schema.regions as Json[])[0]
    ;(region.nodes as Json[])[0] = {
      id: 'hero-banner', componentType: 'text', componentVersion: '1.0.0',
      props: { content: 'x' }, style: {}, events: [],
      visibleWhen: { fieldPath: 'items', operator: 'exists' },
    }
    expect(validateLowcodePageSchema(schema).ok).toBe(true)
  })

  it('visibleWhen 的 $item. 字段只允许出现在循环容器子树内', () => {
    const inside = baseSchema()
    const region = (inside.regions as Json[])[0]
    ;(region.nodes as Json[]).push({
      id: 'repeat-list', componentType: 'repeat-container', componentVersion: '1.0.0',
      props: { items: [{ state: 'OPEN' }] }, style: {}, events: [],
      nodes: [{
        id: 'item-text', componentType: 'text', componentVersion: '1.0.0',
        props: { content: '$item.title' }, style: {}, events: [],
        visibleWhen: { fieldPath: '$item.state', operator: 'eq', value: 'OPEN' },
      }],
    })
    expect(validateLowcodePageSchema(inside).ok).toBe(true)

    const outside = baseSchema()
    ;((outside.regions as Json[])[0].nodes as Json[])[0].visibleWhen = { fieldPath: '$item.state', operator: 'eq', value: 'OPEN' }
    const result = validateLowcodePageSchema(outside)
    expect(result.ok).toBe(false)
    if (!result.ok) {
      const issue = result.issues.find((i) => i.code === 'CONDITION_INVALID')
      expect(issue).toEqual(expect.objectContaining({ path: 'regions[0].nodes[0].visibleWhen.fieldPath', messageKey: 'validationMsgs.conditionItemFieldOutsideRepeat' }))
    }
  })

  it('身份来源的绑定目标禁止条件显隐（否则页面只剩一个武装的报名/购买入口）', () => {
    // 与运行时 CT-B2 降级同一条判据的**静态形态**：身份来源决定入口"报的是哪个活动/商品"，
    // 其绑定目标被 visibleWhen 裁掉后，入口仍然亮着却没有任何业务主体可依——发布期就拦掉。
    for (const source of PAGE_IDENTITY_SOURCES) {
      const schema = baseSchema()
      ;((schema.dataBindings as Json[])[0] as Json).sourceId = source
      ;((schema.regions as Json[])[0].nodes as Json[])[0].visibleWhen = { fieldPath: 'items', operator: 'exists' }
      const result = validateLowcodePageSchema(schema)
      expect(result.ok).toBe(false)
      if (!result.ok) {
        const issue = result.issues.find((i) => i.code === 'IDENTITY_TARGET_HIDDEN')
        expect(issue, `${source} 应触发身份红线`).toBeDefined()
        expect(issue!.path).toBe('dataBindings[0].targetNodeId')
        expect(issue!.messageKey).toBe('validationMsgs.identityTargetHidden')
        expect(issue!.messageParams).toEqual({ source, node: 'hero-banner' })
      }
    }
  })

  it('装饰来源的绑定目标可条件显隐（红线只收身份来源，不扩大化）', () => {
    // baseSchema 绑的是 ds-activity-list（推荐/列表装饰来源）：条件显隐必须照旧放行，
    // 否则"猜你喜欢"这类装饰位会被误判成业务主体。
    const schema = baseSchema()
    ;((schema.regions as Json[])[0].nodes as Json[])[0].visibleWhen = { fieldPath: 'items', operator: 'exists' }
    expect(validateLowcodePageSchema(schema).ok).toBe(true)
  })

  it('身份来源表：键是交易关键组件、取值在关键组件集合内且已登记为身份来源', () => {
    for (const [entryType, source] of Object.entries(TRANSACTION_ENTRY_IDENTITY_SOURCES)) {
      expect(TRANSACTION_CRITICAL_COMPONENT_TYPES, `${entryType} 必须是交易关键组件`).toContain(entryType)
      expect(PAGE_IDENTITY_SOURCES.has(source)).toBe(true)
    }
    // 登录闸门/订单状态不是"提交型入口"，不进身份表：登录是前置条件，订单状态靠自身绑定
    expect(TRANSACTION_ENTRY_IDENTITY_SOURCES['login-gate']).toBeUndefined()
    expect(TRANSACTION_ENTRY_IDENTITY_SOURCES['native-order-status']).toBeUndefined()
  })

  it('utf8ByteLength 与语义一致（中文按 3 字节计）', () => {
    expect(utf8ByteLength('abc')).toBe(3)
    expect(utf8ByteLength('校园')).toBe(6)
    expect(utf8ByteLength(JSON.stringify(baseSchema()))).toBeGreaterThan(1000)
  })
})

describe('openapi.yaml Lowcode* 与校验器同步', () => {
  const schemas = (doc.components as Json).schemas as Json

  it('schemaVersion 冻结值一致（兼容解析器集合 3.0/3.1/3.2）', () => {
    const v3 = schemas.LowcodePageSchemaV3 as Json
    expect((v3.properties as Json).schemaVersion).toEqual(
      expect.objectContaining({ type: 'string', enum: [...LOWCODE_SCHEMA_VERSIONS] }),
    )
    expect(LOWCODE_SCHEMA_VERSIONS).toContain(LOWCODE_SCHEMA_VERSION)
  })

  it('LowcodeStyle 与校验器样式白名单同步（含 3.2 left/top、2026-10-28 四向间距/四角圆角/字体三键、2026-11-09 逐边边框）', () => {
    const style = schemas.LowcodeStyle as Json
    expect(Object.keys(style.properties as Json).sort()).toEqual([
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

  it('节点递归字段与深度上限两侧一致', () => {
    const node = schemas.LowcodeComponentNode as Json
    const nodes = (node.properties as Json).nodes as Json
    expect((nodes as Json).maxItems).toBe(LOWCODE_SCHEMA_LIMITS.MAX_NODES_PER_REGION)
    expect((nodes.items as Json)['$ref']).toBe('#/components/schemas/LowcodeComponentNode')
    expect((LOWCODE_SCHEMA_LIMITS as unknown as Json).MAX_NODE_DEPTH).toBeDefined()
  })

  it('关键上限两侧一致', () => {
    const v3 = schemas.LowcodePageSchemaV3 as Json
    const props = v3.properties as Json
    expect((props.regions as Json).maxItems).toBe(LOWCODE_SCHEMA_LIMITS.MAX_REGIONS)
    expect((props.actions as Json).maxItems).toBe(LOWCODE_SCHEMA_LIMITS.MAX_ACTIONS)
    expect((props.dataBindings as Json).maxItems).toBe(LOWCODE_SCHEMA_LIMITS.MAX_DATA_BINDINGS)
    const compatibility = schemas.LowcodeCompatibility as Json
    const compatProps = compatibility.properties as Json
    expect((compatProps.maxNodes as Json).maximum).toBe(LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL_HARD)
    expect((compatProps.maxSchemaBytes as Json).maximum).toBe(LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES)
    const region = schemas.LowcodeRegion as Json
    expect(((region.properties as Json).nodes as Json).maxItems).toBe(LOWCODE_SCHEMA_LIMITS.MAX_NODES_PER_REGION)
  })

  it('动作白名单封闭且与校验器一致', () => {
    const action = schemas.LowcodeAction as Json
    const enumValues = (((action.properties as Json).actionType as Json).enum as string[]).sort()
    expect(enumValues).toEqual([
      'back', 'call-phone', 'copy-text', 'form-submit', 'login-gate', 'native-business-action',
      'navigate', 'open-modal', 'settings-save', 'share', 'track-event',
    ])
  })

  it('required 字段与校验器强一致', () => {
    const v3 = schemas.LowcodePageSchemaV3 as Json
    expect(v3.required).toEqual(
      expect.arrayContaining(['schemaVersion', 'pageKey', 'target', 'pageMeta', 'regions', 'compatibility', 'fallback']),
    )
    expect(v3.additionalProperties).toBe(false)
  })

  /**
   * pageMeta 是 additionalProperties:false 的封闭对象：openapi、page-schema-v3 的
   * PAGE_META_FIELDS、后端 LowcodeSchemaPrecheck.PAGE_META_FIELDS 三处必须同增同减。
   * 这里钉住 openapi 侧与前端校验器的键集，后端那份由 LowcodeSchemaPrecheckTest 覆盖。
   */
  it('pageMeta 页面级外观：openapi 声明与校验器白名单一致', () => {
    const meta = (schemas.LowcodePageMeta as Json).properties as Json
    expect(Object.keys(meta).sort()).toEqual(
      ['navigation', 'pageBackground', 'route', 'share', 'templateKey', 'title', 'titleI18nKey'],
    )
    const navigation = schemas.LowcodePageNavigation as Json
    expect(navigation.additionalProperties).toBe(false)
    expect(navigation.required as string[]).toEqual(['style'])
    expect(((navigation.properties as Json).titleI18nKey as Json).pattern).toBe('^(?=.{1,96}$)[a-zA-Z0-9_][a-zA-Z0-9_-]*(?:\\.[a-zA-Z0-9_-]+)*$')
    // 小程序 setNavigationBarColor 只接受纯黑/纯白：enum 收窄是硬约束，不能放宽成任意色值
    expect(((navigation.properties as Json).textColor as Json).enum).toEqual(['#000000', '#ffffff'])
    const share = schemas.LowcodePageShare as Json
    expect(share.additionalProperties).toBe(false)
    expect(share.required as string[]).toEqual(['title'])
  })

  it('visibleWhen onMissing：缺省 fail-open，hide 合法，非法枚举拒绝', () => {
    const schema = baseSchema()
    const node = (((schema.regions as Json[])[0].nodes as Json[])[0] as Json)
    node.visibleWhen = { fieldPath: 'disabled', operator: 'eq', value: false }
    expect(validateLowcodePageSchema(schema).ok).toBe(true)
    node.visibleWhen = { fieldPath: 'disabled', operator: 'eq', value: false, onMissing: 'hide' }
    expect(validateLowcodePageSchema(schema).ok).toBe(true)
    node.visibleWhen = { fieldPath: 'disabled', operator: 'eq', value: false, onMissing: 'bogus' }
    const bad = validateLowcodePageSchema(schema)
    expect(bad.ok).toBe(false)
    // expect() 不会给判别联合收窄类型（TS 只认 if/throw/return 这种控制流），
    // 少了这一行 bad.issues 会报 TS2339/TS7006 —— 这不是断言，是类型守卫。
    if (bad.ok) throw new Error('expected invalid schema')
    expect(bad.issues.some((i: { path: string }) => i.path.endsWith('.onMissing'))).toBe(true)
  })
})

/**
 * style-spec ⇄ checkStyle 的边界探针。
 *
 * 为什么单独一档：checkStyle 原先把值域/枚举写在函数体里，而编辑器面板另抄一份控件清单——
 * 两侧一致性没有任何东西判过（本文件此前只有 2 条样式断言，全在 left/top 那一刀）。
 * 现在规则住在 LOWCODE_STYLE_FIELDS 里，这两侧共读一张表，所以这里必须"每个 kind 都能红"：
 * 只写合法值用例等于没写——表被改坏时它照样绿。每条都配一对（界内必绿 / 越界必红）。
 */
describe('style-spec 表驱动校验（每类控件都有双向牙）', () => {
  /**
   * 取码不能复用本文件的 codesOf——它第 88 行先断言 result.ok === false，是专给反例用的，
   * 喂合法值会先炸在那条内部断言上（读起来像"合法值被判红"，其实是量具用错方向）。
   */
  function codesForStyle(style: Json): string[] {
    const schema = baseSchema()
    schema.schemaVersion = '3.2'
    ;(((schema.regions as Json[])[0].nodes as Json[])[0] as Json).style = style
    const result = validateLowcodePageSchema(schema)
    if (result.ok) return []
    return (result as { ok: false; issues: Array<{ code: string }> }).issues.map((issue) => issue.code)
  }
  const invalid = (style: Json): void => {
    expect(codesForStyle(style)).toContain('STYLE_INVALID')
  }
  const valid = (style: Json): void => {
    expect(codesForStyle(style)).not.toContain('STYLE_INVALID')
  }

  it('number 类：上下界各自含端点通过、越界一位判红、字符串数字判红（值域取自表，不手写）', () => {
    const numbered = LOWCODE_STYLE_FIELDS.filter((s) => s.kind === 'number')
    // 分母自检：表里少了这一类，这个循环就空转成绿 ⇒ 必须先断言有东西在跑
    expect(numbered.length).toBeGreaterThan(0)
    for (const spec of numbered) {
      const min = spec.minimum
      const max = spec.maximum
      expect(typeof min).toBe('number')
      expect(typeof max).toBe('number')
      valid({ [spec.key]: min })
      valid({ [spec.key]: max })
      invalid({ [spec.key]: (min as number) - 1 })
      invalid({ [spec.key]: (max as number) + 1 })
      invalid({ [spec.key]: String(min) })
    }
  })

  it('enum 类：表内每个值都放行、表外一名判红（枚举只存在于表里这一处）', () => {
    const enums = LOWCODE_STYLE_FIELDS.filter((s) => s.kind === 'enum')
    expect(enums.length).toBeGreaterThanOrEqual(3)
    for (const spec of enums) {
      const allowed = spec.enumValues ?? []
      expect(allowed.length).toBeGreaterThan(0)
      for (const value of allowed) valid({ [spec.key]: value })
      invalid({ [spec.key]: `${allowed[0]}X` })
      invalid({ [spec.key]: 1 })
    }
  })

  it('length 类（padding/margin）：{value,unit} 放行；裸串、缺 unit、单位表外都判红', () => {
    const lengths = LOWCODE_STYLE_FIELDS.filter((s) => s.kind === 'length')
    expect(lengths.map((s) => s.key).sort()).toEqual([
      'margin', 'marginBottom', 'marginLeft', 'marginRight', 'marginTop',
      'padding', 'paddingBottom', 'paddingLeft', 'paddingRight', 'paddingTop',
    ])
    for (const spec of lengths) {
      valid({ [spec.key]: { value: 12, unit: 'rpx' } })
      valid({ [spec.key]: { value: 0, unit: 'percent' } })
      invalid({ [spec.key]: '12px' })
      invalid({ [spec.key]: { value: 12 } })
      invalid({ [spec.key]: { value: 12, unit: 'em' } })
      invalid({ [spec.key]: { value: '12', unit: 'px' } })
    }
  })

  it('color 类：#RGB/#RRGGBB/#RRGGBBAA 与 token: 引用放行，颜色名与空串判红', () => {
    const colors = LOWCODE_STYLE_FIELDS.filter((s) => s.kind === 'color')
    // backgroundColor / color / borderColor + 2026-11-09 新增四边独立边框色。
    expect(colors.length).toBe(7)
    for (const spec of colors) {
      valid({ [spec.key]: '#fff' })
      valid({ [spec.key]: '#ff0000' })
      valid({ [spec.key]: '#ff000080' })
      valid({ [spec.key]: 'token:brand' })
      invalid({ [spec.key]: 'red' })
      invalid({ [spec.key]: '' })
      invalid({ [spec.key]: 16711680 })
    }
  })

  it('pattern 类（boxShadow）：受限字符集内放行；带分号/括号判红（不许把 CSS 注入当样式）', () => {
    const patterns = LOWCODE_STYLE_FIELDS.filter((s) => s.kind === 'pattern')
    expect(patterns.length).toBe(1)
    const key = patterns[0].key
    valid({ [key]: '0 4px 12px -2px' })
    // rgba()/十六进制多层阴影是编辑器面板的常规取值：Java 端此前按 40 位通用串校验，
    // 括号与逗号一律判红，导致"编辑器能存、存草稿 400"（审查 P1-4）。两端现在同形。
    valid({ [key]: '0 2px 8px rgba(0, 0, 0, 0.2)' })
    valid({ [key]: '0 1px 2px #00000033, 0 8px 24px rgba(0, 0, 0, 0.2)' })
    invalid({ [key]: '0 4px 12px; color red' })
    invalid({ [key]: '0 4px 12px rgba(0 0 0 / 0.2)' })
    invalid({ [key]: 8 })
    // 与 Java 同步的 120 位上限：超长串不再无限放行
    invalid({ [key]: '0 0 0 ' + 'a'.repeat(120) })
  })

  it('styleValue 类（width/height/left/top）：数字与受限串放行，布尔判红', () => {
    const free = LOWCODE_STYLE_FIELDS.filter((s) => s.kind === 'styleValue')
    expect(free.map((s) => s.key).sort()).toEqual(['fontFamily', 'height', 'left', 'top', 'width'])
    for (const spec of free) {
      valid({ [spec.key]: 120 })
      valid({ [spec.key]: '120px' })
      valid({ [spec.key]: '50%' })
      invalid({ [spec.key]: true })
      invalid({ [spec.key]: null })
    }
  })

  it('表 ⇄ 注册表全量样式键：两侧各数一遍，任一侧漏键就红', () => {
    const registryKeys = Object.keys(FULL_STYLE.properties ?? {})
    expect(registryKeys.length).toBe(LOWCODE_STYLE_KEYS.length)
    for (const key of LOWCODE_STYLE_KEYS) expect(registryKeys).toContain(key)
    for (const key of registryKeys) expect(LOWCODE_STYLE_KEYS).toContain(key)
  })

  it('表自身不许出现无 kind 归属或重复键的条目（新增键忘了分类就是这里红）', () => {
    const seen = new Set<string>()
    for (const spec of LOWCODE_STYLE_FIELDS) {
      expect(spec.key).toBeTruthy()
      expect(['number', 'styleValue', 'length', 'color', 'enum', 'pattern']).toContain(spec.kind)
      expect(spec.label).toBeTruthy()
      expect(seen.has(spec.key)).toBe(false)
      seen.add(spec.key)
    }
  })
})

/**
 * 页面级外观（pageMeta 的三项新增能力）。
 *
 * 这组用例的用途不是"证明能存"，而是把三条硬边界钉在契约层：
 *  - 颜色只收 #RRGGBB（页面级颜色直接进根容器与导航栏 API，没有 token 解析上下文）；
 *  - 导航栏不开放图标/跳转（否则等于绕过 action 白名单）；
 *  - 分享图必须是素材 UUIDv7（不接受任意 URL，避免外链与 SSRF 面）。
 */
describe('页面级外观：背景 / 导航栏 / 分享卡片', () => {
  function withMeta(patch: Json): Json {
    const schema = baseSchema()
    schema.pageMeta = { ...(schema.pageMeta as Json), ...patch }
    return schema
  }

  function badPaths(patch: Json): string[] {
    const result = validateLowcodePageSchema(withMeta(patch))
    return result.ok ? [] : result.issues.map((issue) => issue.path)
  }

  it('合法值通过；三项全部缺省也不报错', () => {
    expect(validateLowcodePageSchema(baseSchema()).ok).toBe(true)
    const result = validateLowcodePageSchema(withMeta({
      pageBackground: '#14161c',
      navigation: { style: 'custom', title: '校园首页', backgroundColor: '#14161c', textColor: '#ffffff' },
      share: { title: '来肥哥校园看看', description: '校内闲置与活动', imageAssetId: '018f2c1e-9a3b-7c4d-8e5f-0123456789ab' },
    }))
    expect(result.ok).toBe(true)
  })

  it('页面外壳语言键：三处可配、非法拒绝、空串视作未配置', () => {
    const ok = validateLowcodePageSchema(withMeta({
      titleI18nKey: 'mini.tpl.home.title',
      navigation: { style: 'custom', title: '校园首页', titleI18nKey: 'mini.tpl.home.nav' },
      share: { title: '来肥哥校园看看', titleI18nKey: 'mini.tpl.home.share' },
    }))
    expect(ok.ok).toBe(true)
    // 编辑器 clearable 清空写空串：等同于未配置，不阻断保存/发布
    expect(badPaths({ titleI18nKey: '' })).toEqual([])
    for (const bad of ['not a key!', 'mini..tpl', '.leading', 'a'.repeat(97), 'home#title']) {
      expect(badPaths({ titleI18nKey: bad }), bad).toContain('pageMeta.titleI18nKey')
    }
    expect(badPaths({ navigation: { style: 'custom', titleI18nKey: 'bad key' } }))
      .toContain('pageMeta.navigation.titleI18nKey')
    expect(badPaths({ share: { title: 'ok', titleI18nKey: 'bad key' } }))
      .toContain('pageMeta.share.titleI18nKey')
    // 分享描述没有端上消费者（onShareAppMessage 只有 title/path/imageUrl），不开放语言键
    expect(badPaths({ share: { title: 'ok', descriptionI18nKey: 'mini.tpl.home.shareDesc' } }))
      .toContain('pageMeta.share.descriptionI18nKey')
  })

  it('页面背景色只收 #RRGGBB（3/8 位与 token 引用都拒绝）', () => {
    for (const bad of ['#fff', '#14161cff', 'token:background', '14161c', '#GGGGGG']) {
      expect(badPaths({ pageBackground: bad }), bad).toContain('pageMeta.pageBackground')
    }
  })

  it('导航栏：style 必填、文字色黑白二选一、未登记字段拒绝', () => {
    expect(badPaths({ navigation: { backgroundColor: '#ffffff' } })).toContain('pageMeta.navigation.style')
    expect(badPaths({ navigation: { style: 'fancy' } })).toContain('pageMeta.navigation.style')
    expect(badPaths({ navigation: { style: 'custom', textColor: '#333333' } })).toContain('pageMeta.navigation.textColor')
    expect(badPaths({ navigation: { style: 'custom', backgroundColor: '#fff' } })).toContain('pageMeta.navigation.backgroundColor')
    expect(badPaths({ navigation: { style: 'custom', title: 'x'.repeat(31) } })).toContain('pageMeta.navigation.title')
    expect(badPaths({ navigation: { style: 'custom', iconUrl: 'https://evil.example/x.png' } }))
      .toContain('pageMeta.navigation.iconUrl')
  })

  it('分享卡片：title 必填、描述限长、图片须素材 UUIDv7', () => {
    expect(badPaths({ share: { description: '无标题' } })).toContain('pageMeta.share.title')
    expect(badPaths({ share: { title: 'ok', description: 'x'.repeat(121) } })).toContain('pageMeta.share.description')
    expect(badPaths({ share: { title: 'ok', imageAssetId: 'asset_001' } })).toContain('pageMeta.share.imageAssetId')
    expect(badPaths({ share: { title: 'ok', imageAssetId: 'https://cdn.example/x.png' } }))
      .toContain('pageMeta.share.imageAssetId')
  })
})
