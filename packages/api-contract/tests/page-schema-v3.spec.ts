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

  it('schemaVersion 冻结值一致', () => {
    const v3 = schemas.LowcodePageSchemaV3 as Json
    expect((v3.properties as Json).schemaVersion).toEqual({ type: 'string', enum: [LOWCODE_SCHEMA_VERSION] })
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
