/**
 * useLowcodePage 组合式测试（阶段六，工程手册 §8）。
 * 全部依赖注入 fake：钉住加载状态机、数据绑定 overlay、失败可见、动作分发、上下文参数。
 */
import { describe, expect, it, vi } from 'vitest'
import { instantiateTemplate } from '../../../../../../../packages/api-contract/src/lowcode/templates'
import { LOWCODE_SCHEMA_LIMITS } from '../../../../../../../packages/api-contract/src/lowcode/page-schema-v3'
import { createDataSourceFetcher } from '../../data/data-source-fetcher'
import { createActionRunner, type ActionPlatform } from '../../action/action-executor'
import type { RuntimeTransport } from '../../runtime/runtime-page-store'
import { regionStyle } from '../region-style'
import { resolveThemeTokens } from '../theme'
import { useLowcodePage, scanRenderShape, truncateSchemaForRender, LOWCODE_RENDER_LIMITS, type LowcodePageDeps } from '../use-lowcode-page'

function runtimeResponse(pageKey: string, templateKey: string, releaseId: string) {
  const schema = instantiateTemplate(templateKey, { pageKey })
  return { pageKey, releaseId, revision: 1, schema: JSON.stringify(schema), publishedAt: '2026-09-30T00:00:00Z' }
}

function fakePlatform(): Omit<ActionPlatform, 'getFormValues'> & Record<string, ReturnType<typeof vi.fn>> {
  return {
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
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
  } as Omit<ActionPlatform, 'getFormValues'> & Record<string, ReturnType<typeof vi.fn>>
}

