import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createTaroTokenStore } from '../../services/api/client'

const { taro, memory, toast } = vi.hoisted(() => ({
  memory: new Map<string, unknown>(),
  taro: {
    request: vi.fn(),
    getStorageSync: vi.fn((key: string) => memory.get(key)),
    setStorageSync: vi.fn((key: string, value: unknown) => memory.set(key, value)),
    removeStorageSync: vi.fn((key: string) => memory.delete(key)),
    showModal: vi.fn(() => Promise.resolve({ confirm: true, cancel: false })),
    getLocation: vi.fn(() => Promise.resolve({ latitude: 30.65, longitude: 104.06, accuracy: 15 })),
    navigateTo: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(() => Promise.resolve()),
  },
  toast: { feigeToast: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../shared/toast', () => toast)
vi.mock('../../shared/subscribe', () => ({ requestSubscribe: vi.fn() }))
vi.mock('../../shared/theme', () => ({ useFontScale: () => ({ pageMetaStyle: '' }) }))
vi.mock('../../i18n', () => ({
  useMiniI18n: () => ({
    t: (key: string, params?: Record<string, unknown>) => params ? `${key} ${JSON.stringify(params)}` : key,
  }),
}))
vi.mock('../../shared/use-page-title', () => ({ usePageTitle: vi.fn() }))

const tokens = createTaroTokenStore()
let unmountWrapper: (() => void) | undefined
let abortPendingRefresh: (() => void) | undefined

function response(statusCode: number, data: unknown) {
  return { statusCode, data: JSON.stringify(data), header: { 'content-type': 'application/json' } }
}

function invite() {
  return {
    inviteId: 'invite-old',
    orderId: 'order-old',
    orderNo: 'NO-old',
    feeAmountMinor: 800,
    currency: 'CNY',
    serviceWindowStart: '2026-11-11T09:00:00Z',
    serviceWindowEnd: '2026-11-11T10:00:00Z',
    pickupPoint: '东门快递点',
    distanceMeters: 300,
    expiresAt: '2026-11-11T12:00:00Z',
  }
}

beforeEach(() => {
  unmountWrapper = undefined
  abortPendingRefresh = undefined
  memory.clear()
  vi.clearAllMocks()
  taro.showModal.mockResolvedValue({ confirm: true, cancel: false })
  taro.getLocation.mockResolvedValue({ latitude: 30.65, longitude: 104.06, accuracy: 15 })
  taro.navigateTo.mockResolvedValue(undefined)
  tokens.saveTokens({ accessToken: 'old-access-token', refreshToken: 'old-refresh-token', tokenType: 'Bearer', expiresInSeconds: 3600 })
})

afterEach(() => {
  unmountWrapper?.()
  unmountWrapper = undefined
  abortPendingRefresh?.()
  abortPendingRefresh = undefined
  return flushPromises()
})

describe('rider invites uses the real V2 client identity guard', () => {
  it('does not replay accept after a delayed 401 refresh resolves into a different identity', async () => {
    let releaseRefresh!: (result: ReturnType<typeof response>) => void
    const requests: Array<{ url: string; method: string; header: Record<string, string> }> = []
    taro.request.mockImplementation((options: { url: string; method: string; header: Record<string, string> }) => {
      requests.push(options)
      if (options.url.endsWith('/errand/rider-invites')) {
        return Promise.resolve(response(200, { items: [invite()] }))
      }
      if (options.url.endsWith('/errand/orders/order-old/accept')) {
        return Promise.resolve(response(401, {
          code: 'AUTH_TOKEN_EXPIRED', number: 40101, httpStatus: 401,
          message: 'expired', traceId: 'trace-refresh-race', retryable: false, details: {},
        }))
      }
      if (options.url.endsWith('/auth/refresh')) {
        return new Promise((resolve) => {
          releaseRefresh = resolve
          abortPendingRefresh = () => resolve(response(500, {
            code: 'INTERNAL_ERROR', number: 50000, httpStatus: 500,
            message: 'test cleanup', traceId: 'trace-cleanup', retryable: false, details: {},
          }))
        })
      }
      throw new Error(`Unexpected request: ${options.method} ${options.url}`)
    })

    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    unmountWrapper = () => wrapper.unmount()
    await flushPromises()
    await wrapper.find('.v2-ri__btn--primary').trigger('tap')
    await flushPromises()

    expect(taro.request).toHaveBeenCalled()
    expect(requests.filter((request) => request.url.endsWith('/auth/refresh'))).toHaveLength(1)
    expect(requests.filter((request) => request.url.endsWith('/errand/orders/order-old/accept'))).toHaveLength(1)
    expect(requests.find((request) => request.url.endsWith('/errand/orders/order-old/accept'))?.header.Authorization)
      .toBe('Bearer old-access-token')

    tokens.saveTokens({ accessToken: 'new-access-token', refreshToken: 'new-refresh-token', tokenType: 'Bearer', expiresInSeconds: 3600 })
    releaseRefresh(response(200, {
      accessToken: 'rotated-old-access-token', refreshToken: 'rotated-old-refresh-token',
      tokenType: 'Bearer', expiresInSeconds: 3600,
    }))
    abortPendingRefresh = undefined
    await flushPromises()

    const acceptRequests = requests.filter((request) => request.url.endsWith('/errand/orders/order-old/accept'))
    expect(acceptRequests).toHaveLength(1)
    expect(acceptRequests.map((request) => request.header.Authorization)).toEqual(['Bearer old-access-token'])
    expect(taro.navigateTo).not.toHaveBeenCalled()
    expect(tokens.getAccessToken()).toBe('new-access-token')
  })
})
