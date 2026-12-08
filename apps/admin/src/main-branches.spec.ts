import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'

const { app, createApp, initLocaleModules, syncLocaleToBackend, sentryInit, tracing, elMessageError } = vi.hoisted(() => ({
  // config 是 P3-29 全局错误兜底的挂载点（app.config.errorHandler）；替身缺它会在赋值处直接 TypeError
  app: { use: vi.fn().mockReturnThis(), mount: vi.fn().mockReturnThis(), config: {} },
  createApp: vi.fn(),
  initLocaleModules: vi.fn(),
  syncLocaleToBackend: vi.fn(),
  sentryInit: vi.fn(),
  tracing: vi.fn(() => ({ name: 'tracing' })),
  elMessageError: vi.fn(),
}))

vi.mock('vue', () => ({ createApp }))
vi.mock('pinia', () => ({ createPinia: vi.fn(() => ({ pinia: true })) }))
vi.mock('@sentry/vue', () => ({ init: sentryInit, browserTracingIntegration: tracing, captureException: vi.fn() }))
vi.mock('element-plus', () => ({ ElMessage: { error: elMessageError } }))
vi.mock('element-plus/dist/index.css', () => ({}))
vi.mock('element-plus/theme-chalk/dark/css-vars.css', () => ({}))
vi.mock('@feige/i18n', () => ({
  // t 必须可调用：errorHandler 用它取兜底标题（P3-29）
  default: { global: { locale: { value: 'en-US' }, t: (key: string) => `«${key}»` } },
  initLocaleModules,
  syncLocaleToBackend,
}))
vi.mock('./App.vue', () => ({ default: { name: 'App' } }))
vi.mock('./router', () => ({ default: { name: 'router' } }))
vi.mock('./styles/index.css', () => ({}))

describe('main.ts startup branches', () => {
  beforeEach(() => {
    vi.resetModules()
    vi.clearAllMocks()
    createApp.mockReturnValue(app)
    initLocaleModules.mockResolvedValue(undefined)
    vi.stubEnv('VITE_SENTRY_DSN', 'https://public@example.ingest.sentry.io/1')
  })

  afterEach(() => vi.unstubAllEnvs())

  it('initializes Sentry with the configured DSN and router tracing', async () => {
    await import('./main')

    expect(sentryInit).toHaveBeenCalledWith(expect.objectContaining({ dsn: 'https://public@example.ingest.sentry.io/1', environment: expect.any(String) }))
    expect(tracing).toHaveBeenCalled()
    expect(app.use).toHaveBeenCalledTimes(3)
    expect(app.mount).toHaveBeenCalledWith('#app')
  })

  it('skips Sentry entirely when no DSN is configured', async () => {
    vi.stubEnv('VITE_SENTRY_DSN', '')
    await import('./main')

    expect(sentryInit).not.toHaveBeenCalled()
    expect(app.mount).toHaveBeenCalledWith('#app')
  })

  it('logs a warning when locale module initialization rejects', async () => {
    const warning = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    initLocaleModules.mockRejectedValueOnce(new Error('locale load failed'))

    await import('./main')
    await Promise.resolve()

    expect(warning).toHaveBeenCalledWith(expect.stringContaining('[i18n]'), expect.any(Error))
    warning.mockRestore()
  })

  it('全局 errorHandler：同一处错误只提示一次，换错误再提示，文案走 i18n', async () => {
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined)
    await import('./main')
    const handler = app.config.errorHandler as unknown as (err: unknown, instance: null, info: string) => void

    handler(new Error('boom'), null, 'render')
    handler(new Error('boom'), null, 'render')
    expect(consoleError).toHaveBeenCalled()
    expect(elMessageError).toHaveBeenCalledTimes(1)
    expect(elMessageError).toHaveBeenCalledWith('«admin.v2.errorBoundary.title»')

    handler(new Error('bang'), null, 'render')
    expect(elMessageError).toHaveBeenCalledTimes(2)
    consoleError.mockRestore()
  })
})