function buildDeps(overrides: {
  runtime?: RuntimeTransport
  dataGet?: (path: string, query?: Record<string, string | number | undefined>) => Promise<unknown>
  platform?: Omit<ActionPlatform, 'getFormValues'>
  routeContext?: Record<string, string>
  onRenderIssue?: (issue: { kind: string; message: string }) => void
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
    onRenderIssue: overrides.onRenderIssue,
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

  it('CT-B2：身份来源取数失败 ⇒ 交易入口与主体展示位降级为不可用态（不再是能点的"立即购买"）', async () => {
    // 真实缺陷：商品详情的 ds-product-summary 挂掉后，purchase-entry 仍按 schema props 渲染成
    // 一个亮着的「立即购买」，旁边还放着模板占位（"商品标题（点击编辑）"）。用户点下去看似发起
    // 购买，身份根本没取到——fail-open 的静默业务损失。
    const dataGet = async (path: string) => {
      // 只让身份来源挂掉；推荐列表照常返回，用来验证降级不扩大化
      if (path.includes('/listings/')) throw new Error('network down')
      return { items: [], nextCursor: null, hasMore: false }
    }
    const page = useLowcodePage('product-detail', buildDeps({
      dataGet: (path) => dataGet(path),
      runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'product-detail-v1', 'rel_pd_1') },
      routeContext: { listingId: 'listing-2026-abc' },
    }))
    await page.refresh()

    expect(page.status.value).toBe('loaded')
    expect(page.dataErrors.value.join('\n')).toContain('ds-product-summary')

    const nodes = page.regions.value.flatMap((r) => r.nodes)
    // 入口 + 身份来源的两个绑定目标：全部降级，既不留武装按钮也不放模板占位
    for (const id of ['purchase-entry', 'product-info-node', 'product-gallery-node']) {
      const found = nodes.find((n) => n.node.id === id)
      expect(found, `${id} 应被降级`).toBeDefined()
      expect(found!.node.componentType, `${id} 不再是原组件`).toBe('error-state')
      expect(found!.node.events ?? [], `${id} 降级后必须失能`).toEqual([])
    }
    // 装饰位不受影响：推荐列表取数成功 ⇒ 仍在渲染 data-list
    expect(nodes.find((n) => n.node.id === 'recommend-list')!.node.componentType).toBe('data-list')
  })

  it('CT-B2 边界：推荐位取数失败不连带关闭报名入口（身份来源成功 ⇒ 入口保持武装）', async () => {
    // 反向钉住"不扩大化"：活动详情的「猜你喜欢」挂了，报名入口必须还在——
    // 活动身份已取到，推荐位失败只是内容缺失，不该把交易入口一起关掉。
    const dataGet = async (path: string) => {
      if (path === '/api/v2/activities') throw new Error('recommend down')
      return { items: [{ endsAt: '2026-10-01T18:00:00+08:00' }], nextCursor: null, hasMore: false }
    }
    const page = useLowcodePage('activity-detail', buildDeps({
      dataGet: (path) => dataGet(path),
      runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'activity-detail-v1', 'rel_act_1') },
      routeContext: { activityId: 'act-2026-freshman' },
    }))
    await page.refresh()

    // 装饰来源失败要可见（不静默），但不触发降级
    expect(page.dataErrors.value.join('\n')).toContain('ds-activity-list')
    const nodes = page.regions.value.flatMap((r) => r.nodes)
    const signup = nodes.find((n) => n.node.id === 'activity-signup')!
    expect(signup.node.componentType).toBe('signup-entry')
    expect((signup.node.events ?? [])[0]).toEqual({ event: 'tap', actionId: 'signup-activity' })
    const countdown = nodes.find((n) => n.node.id === 'activity-countdown')!
    expect(countdown.node.componentType).toBe('activity-countdown')
    expect((countdown.node.props as Record<string, unknown>).endsAt).toBe('2026-10-01T18:00:00+08:00')
  })

  it('CT-B2 边界：身份来源未在本页绑定 ⇒ 静态入口保持武装', async () => {
    // 首页这类静态页上的报名入口不依赖任何详情数据源，降级名单为空 ⇒ 原样渲染
    const schema = {
      schemaVersion: '3.0',
      pageKey: 'home',
      target: ['h5', 'mini-program'],
      pageMeta: { title: 'x', route: { h5: '/home', miniProgram: '/v2/pages/lowcode/index' } },
      regions: [{
        id: 'r1',
        nodes: [{
          id: 'entry', componentType: 'signup-entry', componentVersion: '1.0.0',
          props: { label: '立即报名', signupActionKey: 'activity:signup:join' }, visibleWhen: null,
        }],
      }],
      compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'] },
      fallback: { mode: 'page-safe-fallback', message: 'x' },
    }
    const page = useLowcodePage('home', buildDeps({
      runtime: {
        getRuntimePage: async (pageKey) => ({
          pageKey, releaseId: 'rel_static_1', revision: 1,
          schema: JSON.stringify(schema), publishedAt: '2026-09-30T00:00:00Z',
        }),
      },
    }))
    await page.refresh()

    const entry = page.regions.value[0].nodes[0]
    expect(entry.node.componentType).toBe('signup-entry')
    expect(page.dataErrors.value).toEqual([])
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

  it('搜索上下文：表单 q 进入数据源 query，输入防抖重取，路由同名参数不串入', async () => {
    vi.useFakeTimers()
    try {
      const dataGet = vi.fn(async (_path?: string, _query?: Record<string, string | number | undefined>) => ({
        items: [{ id: 'c1', title: '迎新晚会', excerpt: 'x', seller: { nickname: '不该外流' } }],
        nextCursor: null, hasMore: false,
      }))
      const page = useLowcodePage('search-lowcode', buildDeps({
        dataGet: (path, query) => dataGet(path, query),
        routeContext: { q: '路由里的同名参数' },
        runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'search-v1', 'rel_search_1') },
      }))
      // 首次加载：q 只认表单，路由同名参数不能冒充搜索词；空关键词不发请求也不报错。
      await page.refresh()
      expect(dataGet).not.toHaveBeenCalled()
      expect(page.dataErrors.value).toEqual([])
      // 初始空关键词：列表已显示“输入关键词开始搜索”，加载更多必须一起藏掉
      const idleMore = page.regions.value.flatMap((r) => r.nodes).find((n) => n.node.id === 'search-more')!
      expect((idleMore.node.props as Record<string, unknown>).hidden).toBe(true)

      page.setFormField('q', '迎新')
      await vi.advanceTimersByTimeAsync(299)
      expect(dataGet).not.toHaveBeenCalled()
      await vi.advanceTimersByTimeAsync(1)
      expect(dataGet).toHaveBeenCalledTimes(1)
      expect(dataGet).toHaveBeenLastCalledWith('/api/v2/search/contents', { cursor: undefined, limit: undefined, q: '迎新' })
      const list = page.regions.value.flatMap((r) => r.nodes).find((n) => n.node.id === 'search-items')!
      expect((list.node.props as Record<string, unknown>).items).toEqual([
        { id: 'c1', title: '迎新晚会', excerpt: 'x' },
      ])

      // 连续输入只取最后一次
      page.setFormField('q', '晚会')
      page.setFormField('q', '晚会门票')
      await vi.advanceTimersByTimeAsync(300)
      expect(dataGet).toHaveBeenCalledTimes(2)
      expect(dataGet).toHaveBeenLastCalledWith('/api/v2/search/contents', { cursor: undefined, limit: undefined, q: '晚会门票' })
    } finally {
      vi.useRealTimers()
    }
  })

  it('搜索分页：load-more 带 sourceId 按游标追加下一页，没有更多后不再请求', async () => {
    vi.useFakeTimers()
    try {
      let call = 0
      const dataGet = vi.fn(async (_path?: string, _query?: Record<string, string | number | undefined>) => {
        call += 1
        return call === 1
          ? { items: [{ id: 'c1', title: '第一页' }], nextCursor: 'cur-1', hasMore: true }
          : { items: [{ id: 'c2', title: '第二页' }], nextCursor: null, hasMore: false }
      })
      const page = useLowcodePage('search-lowcode', buildDeps({
        dataGet: (path, query) => dataGet(path, query),
        runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'search-v1', 'rel_search_more') },
      }))
      await page.refresh()
      page.setFormField('q', '迎新')
      await vi.advanceTimersByTimeAsync(300)
      expect(dataGet).toHaveBeenCalledTimes(1)

      const before = page.regions.value.flatMap((r) => r.nodes).find((n) => n.node.id === 'search-items')!
      expect((before.node.props as Record<string, unknown>).items).toEqual([{ id: 'c1', title: '第一页' }])
      const firstMore = page.regions.value.flatMap((r) => r.nodes).find((n) => n.node.id === 'search-more')!
      expect((firstMore.node.props as Record<string, unknown>).hidden).toBe(false)

      await page.loadMore('ds-search-contents')
      expect(dataGet).toHaveBeenCalledTimes(2)
      expect(dataGet).toHaveBeenLastCalledWith('/api/v2/search/contents', { cursor: 'cur-1', limit: undefined, q: '迎新' })
      const after = page.regions.value.flatMap((r) => r.nodes).find((n) => n.node.id === 'search-items')!
      expect((after.node.props as Record<string, unknown>).items).toEqual([
        { id: 'c1', title: '第一页' },
        { id: 'c2', title: '第二页' },
      ])

      // hasMore=false：再点不请求、不重复追加；末尾节点切“没有更多了”
      const more = page.regions.value.flatMap((r) => r.nodes).find((n) => n.node.id === 'search-more')!
      expect((more.node.props as Record<string, unknown>).state).toBe('exhausted')
      await page.loadMore('ds-search-contents')
      expect(dataGet).toHaveBeenCalledTimes(2)
    } finally {
      vi.useRealTimers()
    }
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

  it('动作分发：报名入口经执行器把路由上下文 activityId 带到原生校园页', async () => {
    const platform = fakePlatform()
    const page = useLowcodePage('activity-detail', buildDeps({
      platform,
      runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'activity-detail-v1', 'rel_act_1') },
      routeContext: { activityId: 'act-2026-freshman' },
    }))
    await page.refresh()

    const result = page.runAction('signup-activity')
    expect(result?.ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages-trade/campus/index?activityId=act-2026-freshman')
  })

  it('异步动作：settings-save 期间 pendingActionIds 含 actionId，promise 完成后必复位', async () => {
    let resolveSave!: (value: { ok: boolean }) => void
    const saveSettings = vi.fn(() => new Promise<{ ok: boolean }>((resolve) => { resolveSave = resolve }))
    const platform = fakePlatform()
    const page = useLowcodePage('settings-lowcode', buildDeps({
      platform: { ...platform, saveSettings },
      runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'settings-v1', 'rel_settings_1') },
    }))
    await page.refresh()
    for (const [key, value] of Object.entries({
      directMessagePolicy: 'EVERYONE',
      showFollowingList: 'true',
      showFavoritesList: 'true',
      showWalletEntry: 'true',
      allowSearchIndexing: 'false',
      showCampusBadge: 'true',
    })) page.setFormField(key, value)

    const result = page.runAction('save-privacy-settings')
    expect(result?.pending).toBeInstanceOf(Promise)
    expect(page.pendingActionIds.value.has('save-privacy-settings')).toBe(true)

    resolveSave({ ok: true })
    await result!.pending
    expect(page.pendingActionIds.value.has('save-privacy-settings')).toBe(false)
  })

  it('渲染问题上报进入 renderIssues，并交给遥测钩子', async () => {
    const onRenderIssue = vi.fn()
    const page = useLowcodePage('home', buildDeps({ onRenderIssue }))
    page.reportRenderIssue({ kind: 'unknown-type', message: '暂不支持的组件' })
    expect(page.renderIssues.value.join('\n')).toContain('unknown-type')
    expect(onRenderIssue).toHaveBeenCalledWith(
      { kind: 'unknown-type', message: '暂不支持的组件' },
      { pageKey: 'home', releaseId: null },
    )
  })

  it('渲染健壮性：超总节点上限的 schema 被运行时校验挡为 fallback-safe（不渲染不拖垮）', async () => {
    const platform = fakePlatform()
    // 11 region × 100 节点 = 1100 总节点 > 契约 MAX_NODES_TOTAL=1000：运行时校验（store 层防线）
    // 先行拒绝 → fallback-safe，绝不渲染超限内容。渲染端 LOWCODE_RENDER_LIMITS 为纵深防御
    // （防校验被绕/未来上限放宽），其扫描/截断逻辑由纯函数测试钉住。
    const leaf = () => ({ id: 'n', componentType: 'text', componentVersion: '1.0.0', props: { content: 'x' }, style: {}, events: [], visibleWhen: null })
    const regions = Array.from({ length: 11 }, (_, r) => ({
      id: `r${r}`,
      nodes: Array.from({ length: 100 }, (_, i) => ({ ...leaf(), id: `r${r}-n${i}` })),
    }))
    const overTotal = { ...instantiateTemplate('campus-home-v1', { pageKey: 'home' }), regions }
    const runtime = { getRuntimePage: async () => ({ pageKey: 'home', releaseId: 'rel_x', revision: 1, schema: JSON.stringify(overTotal), publishedAt: '2026-09-30T00:00:00Z' }) }
    const page = useLowcodePage('home', buildDeps({ runtime, platform }))
    await page.refresh()
    expect(page.status.value).toBe('fallback-safe')
    expect(page.regions.value).toEqual([])
    expect(page.renderIssues.value.join('\n')).toContain('页面 Schema 未通过运行时校验')
  })

  it('渲染健壮性：scanRenderShape / truncateSchemaForRender 纯函数边界正确', () => {
    // 深度 6 链 + 总 14 节点：形状扫描正确（2 条链 × 7 节点）
    let chain: Record<string, unknown> = { id: 'l0', componentType: 'text', componentVersion: '1.0.0', props: { content: 'x' }, style: {}, events: [], visibleWhen: null }
    for (let d = 1; d <= 6; d += 1) {
      chain = { id: `l${d}`, componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' }, style: {}, events: [], visibleWhen: null, nodes: [chain] }
    }
    const schema = { schemaVersion: '3.0', pageKey: 'home', target: ['h5'], pageMeta: { title: 'x', route: { h5: '/home' } }, regions: [{ id: 'r', nodes: [chain, chain] }] } as never
    const shape = scanRenderShape(schema)
    expect(shape.count).toBe(14)
    expect(shape.depth).toBe(7)
    // 截断：深度 7 < 8 的树保持完整（修剪只在超限时发生）
    const truncated = truncateSchemaForRender(schema, LOWCODE_RENDER_LIMITS)
    expect((truncated.regions[0].nodes[0] as { nodes?: unknown }).nodes).toBeDefined()
    expect((truncated.regions[0].nodes[1] as { nodes?: unknown }).nodes).toBeDefined()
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
    expect(regionStyle({ type: 'stack', gap: { value: 12, unit: 'rpx' } })).toMatchObject({ 'flex-direction': 'column', gap: 'calc(12 * var(--feige-rpx))' })
    expect(regionStyle({ type: 'row', gap: { value: 50, unit: 'percent' } })).toMatchObject({ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '50%' })
    expect(regionStyle({ type: 'grid' })).toMatchObject({ 'flex-wrap': 'wrap' })
  })

  it('主题解析：未登记主题回退默认主题', () => {
    expect(resolveThemeTokens('theme-campus-default-v1')?.primary).toBe('#1677ff')
    expect(resolveThemeTokens('theme-unknown')?.primary).toBe('#1677ff')
  })

  it('主题解析：跟随皮肤 / 未指定都返回 undefined（壳不覆盖任何令牌）', () => {
    expect(resolveThemeTokens('theme-inherit-skin')).toBeUndefined()
    expect(resolveThemeTokens(undefined)).toBeUndefined()
  })

  it('表单收集：setFormField 累积、覆盖同 key、空 key 忽略（不可变更新）', () => {
    const page = useLowcodePage('home', buildDeps({}))
    page.setFormField('errandPickupPoint', '宿舍楼 A 栋')
    page.setFormField('errandPickupPoint', '宿舍楼 B 栋')
    page.setFormField('', 'ignored')
    expect(page.formValues.value).toEqual({ errandPickupPoint: '宿舍楼 B 栋' })
  })

  it('设置页：服务端隐私值回填到 formValues（开关/单选初值，直接保存不会缺项）', async () => {
    const runtime = {
      getRuntimePage: async (pageKey: string) => runtimeResponse(pageKey, 'settings-v1', 'rel_settings_1'),
    }
    const dataGet = vi.fn(async () => ({
      directMessagePolicy: 'FOLLOWERS_ONLY',
      showFollowingList: true,
      showFavoritesList: false,
      showWalletEntry: true,
      allowSearchIndexing: false,
      showCampusBadge: true,
    }))
    const page = useLowcodePage('settings-lowcode', buildDeps({ runtime, dataGet: () => dataGet() }))

    await page.refresh()

    expect(page.status.value).toBe('loaded')
    expect(page.formValues.value).toEqual({
      directMessagePolicy: 'FOLLOWERS_ONLY',
      showFollowingList: 'true',
      showFavoritesList: 'false',
      showWalletEntry: 'true',
      allowSearchIndexing: 'false',
      showCampusBadge: 'true',
    })
    const allNodes = page.regions.value.flatMap((region) => region.nodes)
    const dmNode = allNodes.find((n) => n.node.id === 'settings-dm-policy')!
    expect((dmNode.node.props as Record<string, unknown>).value).toBe('FOLLOWERS_ONLY')
    const walletNode = allNodes.find((n) => n.node.id === 'settings-show-wallet')!
    expect((walletNode.node.props as Record<string, unknown>).value).toBe(true)
  })

  it('表单提交全链路：宿主写入的字段经 getFormValues 进入 form-submit 跳转 query（组合式接线）', async () => {
    const platform = fakePlatform()
    const page = useLowcodePage('errand-publish', buildDeps({
      platform,
      runtime: { getRuntimePage: async (pageKey) => runtimeResponse(pageKey, 'errand-publish-v1', 'rel_ep_1') },
    }))
    await page.refresh()

    // 宿主（LowcodeNode form-field 事件）写入表单值 → 组合式 formValues → platformWithForm.getFormValues
    page.setFormField('errandPickupPoint', '宿舍楼 A 栋')
    page.setFormField('errandDeliverToPoint', '图书馆')
    const result = page.runAction('go-errand-form')
    expect(result?.ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith(
      '/v2/pages-trade/errand-publish/index?pickupPoint=%E5%AE%BF%E8%88%8D%E6%A5%BC%20A%20%E6%A0%8B&deliverToPoint=%E5%9B%BE%E4%B9%A6%E9%A6%86',
    )
  })

  it('fetcher 独立冒烟（与页面组合式解耦的传输契约）', async () => {
    const fetcher = createDataSourceFetcher({ get: async () => ({ items: [{ id: 'a' }], hasMore: true, nextCursor: 'c' }) })
    const result = await fetcher.fetch('ds-activity-list')
    expect(result.items[0]).toEqual({ id: 'a' })
    expect(result.hasMore).toBe(true)
    expect(createActionRunner).toBeTypeOf('function')
  })

  it('组合式主题：deps.themeRef 未提供时取页面 schema 自身 themeRef（模板默认跟皮肤）', async () => {
    const page = useLowcodePage('home', buildDeps({}))
    await page.refresh()
    // campus-home-v1 模板自 2026-12-01 起 themeRef = theme-inherit-skin：
    // 解析结果为空，壳不覆盖任何 --feige-*，颜色由当前小程序皮肤决定。
    expect(page.theme.value).toBeUndefined()
  })

  it('组合式主题：页面显式选了配色时按该主题解析 token', async () => {
    const deps = buildDeps({})
    const page = useLowcodePage('home', { ...deps, themeRef: 'theme-campus-default-v1' })
    await page.refresh()
    expect(page.theme.value?.primary).toBe('#1677ff')
  })

  it('渲染健壮性：truncateSchemaForRender 超限时按上限/深度修剪（保持剩余结构完整）', () => {
    // 深度 10 链：超过 MAX_RENDER_DEPTH=8 ⇒ 超深子树整段返回 []
    let deep: Record<string, unknown> = { id: 'd0', componentType: 'text', componentVersion: '1.0.0', props: { content: 'x' }, style: {}, events: [], visibleWhen: null }
    for (let d = 1; d <= 10; d += 1) {
      deep = { id: `d${d}`, componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' }, style: {}, events: [], visibleWhen: null, nodes: [deep] }
    }
    const deepSchema = { schemaVersion: '3.0', pageKey: 'home', target: ['h5'], pageMeta: { title: 'x', route: { h5: '/home' } }, regions: [{ id: 'r', nodes: [deep] }] } as never
    const pruned = truncateSchemaForRender(deepSchema, LOWCODE_RENDER_LIMITS)
    expect(pruned.regions[0].nodes).toHaveLength(1) // 根节点保留
    // 深度 8 层处截断：断言保留链存在（子树在超深处被 [] 化）
    expect((pruned.regions[0].nodes[0] as { nodes?: unknown }).nodes).toBeDefined()

    // 节点数超限：上限 + 20 个叶子 ⇒ 只保留前 MAX_RENDER_NODES 个，剩余被 break 跳过
    const leaf = () => ({ id: 'n', componentType: 'text', componentVersion: '1.0.0', props: { content: 'x' }, style: {}, events: [], visibleWhen: null })
    const overBy = LOWCODE_RENDER_LIMITS.MAX_RENDER_NODES + 20
    const many = { schemaVersion: '3.0', pageKey: 'home', target: ['h5'], pageMeta: { title: 'x', route: { h5: '/home' } }, regions: [{ id: 'r', nodes: Array.from({ length: overBy }, (_, i) => ({ ...leaf(), id: `n${i}` })) }] } as never
    const cut = truncateSchemaForRender(many, LOWCODE_RENDER_LIMITS)
    expect(cut.regions[0].nodes).toHaveLength(LOWCODE_RENDER_LIMITS.MAX_RENDER_NODES)
  })

  it('渲染健壮性：渲染端节点上限与契约同源（1000），深度 8 层仍为纵深防御', async () => {
    // 契约校验器（store 层防线）先于渲染端执行：MAX_NODE_DEPTH=4 < 渲染端 8；
    // 节点总数两端同源，合法发布流不会因为“契约放宽、渲染端没放宽”而被静默截断。
    // 仍钉住深度关系，防止未来放宽契约深度时渲染端 over-limit 分支突然可达而未测。
    expect(LOWCODE_RENDER_LIMITS.MAX_RENDER_NODES).toBe(LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL)
    const platform = fakePlatform()
    let chain: Record<string, unknown> = { id: 's0', componentType: 'text', componentVersion: '1.0.0', props: { content: 'x' }, style: {}, events: [], visibleWhen: null }
    for (let d = 1; d <= 5; d += 1) {
      chain = { id: `s${d}`, componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' }, style: {}, events: [], visibleWhen: null, nodes: [chain] }
    }
    const overDepth = { ...instantiateTemplate('campus-home-v1', { pageKey: 'home' }), regions: [{ id: 'r', nodes: [chain] }] }
    const runtime = { getRuntimePage: async () => ({ pageKey: 'home', releaseId: 'rel_deep', revision: 1, schema: JSON.stringify(overDepth), publishedAt: '2026-09-30T00:00:00Z' }) }
    const page = useLowcodePage('home', buildDeps({ runtime, platform }))
    await page.refresh()
    // 契约防线拦下：fallback-safe，render-over-limit（渲染端）不应被触发
    expect(page.status.value).toBe('fallback-safe')
    expect(platform.track).not.toHaveBeenCalledWith('lowcode.render.over-limit', expect.anything())
    expect(page.renderIssues.value.join('\n')).toContain('未通过运行时校验')
  })
})
