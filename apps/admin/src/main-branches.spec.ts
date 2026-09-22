import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'

const { app, createApp, initLocaleModules, syncLocaleToBackend, sentryInit, tracing } = vi.hoisted(() => ({
  app: { use: vi.fn().mockReturnThis(), mount: vi.fn().mockReturnThis() },
  createApp: vi.fn(),
  initLocaleModules: vi.fn(),
  syncLocaleToBackend: vi.fn(),
  sentryInit: vi.fn(),
  tracing: vi.fn(() => ({ name: 'tracing' })),
}))

vi.mock('vue', () => ({ createApp }))
vi.mock('pinia', () => ({ createPinia: vi.fn(() => ({ pinia: true })) }))
vi.mock('@sentry/vue', () => ({ init: sentryInit, browserTracingIntegration: tracing }))
vi.mock('element-plus/dist/index.css', () => ({}))
vi.mock('element-plus/theme-chalk/dark/css-vars.css', () => ({}))
vi.mock('@feige/i18n', () => ({
  default: { global: { locale: { value: 'en-US' } } },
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
})
