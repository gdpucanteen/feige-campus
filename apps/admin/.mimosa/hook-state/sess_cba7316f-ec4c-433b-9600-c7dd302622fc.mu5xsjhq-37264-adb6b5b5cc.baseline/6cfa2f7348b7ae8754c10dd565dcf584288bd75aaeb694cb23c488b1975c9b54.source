import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'

const { app, createApp, setSchoolIdProvider, initLocaleModules, syncLocaleToBackend, sentryInit, tracing, authStore } = vi.hoisted(() => ({
  app: { use: vi.fn().mockReturnThis(), mount: vi.fn().mockReturnThis() },
  createApp: vi.fn(),
  setSchoolIdProvider: vi.fn(),
  initLocaleModules: vi.fn(),
  syncLocaleToBackend: vi.fn(),
  sentryInit: vi.fn(),
  tracing: vi.fn(() => ({ name: 'tracing' })),
  authStore: vi.fn(),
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
vi.mock('@/api', () => ({ setSchoolIdProvider }))
vi.mock('./stores', () => ({ useAuthStore: authStore }))
vi.mock('./styles/index.css', () => ({}))

describe('main.ts startup branches', () => {
  beforeEach(() => {
    vi.resetModules()
    vi.clearAllMocks()
    createApp.mockReturnValue(app)
    authStore.mockReturnValue({ schoolId: 42 })
    initLocaleModules.mockResolvedValue(undefined)
    vi.stubEnv('VITE_SENTRY_DSN', 'https://public@example.ingest.sentry.io/1')
  })

  afterEach(() => vi.unstubAllEnvs())

  it('initializes Sentry and safely reads school id from the auth store', async () => {
    await import('./main')

    expect(sentryInit).toHaveBeenCalledWith(expect.objectContaining({ dsn: 'https://public@example.ingest.sentry.io/1', environment: expect.any(String) }))
    expect(tracing).toHaveBeenCalled()
    const provider = setSchoolIdProvider.mock.calls.at(-1)?.[0] as () => number
    expect(provider()).toBe(42)
  })

  it('falls back to zero when the auth store cannot be accessed', async () => {
    authStore.mockImplementationOnce(() => { throw new Error('pinia unavailable') })
    await import('./main')

    const provider = setSchoolIdProvider.mock.calls.at(-1)?.[0] as () => number
    expect(provider()).toBe(0)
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
