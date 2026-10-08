import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { mount } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  route: { path: '/home', params: {} as Record<string, string> },
  didShow: undefined as (() => void) | undefined,
  useLowcodePage: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  useRouter: () => mocks.route,
  useDidShow: (callback: () => void) => { mocks.didShow = callback },
}))

vi.mock('../../lowcode/render/use-lowcode-page', () => ({
  useLowcodePage: (...args: unknown[]) => mocks.useLowcodePage(...args),
}))

vi.mock('../../services/api/lowcode', () => ({
  resolveLowcodeAsset: vi.fn(),
}))

async function mountHost() {
  const mod = await import('./index.vue')
  return mount(mod.default, {
    global: {
      stubs: { LowcodeNode: true },
    },
  })
}

beforeEach(() => {
  mocks.route.path = '/home'
  mocks.route.params = {}
  mocks.didShow = undefined
  mocks.useLowcodePage.mockReset()
  mocks.useLowcodePage.mockReturnValue({
    status: ref('loaded'),
    theme: ref({}),
    regions: ref([]),
    dataErrors: ref([]),
    refresh: vi.fn(),
    runAction: vi.fn(),
    reportRenderIssue: vi.fn(),
  })
})

describe('lowcode page host', () => {
  it('maps the public H5 activity route to activity-detail and passes route context', async () => {
    mocks.route.path = '/activity?activityId=a1'
    mocks.route.params = { activityId: 'a1' }

    const wrapper = await mountHost()
    const [pageKey, deps] = mocks.useLowcodePage.mock.calls[0] as [string, { routeContext: Record<string, string> }]

    expect(pageKey).toBe('activity-detail')
    expect(deps.routeContext).toEqual({ activityId: 'a1' })
    expect(mocks.didShow).toEqual(expect.any(Function))
    wrapper.unmount()
  })

  it('prefers an explicit pageKey query for the shared mini-program host', async () => {
    mocks.route.path = '/v2/pages/lowcode/index?pageKey=product-detail&listingId=l1'
    mocks.route.params = { pageKey: 'product-detail', listingId: 'l1' }

    const wrapper = await mountHost()
    const [pageKey, deps] = mocks.useLowcodePage.mock.calls[0] as [string, { routeContext: Record<string, string> }]

    expect(pageKey).toBe('product-detail')
    expect(deps.routeContext).toEqual({ pageKey: 'product-detail', listingId: 'l1' })
    wrapper.unmount()
  })
})