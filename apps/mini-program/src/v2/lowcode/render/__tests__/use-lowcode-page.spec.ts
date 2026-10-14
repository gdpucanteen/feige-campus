/**
 * useLowcodePage 组合式测试（阶段六，工程手册 §8）。
 * 全部依赖注入 fake：钉住加载状态机、数据绑定 overlay、失败可见、动作分发、上下文参数。
 */
import { describe, expect, it, vi } from 'vitest'
import { instantiateTemplate } from '../../../../../../../packages/api-contract/src/lowcode/templates'
import { createDataSourceFetcher } from '../../data/data-source-fetcher'
import { createActionRunner, type ActionPlatform } from '../../action/action-executor'
import type { RuntimeTransport } from '../../runtime/runtime-page-store'
import { regionStyle } from '../region-style'
import { resolveThemeTokens } from '../theme'
import { useLowcodePage, type LowcodePageDeps } from '../use-lowcode-page'

function runtimeResponse(pageKey: string, templateKey: string, releaseId: string) {
  const schema = instantiateTemplate(templateKey, { pageKey })
  return { pageKey, releaseId, revision: 1, schema: JSON.stringify(schema), publishedAt: '2026-09-30T00:00:00Z' }
}

function fakePlatform(): ActionPlatform & Record<string, ReturnType<typeof vi.fn>> {
  return {
    navigateTo: vi.fn(),
    currentPath: vi.fn(() => '/v2/pages/lowcode/index'),
    navigateToLogin: vi.fn(),
    isAuthenticated: vi.fn(() => true),
    showModal: vi.fn(async () => true),
    setClipboard: vi.fn(),
    callPhone: vi.fn(),
    openExternal: vi.fn(),
    sharePage: vi.fn(),
    track: vi.fn(),
    toast: vi.fn(),
  } as ActionPlatform & Record<string, ReturnType<typeof vi.fn>>
}

function buildDeps(overrides: {
  runtime?: RuntimeTransport
  dataGet?: (path: string, query?: Record<string, string | number | undefined>) => Promise<unknown>
  platform?: ActionPlatform
  routeContext?: Record<string, string>
}): LowcodePageDeps {
  const runtime = overrides.runtime ?? {
    getRuntimePage: async (pageKey: string) => runtimeResponse(pageKey, 'campus-home-v1', 'rel_home_1'),
  }
  const dataGet = overrides.dataGet ?? (async (_path?: string, _query?: Record<string, string | number | undefined>) => ({ items: [], nextCursor: null, hasMore: false }))
  return {
    transport: runtime,
    dataTransport: { get: (path, query) => dataGet(path, query) },
    platform: overrides.platform ?? fakePlatform(),
    routeContext: overrides.routeContext,
  }
}

