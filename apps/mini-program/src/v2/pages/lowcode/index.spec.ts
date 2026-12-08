import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, inject, ref } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { LOWCODE_PENDING_ACTIONS_KEY } from '../../lowcode/render/pending-actions'

const mocks = vi.hoisted(() => ({
  route: { path: '/home', params: {} as Record<string, string> },
  didShow: undefined as (() => void) | undefined,
  shareFactory: undefined as (() => { title?: string; path?: string; imageUrl?: string }) | undefined,
  useLowcodePage: vi.fn(),
  resolveLowcodeAsset: vi.fn((): unknown => undefined),
  setNavigationBarColor: vi.fn(() => Promise.resolve()),
  setNavigationBarTitle: vi.fn(() => Promise.resolve()),
  pageMock: undefined as Record<string, unknown> | undefined,
}))

vi.mock('@tarojs/taro', () => ({
  useRouter: () => mocks.route,
  useDidShow: (callback: () => void) => { mocks.didShow = callback },
  useShareAppMessage: (factory: () => unknown) => { mocks.shareFactory = factory as typeof mocks.shareFactory },
  default: {
    setNavigationBarColor: mocks.setNavigationBarColor,
    setNavigationBarTitle: mocks.setNavigationBarTitle,
  },
}))

vi.mock('../../lowcode/render/use-lowcode-page', () => ({
  useLowcodePage: (...args: unknown[]) =>
    (mocks.useLowcodePage as unknown as (...a: unknown[]) => unknown)(...args),
}))

vi.mock('../../services/api/lowcode', () => ({
  resolveLowcodeAsset: (...args: unknown[]) =>
    (mocks.resolveLowcodeAsset as unknown as (...a: unknown[]) => unknown)(...args),
}))

const LowcodeNodeStub = defineComponent({
  name: 'LowcodeNode',
  emits: ['action', 'render-issue', 'form-field'],
  setup() {
    const pending = inject(LOWCODE_PENDING_ACTIONS_KEY, null)
    return { pendingReady: pending !== null }
  },
  template: '<view :data-pending="String(pendingReady)" />',
})

async function mountHost() {
  const mod = await import('./index.vue')
  return mount(mod.default, {
    global: {
      stubs: { LowcodeNode: LowcodeNodeStub },
    },
  })
}

beforeEach(() => {
  mocks.route.path = '/home'
  mocks.route.params = {}
  mocks.didShow = undefined
  mocks.shareFactory = undefined
  mocks.useLowcodePage.mockReset()
  const pageMock = {
    status: ref('loaded'),
    theme: ref({}),
    regions: ref([]),
    dataErrors: ref([]),
    // 宿主会读 schema.pageMeta（页面背景/导航栏/分享），缺省给 null 表示尚未拉到
    page: ref(null),
    refresh: vi.fn(),
    runAction: vi.fn(),
    reportRenderIssue: vi.fn(),
    formValues: ref({}),
    setFormField: vi.fn(),
    pendingActionIds: ref(new Set<string>()),
  }
  mocks.pageMock = pageMock
  mocks.useLowcodePage.mockReturnValue(pageMock)
})

