/**
 * 应用入口的失败面用例：会话死亡、渲染异常、未处理拒绝、页面不存在这四条兜底路径
 * 全在 src/app.ts 的模块副作用里注册，所以只能"导入入口 → 当场取出注册的回调 → 真调一次"。
 * 与同目录 app.spec.ts 分工：那份钉"接线形状"（根组件是纯 options 对象、没装 V1 插件、
 * 四个钩子各注册一次 + 401 落认证页），这份钉"回调被真调用之后到底做了什么"。
 *
 * 为什么要在文件顶层快照一次：本包 vitest 配置是 `clearMocks: true`，每条用例前都会抹掉
 * mock 的调用记录——模块求值期发生的那次注册到用例里就已经是空历史了（我第一次就栽在这里，
 * 七个用例报的"0 times"是跑具的读数，不是入口没注册）。所以计数与回调都在导入后立刻取成
 * 普通变量，之后断言打在这些变量上；清空不影响它们。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, theme, crash, clientApi, vueHarness } = vi.hoisted(() => ({
  taro: {
    reLaunch: vi.fn(),
    onError: vi.fn(),
    onUnhandledRejection: vi.fn(),
    onPageNotFound: vi.fn(),
  },
  theme: { initTheme: vi.fn(), initFontScale: vi.fn(), applySkinPolicy: vi.fn() },
  crash: { recordCrash: vi.fn() },
  clientApi: {
    apiClient: { onUnauthorized: vi.fn() },
    onTokensLifecycle: vi.fn(() => () => undefined),
    // 外壳启动拉取按"已登录"跑（未登录跳过逻辑另有用例覆盖），这里给一个非空令牌。
    currentAccessToken: vi.fn(() => 'spec-token'),
    // 登录优化批次：app.ts → silent-login → identity.ts 在模块求值期调 createTaroTokenStore
    createTaroTokenStore: vi.fn(() => ({ getAccessToken: vi.fn(() => null), saveTokens: vi.fn(), clear: vi.fn() })),
  },
  vueHarness: {
    rootOptions: null as unknown,
    appConfig: {} as Record<string, unknown>,
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('./v2/shared/theme', () => theme)
vi.mock('./v2/shared/crash-buffer', () => crash)
vi.mock('./v2/services/api/client', () => clientApi)
// #59：app 入口持有实时通知通道；本文件只判失败面，通道必须是替身（真实现会去读未 mock 的令牌）。
vi.mock('./v2/services/realtime-notify', () => ({
  startRealtimeNotifications: vi.fn(),
  stopRealtimeNotifications: vi.fn(),
  subscribeRealtimeChat: vi.fn(() => vi.fn()),
  onRealtimeNotification: vi.fn(() => vi.fn()),
}))
vi.mock('./app.scss', () => ({}))
// 入口现在还引入 i18n 运行时（需要 vue 的 ref）；这里只替换 createApp，其余 vue 导出保持真实实现。
vi.mock('vue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue')>()
  return {
    ...actual,
    createApp: (options: unknown) => {
      vueHarness.rootOptions = options
      // R-15：入口会 app.use(Pinia)；mock 保持 Vue app 的最小形状（use/config）
      return { config: vueHarness.appConfig, use: () => undefined }
    },
  }
})

await import('./app')

const registered = {
  initTheme: theme.initTheme.mock.calls.length,
  initFontScale: theme.initFontScale.mock.calls.length,
  onUnauthorized: clientApi.apiClient.onUnauthorized.mock.calls.length,
  onError: taro.onError.mock.calls.length,
  onUnhandledRejection: taro.onUnhandledRejection.mock.calls.length,
  onPageNotFound: taro.onPageNotFound.mock.calls.length,
  onUnauthorizedCb: clientApi.apiClient.onUnauthorized.mock.calls[0]?.[0] as (() => void) | undefined,
  onErrorCb: taro.onError.mock.calls[0]?.[0] as ((r: unknown) => void) | undefined,
  onRejectionCb: taro.onUnhandledRejection.mock.calls[0]?.[0] as ((r: unknown) => void) | undefined,
  onPageNotFoundCb: taro.onPageNotFound.mock.calls[0]?.[0] as ((r: unknown) => void) | undefined,
}

beforeEach(() => {
  taro.reLaunch.mockResolvedValue({})
})

describe('入口装配（模块求值期）', () => {
  it('导入即初始化主题与字号档位（令牌不跟 --font-scale 那条微信硬坑的接线点）', () => {
    expect(registered.initTheme).toBe(1)
    expect(registered.initFontScale).toBe(1)
  })

  it('四条兜底各注册一次：多注册会重复上报，少注册就是静默不兜底', () => {
    expect(registered.onError).toBe(1)
    expect(registered.onUnhandledRejection).toBe(1)
    expect(registered.onPageNotFound).toBe(1)
    expect(registered.onUnauthorized).toBe(1)
    expect(registered.onErrorCb).toBeTypeOf('function')
    expect(registered.onRejectionCb).toBeTypeOf('function')
    expect(registered.onPageNotFoundCb).toBeTypeOf('function')
    expect(registered.onUnauthorizedCb).toBeTypeOf('function')
  })

  it('根组件是纯 options 对象且带 onShow 钩子位（SFC 形态会让 H5 找不到页面实例）', () => {
    const options = vueHarness.rootOptions as { onShow?: () => unknown } | null
    expect(options).not.toBeNull()
    expect(typeof options?.onShow).toBe('function')
    expect(options?.onShow?.()).toBeUndefined()
  })
})

describe('会话死亡与页面不存在都回到确定页面，回不去要落进错误缓冲', () => {
  it('401 吊销/刷新裁决 → reLaunch 到认证页，跳转成功就不额外记崩溃', async () => {
    registered.onUnauthorizedCb!()
    await vi.waitFor(() => expect(taro.reLaunch).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' }))
    expect(crash.recordCrash).not.toHaveBeenCalled()
  })

  it('认证页也跳不动时记 onUnauthorized.reLaunch，而不是静默停在死会话上', async () => {
    taro.reLaunch.mockRejectedValue(new Error('reLaunch:fail'))

    registered.onUnauthorizedCb!()
    await vi.waitFor(() => expect(crash.recordCrash).toHaveBeenCalledWith(
      'onUnauthorized.reLaunch',
      '登录页跳转失败',
    ))
  })

  it('页面不存在 → reLaunch 首页，不再白屏', async () => {
    registered.onPageNotFoundCb!({ path: '/v2/pages/nope/index' })
    await vi.waitFor(() => expect(taro.reLaunch).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' }))
    expect(crash.recordCrash).not.toHaveBeenCalled()
  })

  it('连首页都回不去时记 onPageNotFound.reLaunch', async () => {
    taro.reLaunch.mockRejectedValue(new Error('reLaunch:fail'))

    registered.onPageNotFoundCb!({})
    await vi.waitFor(() => expect(crash.recordCrash).toHaveBeenCalledWith(
      'onPageNotFound.reLaunch',
      '首页跳转失败',
    ))
  })
})

describe('全局异常兜底', () => {
  it('Taro.onError 的原始结果整份进缓冲（不做摘要，摘要会把现场抹掉）', () => {
    const err = new Error('renderer blew up')

    registered.onErrorCb!(err)

    expect(crash.recordCrash).toHaveBeenCalledTimes(1)
    expect(crash.recordCrash).toHaveBeenCalledWith('onError', err)
  })

  it('onUnhandledRejection 取 reason 入缓冲；回调参数缺失也不炸', () => {
    const reason = new Error('promise rejected')

    registered.onRejectionCb!({ reason })
    expect(crash.recordCrash).toHaveBeenCalledWith('onUnhandledRejection', reason)

    crash.recordCrash.mockClear()
    registered.onRejectionCb!(undefined)
    expect(crash.recordCrash).toHaveBeenCalledWith('onUnhandledRejection', undefined)
  })

  it('Vue 的 app.config.errorHandler 也被接进同一个缓冲（组件内抛出不逃单）', () => {
    expect(typeof vueHarness.appConfig.errorHandler).toBe('function')
    const err = new Error('setup failed')

    ;(vueHarness.appConfig.errorHandler as (e: unknown) => void)(err)

    expect(crash.recordCrash).toHaveBeenCalledWith('vue.errorHandler', err)
  })
})
