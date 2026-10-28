/**
 * V109 协议/政策文档展示页用例（2026-10-28 覆盖率攻坚）：
 *  - 200 → rich-text 渲染标题/版本/更新时间；导航栏标题回写；
 *  - 404 → 未发布空态（不泄漏草稿存在）；
 *  - 其他错误 → 错误态 + 重试按钮；
 *  - 无 docKey 路由参数 → 空态，不发起请求。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const mocks = vi.hoisted(() => ({
  route: { params: {} as Record<string, string> },
  getPublicAgreement: vi.fn(),
  setNavigationBarTitle: vi.fn(() => Promise.resolve()),
}))

vi.mock('@tarojs/taro', () => ({
  useRouter: () => mocks.route,
  default: { setNavigationBarTitle: mocks.setNavigationBarTitle },
}))

vi.mock('../../services/api/campus', () => ({
  getPublicAgreement: (...args: unknown[]) =>
    (mocks.getPublicAgreement as (...a: unknown[]) => unknown)(...args),
}))

function apiError(httpStatus: number, message = 'err'): V2ApiError {
  return new V2ApiError({
    code: 'INTERNAL', number: 1, httpStatus, message,
    traceId: 't', retryable: false, details: {}, envelope: true,
  })
}

function doc() {
  return {
    docKey: 'USER_AGREEMENT',
    title: '用户服务协议',
    version: 'v3.2',
    updatedAt: '2026-10-01T00:00:00Z',
    content: '<p>正文</p>',
  }
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.route.params = { docKey: 'USER_AGREEMENT' }
})

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 协议展示页', () => {
  it('200 → 渲染标题/版本/更新时间并回写导航栏标题', async () => {
    mocks.getPublicAgreement.mockResolvedValue(doc())
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('用户服务协议')
    expect(wrapper.text()).toContain('v3.2')
    expect(mocks.setNavigationBarTitle).toHaveBeenCalledWith({ title: '用户服务协议' })
    expect(mocks.getPublicAgreement).toHaveBeenCalledWith('USER_AGREEMENT')
    wrapper.unmount()
  })

  it('404 → 未发布空态，不回写导航栏', async () => {
    mocks.getPublicAgreement.mockRejectedValue(apiError(404, 'not found'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('暂未发布')
    expect(mocks.setNavigationBarTitle).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('其他错误 → 错误态 + 重试按钮，点重试重新拉取', async () => {
    mocks.getPublicAgreement.mockRejectedValue(apiError(500, 'down'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('重试')
    mocks.getPublicAgreement.mockClear()
    mocks.getPublicAgreement.mockResolvedValue(doc())
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(mocks.getPublicAgreement).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('用户服务协议')
    wrapper.unmount()
  })

  it('无 docKey 参数 → 空态，不发起请求', async () => {
    mocks.route.params = {}
    const wrapper = await mountPage()
    expect(mocks.getPublicAgreement).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