describe('lowcode page host', () => {
  it('运行时宿主把 pendingActionIds 注入每个 LowcodeNode（不经过 LowcodeShell）', async () => {
    const page = mocks.pageMock as { regions: { value: unknown[] } }
    page.regions.value = [{ id: 'r1', layout: {}, nodes: [{ node: { id: 'n1' } }] }]

    const wrapper = await mountHost()
    const node = wrapper.findComponent(LowcodeNodeStub)

    expect(node.exists()).toBe(true)
    expect(node.attributes('data-pending')).toBe('true')
    wrapper.unmount()
  })

  // 页面宿主挂载重（拉主题+注册表），全量并行时 5s 默认超时会被 CPU 争用误杀，放宽到 15s。
  it('maps the public H5 activity route to activity-detail and passes route context', async () => {
    mocks.route.path = '/activity?activityId=a1'
    mocks.route.params = { activityId: 'a1' }

    const wrapper = await mountHost()
    const [pageKey, deps] = mocks.useLowcodePage.mock.calls[0] as [string, { routeContext: Record<string, string> }]

    expect(pageKey).toBe('activity-detail')
    expect(deps.routeContext).toEqual({ activityId: 'a1' })
    expect(mocks.didShow).toEqual(expect.any(Function))
    wrapper.unmount()
  }, 15_000)

  it('prefers an explicit pageKey query for the shared mini-program host', async () => {
    mocks.route.path = '/v2/pages/lowcode/index?pageKey=product-detail&listingId=l1'
    mocks.route.params = { pageKey: 'product-detail', listingId: 'l1' }

    const wrapper = await mountHost()
    const [pageKey, deps] = mocks.useLowcodePage.mock.calls[0] as [string, { routeContext: Record<string, string> }]

    expect(pageKey).toBe('product-detail')
    expect(deps.routeContext).toEqual({ pageKey: 'product-detail', listingId: 'l1' })
    wrapper.unmount()
  })

  /**
   * 页面根必须消费 theme.background / theme.text。
   * 修复前根容器固定用全局 --feige-bg：编辑器里选了「暗夜」，端侧仍是白底——
   * 运营以为改了、用户看到没变，是典型的假能力。
   */
  it('页面根消费主题背景与正文色', async () => {
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({ background: '#14161c', text: '#e6e8ee' }),
      regions: ref([]),
      dataErrors: ref([]),
      page: ref(null),
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
    })

    const wrapper = await mountHost()
    const root = wrapper.find('.lowcode-page').element as HTMLElement

    expect(root.style.backgroundColor).toBe('rgb(20, 22, 28)')
    expect(root.style.color).toBe('rgb(230, 232, 238)')
    wrapper.unmount()
  })

  it('主题未提供 token 时不写内联样式（交给 CSS 兜底，不覆盖成空值）', async () => {
    const wrapper = await mountHost()
    const root = wrapper.find('.lowcode-page').element as HTMLElement

    expect(root.getAttribute('style')).toBeNull()
    wrapper.unmount()
  })

  /**
   * 页面背景的三级优先级：pageMeta.pageBackground（手填）> theme.background > CSS。
   * 手填值必须压过主题——运营填它就是为了"这一页不跟随主题"。
   */
  it('页面背景：pageMeta.pageBackground 覆盖主题背景', async () => {
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({ background: '#f5f6fa', text: '#1f2329' }),
      regions: ref([]),
      dataErrors: ref([]),
      page: ref({ pageMeta: { title: 'x', pageBackground: '#14161c' } }),
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
    })

    const wrapper = await mountHost()
    const root = wrapper.find('.lowcode-page').element as HTMLElement

    expect(root.style.backgroundColor).toBe('rgb(20, 22, 28)')
    // 正文色仍来自主题：页面背景是运营手填的单值，没有配套正文色可继承
    expect(root.style.color).toBe('rgb(31, 35, 41)')
    wrapper.unmount()
  })

  /** 分享卡片：share.title 优先，缺省回落 pageMeta.title，再缺省用 pageKey。 */
  it('分享卡片：按 share.title → pageMeta.title → pageKey 逐级回落', async () => {
    const schema = ref<Record<string, unknown> | null>({ pageMeta: { title: '页面标题', share: { title: '分享标题' } } })
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({}),
      regions: ref([]),
      dataErrors: ref([]),
      page: schema,
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
    })

    const wrapper = await mountHost()
    expect(mocks.shareFactory).toEqual(expect.any(Function))
    expect(mocks.shareFactory!()).toMatchObject({
      title: '分享标题',
      path: '/v2/pages/lowcode/index?pageKey=home',
    })

    schema.value = { pageMeta: { title: '页面标题' } }
    await flushPromises()
    expect(mocks.shareFactory!().title).toBe('页面标题')

    schema.value = null
    await flushPromises()
    expect(mocks.shareFactory!().title).toBe('home')
    wrapper.unmount()
  })

  /** 宿主转发：LowcodeNode 的 form-field 事件必须落到组合式 setFormField（表单收集闭环）。 */
  it('表单字段事件转发：form-field 负载写入 setFormField', async () => {
    const setFormField = vi.fn()
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({}),
      regions: ref([{ id: 'r1', layout: {}, nodes: [{ node: { id: 'n1' } }] }]),
      dataErrors: ref([]),
      page: ref(null),
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
      formValues: ref({}),
      setFormField,
    })

    const wrapper = await mountHost()
    wrapper.findComponent(LowcodeNodeStub).vm.$emit('form-field', { key: 'errandPickupPoint', value: '宿舍楼 A 栋' })
    await flushPromises()
    expect(setFormField).toHaveBeenCalledWith('errandPickupPoint', '宿舍楼 A 栋')
    wrapper.unmount()
  })

  /** 宿主转发：action 与 render-issue 事件必须落到组合式 runAction / reportRenderIssue（动作分发与渲染问题上报）。 */
  it('事件转发：action 走 runAction、render-issue 走 reportRenderIssue', async () => {
    const runAction = vi.fn()
    const reportRenderIssue = vi.fn()
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({}),
      regions: ref([{ id: 'r1', layout: {}, nodes: [{ node: { id: 'n1' } }] }]),
      dataErrors: ref([]),
      page: ref(null),
      refresh: vi.fn(),
      runAction,
      reportRenderIssue,
      formValues: ref({}),
      setFormField: vi.fn(),
    })

    const wrapper = await mountHost()
    wrapper.findComponent(LowcodeNodeStub).vm.$emit('action', { actionId: 'go-errand-form' })
    wrapper.findComponent(LowcodeNodeStub).vm.$emit('render-issue', { kind: 'unknown-type', message: '暂不支持的组件' })
    await flushPromises()
    expect(runAction).toHaveBeenCalledWith('go-errand-form')
    expect(reportRenderIssue).toHaveBeenCalledWith({ kind: 'unknown-type', message: '暂不支持的组件' })
    wrapper.unmount()
  })

  /** 分享卡片带图：pageMeta.share.imageAssetId 解析出同步 URL 时进 imageUrl；解析不出不带图。 */
  it('分享卡片：imageAssetId 解析成功带图；解析失败回落无图卡片', async () => {
    const schema = ref<Record<string, unknown> | null>({
      pageMeta: { title: '页面标题', share: { title: '分享标题', imageAssetId: 'asset_share_1' } },
    })
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({}),
      regions: ref([]),
      dataErrors: ref([]),
      page: schema,
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
    })

    const wrapper = await mountHost()
    mocks.resolveLowcodeAsset.mockReturnValue('https://cdn.feige.com/share.png')
    expect(mocks.shareFactory!()).toMatchObject({
      title: '分享标题',
      imageUrl: 'https://cdn.feige.com/share.png',
    })

    mocks.resolveLowcodeAsset.mockReturnValue(undefined)
    schema.value = { pageMeta: { title: '页面标题', share: { title: '分享标题', imageAssetId: 'asset_share_1' } } }
    await flushPromises()
    expect(mocks.shareFactory!().imageUrl).toBeUndefined()
    wrapper.unmount()
  })

  /** 页面外壳语言键：分享标题按当前语言取词，缺键回退字面值。 */
  it('页面外壳语言键：分享标题按语言键取词，缺键回退字面值', async () => {
    const schema = ref<Record<string, unknown> | null>({
      pageMeta: {
        title: '页面标题',
        share: { title: '分享标题', titleI18nKey: 'mini.onboarding.title' },
      },
    })
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({}),
      regions: ref([]),
      dataErrors: ref([]),
      page: schema,
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
    })

    const wrapper = await mountHost()
    expect(mocks.shareFactory!().title).toBe('欢迎使用肥哥校园')

    schema.value = { pageMeta: { title: '页面标题', share: { title: '分享标题', titleI18nKey: 'mini.missing.key' } } }
    await flushPromises()
    // 缺键不能被显示成 key 字符串：回退原始标题字面值
    expect(mocks.shareFactory!().title).toBe('分享标题')
    wrapper.unmount()
  })

  /** 兜底态（fallback-safe）必须提供重试入口：点击重新触发 refresh，而不是只能切页重进。 */
  it('兜底态提供重试入口，点击重新触发 refresh', async () => {
    const refresh = vi.fn()
    mocks.useLowcodePage.mockReturnValue({
      status: ref('fallback-safe'),
      theme: ref({}),
      regions: ref([]),
      dataErrors: ref([]),
      page: ref(null),
      refresh,
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
    })

    const wrapper = await mountHost()
    const retry = wrapper.find('.lowcode-page__retry')
    expect(retry.exists()).toBe(true)
    await retry.trigger('tap')
    expect(refresh).toHaveBeenCalled()
    wrapper.unmount()
  })

  /** 原始数据源错误含 sourceId、租户/用户 ID：页面只显示可读提示，不把诊断串印给用户。 */
  it('数据源错误只显示可读提示，不泄露 sourceId 与用户 ID', async () => {
    const page = mocks.pageMock as {
      dataErrors: { value: string[] }
      regions: { value: unknown[] }
    }
    page.dataErrors.value = ['ds-wallet: [RESOURCE_NOT_FOUND] 租户 1 用户 01a22532-2fae-7000-a4e5-446204787666 尚无钱包读模型']
    page.regions.value = [{
      id: 'r1',
      layout: {},
      nodes: [{
        node: {
          id: 'n1', componentType: 'text', componentVersion: '1.0.0',
          props: {}, style: {}, events: [], visibleWhen: null,
        },
      }],
    }]

    const wrapper = await mountHost()
    const notice = wrapper.find('.lowcode-page__data-error')
    expect(notice.exists()).toBe(true)
    expect(notice.text()).not.toContain('ds-wallet')
    expect(notice.text()).not.toContain('01a22532')
    wrapper.unmount()
  })

  /** loaded 但 regions 全空：渲染内置空态兜底，不裸整屏空白（防御纵深，契约层已拦零节点发布）。 */
  it('loaded 但无可渲染节点时渲染空态兜底', async () => {
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({}),
      regions: ref([]),
      dataErrors: ref([]),
      page: ref({ pageMeta: { title: 'x' } }),
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
    })

    const wrapper = await mountHost()
    expect(wrapper.find('.lowcode-page__state-title').text()).toBe('页面暂无内容')
    wrapper.unmount()
  })

  /** 导航栏：H5 下 TARO_ENV 非 weapp 直接返回（API 无实现会 reject，导航栏是锦上添花不打断渲染）。 */
  it('导航栏：非 weapp 环境不调用平台配色 API（H5 分支）', async () => {
    const schema = ref<Record<string, unknown> | null>({
      pageMeta: { navigation: { style: 'custom', textColor: '#ffffff', backgroundColor: '#1677ff', title: '飞鸽校园' } },
    })
    mocks.useLowcodePage.mockReturnValue({
      status: ref('loaded'),
      theme: ref({}),
      regions: ref([]),
      dataErrors: ref([]),
      page: schema,
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
    })

    const wrapper = await mountHost()
    await flushPromises()
    // 测试环境 TARO_ENV 非 weapp：applyNavigationBar 在 130 行直接返回，平台 API 不被调用
    expect(mocks.setNavigationBarColor).not.toHaveBeenCalled()
    expect(mocks.setNavigationBarTitle).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})