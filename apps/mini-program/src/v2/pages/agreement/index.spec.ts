/**
 * V109 协议/政策文档展示页用例（2026-10-28 覆盖率攻坚）：
 *  - 200 → rich-text 渲染标题/版本/更新时间；导航栏标题回写；
 *  - 404 → 未发布空态（不泄漏草稿存在）；
 *  - 其他错误 → 错误态 + 重试按钮；
 *  - 无 docKey 路由参数 → 已发布规则目录。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const mocks = vi.hoisted(() => ({
  route: { params: {} as Record<string, string> },
  getPublicAgreement: vi.fn(),
  listPublicAgreements: vi.fn(),
  navigateTo: vi.fn(() => Promise.resolve()),
  setNavigationBarTitle: vi.fn(() => Promise.resolve()),
}))

vi.mock('@tarojs/taro', () => ({
  useRouter: () => mocks.route,
  default: { setNavigationBarTitle: mocks.setNavigationBarTitle, navigateTo: mocks.navigateTo },
}))

vi.mock('../../services/api/campus', () => ({
  getPublicAgreement: (...args: unknown[]) =>
    (mocks.getPublicAgreement as (...a: unknown[]) => unknown)(...args),
  listPublicAgreements: (...args: unknown[]) =>
    (mocks.listPublicAgreements as (...a: unknown[]) => unknown)(...args),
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
    expect(mocks.getPublicAgreement).toHaveBeenCalledWith('USER_AGREEMENT', { skipCache: true })
    wrapper.unmount()
  })

  it('404 → 未发布空态，不回写导航栏', async () => {
    mocks.getPublicAgreement.mockRejectedValue(apiError(404, 'not found'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('该协议暂未发布')
    expect(mocks.setNavigationBarTitle).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('旧链接显示下线提示并通过稳定键进入仍公开的替代协议', async () => {
    mocks.getPublicAgreement.mockRejectedValue(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 1, httpStatus: 404, message: 'withdrawn',
      traceId: 't', retryable: false, envelope: true,
      details: { agreementWithdrawn: true, replacementDocKey: 'TRADING_RULES', replacementTitle: '新版交易规则' },
    }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('该规则已下线')
    expect(wrapper.text()).toContain('新版交易规则')
    await wrapper.find('[data-testid="agreement-replacement"]').trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/agreement/index?docKey=TRADING_RULES' })
    wrapper.unmount()
  })

  it('没有仍公开的替代规则时，旧链接可返回规则目录', async () => {
    mocks.getPublicAgreement.mockRejectedValue(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 1, httpStatus: 404, message: 'withdrawn',
      traceId: 't', retryable: false, envelope: true, details: { agreementWithdrawn: true },
    }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('该规则已下线')
    expect(wrapper.find('[data-testid="agreement-replacement"]').exists()).toBe(false)
    await wrapper.find('[data-testid="agreement-directory"]').trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/agreement/index' })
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

  it('无 docKey 参数 → 列出已发布规则并可进入正文', async () => {
    mocks.route.params = {}
    mocks.listPublicAgreements.mockResolvedValue({ items: [
      { docKey: 'TRADING_RULES', title: '二手交易规则', version: 'v1', updatedAt: '2026-10-01T00:00:00Z' },
    ], hasMore: false })
    const wrapper = await mountPage()
    expect(mocks.listPublicAgreements).toHaveBeenCalledTimes(1)
    expect(mocks.getPublicAgreement).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('二手交易规则')
    await wrapper.find('[data-testid="agreement-list-item"]').trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/agreement/index?docKey=TRADING_RULES' })
    wrapper.unmount()
  })

  it('目录为空时显示空态，失败时可重试', async () => {
    mocks.route.params = {}
    mocks.listPublicAgreements.mockRejectedValueOnce(apiError(500, 'down'))
      .mockResolvedValueOnce({ items: [], hasMore: false })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('重试')
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(mocks.listPublicAgreements).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('暂无已发布的协议与规则')
    wrapper.unmount()
  })

  it('在目录中展示置顶规则的分类、摘要与生效日期', async () => {
    mocks.route.params = {}
    mocks.listPublicAgreements.mockResolvedValue({ items: [
      { docKey: 'TRADING_RULES', title: '教材交易规则', version: 'v2', updatedAt: '2026-10-01T00:00:00Z',
        directory: { summary: '请核对版次与附带材料', category: '校园交易', displayOrder: 3, pinned: true, listed: true } },
    ], hasMore: false })
    const wrapper = await mountPage()
    const row = wrapper.find('[data-testid="agreement-list-item"]')
    expect(row.text()).toContain('校园交易')
    expect(row.text()).toContain('请核对版次与附带材料')
    expect(row.text()).toContain('置顶')
    expect(row.text()).toContain('2026')
    wrapper.unmount()
  })

  it('公开目录按游标续页，加载失败可重试且不丢失已加载行', async () => {
    mocks.route.params = { category: '收费与退款' }
    mocks.listPublicAgreements.mockResolvedValueOnce({ items: [
      { docKey: 'ARTICLE_A', title: '规则 A', version: 'v1', updatedAt: '2026-10-01T00:00:00Z' },
    ], nextCursor: 'ARTICLE_A', hasMore: true }).mockRejectedValueOnce(apiError(500, 'down'))
      .mockResolvedValueOnce({ items: [
        { docKey: 'ARTICLE_B', title: '规则 B', version: 'v1', updatedAt: '2026-10-02T00:00:00Z' },
      ], hasMore: false })
    const wrapper = await mountPage()
    await wrapper.find('[data-testid="agreement-load-more"]').trigger('tap')
    expect(wrapper.text()).toContain('规则 A')
    expect(wrapper.text()).not.toContain('规则 B')
    await wrapper.find('[data-testid="agreement-load-more"]').trigger('tap')
    await flushPromises()
    expect(mocks.listPublicAgreements).toHaveBeenNthCalledWith(1, undefined, '收费与退款')
    expect(mocks.listPublicAgreements).toHaveBeenNthCalledWith(2, 'ARTICLE_A', '收费与退款')
    expect(mocks.listPublicAgreements).toHaveBeenNthCalledWith(3, 'ARTICLE_A', '收费与退款')
    expect(wrapper.text()).toContain('规则 B')
    wrapper.unmount()
  })
})