describe('useLowcodePage', () => {
  it('加载成功：区域/节点就绪，数据绑定把白名单投影写入目标节点 props', async () => {
    const dataGet = vi.fn(async (_path?: string, _query?: Record<string, string | number | undefined>) => ({
      items: [
        { id: 'a1', title: '迎新晚会', state: 'OPEN', endsAt: '2026-10-01T18:00:00+08:00', tenantId: 't1', seller: { nickname: 'x' } },
      ],
      nextCursor: null, hasMore: false,
    }))
    const page = useLowcodePage('home', buildDeps({ dataGet: (path, query) => dataGet(path, query) }))

    await page.refresh()

    expect(page.status.value).toBe('loaded')
    expect(page.releaseId.value).toBe('rel_home_1')
    expect(page.regions.value.length).toBe(5)
    const listRegion = page.regions.value.find((r) => r.id === 'list-region')!
    const listNode = listRegion.nodes.find((n) => n.node.id === 'activity-list')!
    const props = listNode.node.props as Record<string, unknown>
    expect(Array.isArray(props.items)).toBe(true)
    const firstItem = (props.items as Record<string, unknown>[])[0]
    expect(firstItem.title).toBe('迎新晚会')
    expect(firstItem.seller).toBeUndefined()
    expect(page.dataErrors.value).toEqual([])
  })

  it('数据源失败：错误可见、目标节点保留 schema props', async () => {
    const page = useLowcodePage('home', buildDeps({
      dataGet: async () => { throw new Error('network down') },
    }))
    await page.refresh()

    expect(page.status.value).toBe('loaded')
    expect(page.dataErrors.value[0]).toContain('ds-activity-list')
    expect(page.dataErrors.value[0]).toContain('network down')
    const listRegion = page.regions.value.find((r) => r.id === 'list-region')!
    const listNode = listRegion.nodes.find((n) => n.node.id === 'activity-list')!
    expect((listNode.node.props as Record<string, unknown>).items).toBeUndefined()
  })

  it('条件显隐：visibleWhen 不成立剔除节点；数据未达 fail-open 保留（2026-10-08 自定义闭环）', async () => {
    const schema = {
      schemaVersion: '3.0',
      pageKey: 'home',
      target: ['h5', 'mini-program'],
      pageMeta: { title: 'x', route: { h5: '/home', miniProgram: '/v2/pages/lowcode/index' } },
      regions: [{
        id: 'r1',
        nodes: [
          {
            id: 'n-visibility', componentType: 'data-list', componentVersion: '1.0.0',
            props: { itemLayout: 'plain', showDivider: true },
            // 字段路径限于组件绑定面（data-list 仅 props.items）：映射把数据源 state 标量投到
            // props.items，条件 eq 做"状态门"——只有 OPEN 状态才显示该列表
            visibleWhen: { fieldPath: 'items', operator: 'eq', value: 'OPEN' },
          },
          { id: 'n-plain', componentType: 'text', componentVersion: '1.0.0', props: { content: 'always' } },
        ],
      }],
      dataBindings: [{
        sourceId: 'ds-activity-list', targetNodeId: 'n-visibility',
        fieldMapping: [{ from: 'state', to: 'props.items' }],
      }],
      compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'] },
      fallback: { mode: 'page-safe-fallback', message: 'x' },
    }
    let dataPayload: unknown = { items: [{ state: 'CLOSED' }] }
    const runtime = {
      getRuntimePage: async (pageKey: string) => ({
        pageKey, releaseId: 'rel_vis_1', revision: 1,
        schema: JSON.stringify(schema), publishedAt: '2026-09-30T00:00:00Z',
      }),
    }
    const page = useLowcodePage('home', buildDeps({
      runtime,
      dataGet: async () => dataPayload,
    }))

    // 场景一：绑定数据投出 items='CLOSED'，eq OPEN 不成立 → 条件节点剔除，无条件节点保留
    await page.refresh()
    let ids = page.regions.value[0].nodes.map((n) => n.node.id)
    expect(ids).toContain('n-plain')
    expect(ids).not.toContain('n-visibility')

    // 场景二：数据未达（取数失败，无 overlay）→ fail-open：条件节点保留，不把数据故障放大成内容缺失
    dataPayload = { items: [{ state: 'OPEN' }] }
    const failing = useLowcodePage('home', buildDeps({
      runtime,
      dataGet: async () => { throw new Error('network down') },
    }))
    await failing.refresh()
    ids = failing.regions.value[0].nodes.map((n) => n.node.id)
    expect(ids).toContain('n-visibility')
    expect(ids).toContain('n-plain')
    expect(failing.dataErrors.value.length).toBeGreaterThan(0)
  })

  it('详情上下文：routeContext.activityId 进入取数路径；缺失则数据错误可见', async () => {
    const dataGet = vi.fn(async (_path?: string, _query?: Record<string, string | number | undefined>) => ({ id: 'act-123', title: 'x', endsAt: '2026-10-01T18:00:00+08:00' }))
    const page = useLowcodePage('activity-detail', buildDeps({
      dataGet: (path, query) => dataGet(path, query),
      runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'activity-detail-v1', 'rel_act_1') },
      routeContext: { activityId: 'act-2026-freshman' },
    }))
    await page.refresh()
    expect(dataGet).toHaveBeenCalledWith('/api/v2/activities/act-2026-freshman', expect.anything())
    const countdown = page.regions.value.flatMap((r) => r.nodes).find((n) => n.node.id === 'activity-countdown')!
    expect((countdown.node.props as Record<string, unknown>).endsAt).toBe('2026-10-01T18:00:00+08:00')

    const missing = useLowcodePage('activity-detail', buildDeps({
      runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'activity-detail-v1', 'rel_act_1') },
    }))
    await missing.refresh()
    expect(missing.dataErrors.value.join('\n')).toContain('缺少合法上下文参数 activityId')
  })

  it('首载失败：安全兜底，无区域；再次成功恢复', async () => {
    let healthy = false
    const page = useLowcodePage('home', buildDeps({
      runtime: {
        getRuntimePage: async (pageKey) => {
          if (!healthy) throw new Error('offline')
          return runtimeResponse(pageKey, 'campus-home-v1', 'rel_ok')
        },
      },
    }))
    await page.refresh()
    expect(page.status.value).toBe('fallback-safe')
    expect(page.regions.value).toEqual([])

    healthy = true
    await page.refresh()
    expect(page.status.value).toBe('loaded')
    expect(page.regions.value.length).toBeGreaterThan(0)
  })

  it('新版本内容非法：回退旧版本渲染（fallback-stale）', async () => {
    const responses: Record<string, { pageKey: string; releaseId: string; revision: number; schema: string; publishedAt: string }> = {}
    responses.home = runtimeResponse('home', 'campus-home-v1', 'rel_1')
    const page = useLowcodePage('home', buildDeps({
      runtime: { getRuntimePage: async (pageKey) => responses[pageKey] },
    }))
    await page.refresh()

    const tampered = JSON.parse(responses.home.schema) as Record<string, unknown>
    tampered.actions = [{ id: 'evil', actionType: 'invoke-api', config: {} }]
    responses.home = { ...responses.home, releaseId: 'rel_2', schema: JSON.stringify(tampered) }
    await page.refresh()

    expect(page.status.value).toBe('fallback-stale')
    expect(page.releaseId.value).toBe('rel_1')
    expect(page.renderIssues.value.join('\n')).toContain('ACTION_TYPE_FORBIDDEN')
    expect(page.regions.value.length).toBeGreaterThan(0)
  })

  it('动作分发：schema 中的 track-event 动作经执行器送达平台', async () => {
    const platform = fakePlatform()
    const page = useLowcodePage('activity-detail', buildDeps({
      platform,
      runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'activity-detail-v1', 'rel_act_1') },
    }))
    await page.refresh()

    const result = page.runAction('track-signup')
    expect(result?.ok).toBe(true)
    expect(platform.track).toHaveBeenCalledWith('activity.signup.tap', {})
  })

  it('渲染问题上报进入 renderIssues', async () => {
    const page = useLowcodePage('home', buildDeps({}))
    page.reportRenderIssue({ kind: 'unknown-type', message: '暂不支持的组件' })
    expect(page.renderIssues.value.join('\n')).toContain('unknown-type')
  })

  it('数据绑定：容器内的嵌套节点也能拿到 overlay（回归：顶层 map 实现下静默无数据）', async () => {
    // 与契约侧同源：绑定目标只要求"本页存在的节点 id"（存在性，非顶层），3.1 起容器可带子节点。
    // 上一版 buildRegions 只按 region.nodes 顶层 map overlay ⇒ 容器内被绑定的节点渲染时拿不到数据。
    const schema = instantiateTemplate('campus-home-v1', { pageKey: 'home' }) as unknown as {
      schemaVersion: string
      regions: Array<{ id: string; nodes: Array<Record<string, unknown>> }>
      dataBindings: Array<{ sourceId: string; targetNodeId: string; fieldMapping: Array<{ from: string; to: string }> }>
    }
    schema.schemaVersion = '3.1'
    const region = schema.regions.find((r) => r.id === 'list-region')!
    region.nodes.push({
      id: 'box',
      componentType: 'container',
      componentVersion: '1.0.0',
      props: { direction: 'vertical' },
      style: {},
      events: [],
      visibleWhen: null,
      nodes: [{
        id: 'nested-list',
        componentType: 'data-list',
        componentVersion: '1.0.0',
        props: { itemLayout: 'card' },
        style: {},
        events: [],
        visibleWhen: null,
      }],
    })
    schema.dataBindings = [
      { sourceId: 'ds-activity-list', targetNodeId: 'nested-list', fieldMapping: [{ from: 'items', to: 'props.items' }] },
    ]
    const runtime: RuntimeTransport = {
      getRuntimePage: async (pageKey: string) => ({
        pageKey, releaseId: 'rel_nested_1', revision: 1, schema: JSON.stringify(schema), publishedAt: '2026-09-30T00:00:00Z',
      }),
    }
    const dataGet = vi.fn(async (_path: string, _query?: Record<string, string | number | undefined>) => ({
      items: [{ id: 'a1', title: '迎新晚会' }], nextCursor: null, hasMore: false,
    }))
    const page = useLowcodePage('home', buildDeps({ runtime, dataGet: (path, query) => dataGet(path, query) }))

    await page.refresh()

    expect(page.status.value).toBe('loaded')
    const listRegion = page.regions.value.find((r) => r.id === 'list-region')!
    const box = listRegion.nodes.find((n) => n.node.id === 'box')!.node
    const nested = (box.nodes as Array<{ id: string; props?: Record<string, unknown> }>)
      .find((n) => n.id === 'nested-list')!
    // schema props 保留 + overlay 注入
    expect(nested.props!.itemLayout).toBe('card')
    expect(Array.isArray(nested.props!.items)).toBe(true)
    expect(page.dataErrors.value).toEqual([])
  })

  it('regionStyle：stack/row/grid 的 flex 映射与 gap 单位', () => {
    expect(regionStyle({ type: 'stack', gap: { value: 12, unit: 'rpx' } })).toMatchObject({ 'flex-direction': 'column', gap: '12rpx' })
    expect(regionStyle({ type: 'row', gap: { value: 50, unit: 'percent' } })).toMatchObject({ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '50%' })
    expect(regionStyle({ type: 'grid' })).toMatchObject({ 'flex-wrap': 'wrap' })
  })

  it('主题解析：未登记主题回退默认主题', () => {
    expect(resolveThemeTokens('theme-campus-default-v1').primary).toBe('#1677ff')
    expect(resolveThemeTokens('theme-unknown').primary).toBe('#1677ff')
  })

  it('fetcher 独立冒烟（与页面组合式解耦的传输契约）', async () => {
    const fetcher = createDataSourceFetcher({ get: async () => ({ items: [{ id: 'a' }], hasMore: true, nextCursor: 'c' }) })
    const result = await fetcher.fetch('ds-activity-list')
    expect(result.items[0]).toEqual({ id: 'a' })
    expect(result.hasMore).toBe(true)
    expect(createActionRunner).toBeTypeOf('function')
  })
})
