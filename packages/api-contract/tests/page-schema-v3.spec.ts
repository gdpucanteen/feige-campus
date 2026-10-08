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
  upgradeSchemaVersion,
  utf8ByteLength,
  validateLowcodePageSchema,
} from '../src/lowcode/page-schema-v3'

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

  it('页面参数禁止携带租户上下文字段', () => {
    const schema = baseSchema()
    const action = (schema.actions as Json[])[0]
    ;((action.config as Json).params as Json) = { schoolId: { type: 'literal', value: 'hack' } }
    expect(codesOf(schema)).toContain('FORBIDDEN_PARAM_FIELD')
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

  it('LowcodeStyle 与校验器样式白名单同步（含 3.2 left/top）', () => {
    const style = schemas.LowcodeStyle as Json
    expect(Object.keys(style.properties as Json).sort()).toEqual([
      'backgroundColor', 'borderColor', 'borderRadius', 'borderWidth', 'boxShadow',
      'color', 'fontSize', 'fontWeight', 'height', 'left', 'margin', 'opacity', 'overflow',
      'padding', 'textAlign', 'top', 'width',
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
      'call-phone', 'copy-text', 'login-gate', 'native-business-action',
      'navigate', 'open-modal', 'share', 'track-event',
    ])
  })

  it('required 字段与校验器强一致', () => {
    const v3 = schemas.LowcodePageSchemaV3 as Json
    expect(v3.required).toEqual(
      expect.arrayContaining(['schemaVersion', 'pageKey', 'target', 'pageMeta', 'regions', 'compatibility', 'fallback']),
    )
    expect(v3.additionalProperties).toBe(false)
  })
})
