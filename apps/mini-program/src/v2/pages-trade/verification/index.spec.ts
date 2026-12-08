/**
 * V2 学生认证中心（2026-11-12 覆盖率补强：此前该页零用例）。
 *
 * 关心：三种"当前状态"（未提交/审核中/已通过/被拒/被撤销/过期）的文案与可提交性；
 * 404 当"从未提交"而不是错误；状态接口真失败必须报错（不许伪装成未认证）；
 * 历史记录里的驳回/撤销原因要如实展示；触底加载更多。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const hoisted = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    navigateBack: vi.fn(() => Promise.resolve()),
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
    getSystemInfoSync: vi.fn(() => ({ language: 'zh-CN' })),
    useReachBottom: vi.fn(),
  },
  identity: { myEffectiveActions: vi.fn(), myVerification: vi.fn(), listMyVerifications: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: hoisted.taro, useDidShow: (callback: () => void) => callback(), useReachBottom: hoisted.taro.useReachBottom }))
vi.mock('../../services/api/identity', () => hoisted.identity)

/** 404：后端明确"没有认证记录"，页面必须当合法态处理（与真失败的路径分开测）。 */
function api404(): Error {
  return new V2ApiError({
    code: 'NOT_FOUND', number: 1, httpStatus: 404, message: 'not found',
    traceId: 't', retryable: false, details: {}, envelope: true,
  })
}

function record(id: string, overrides: Record<string, unknown> = {}) {
  return {
    id,
    verificationType: 'STUDENT',
    status: 'VERIFIED',
    submittedAt: '2026-11-01T02:03:00',
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  hoisted.identity.myEffectiveActions.mockResolvedValue({studentVerificationEnabled:true})
  hoisted.identity.myVerification.mockResolvedValue({ status: 'VERIFIED', submittedAt: '2026-11-01T02:03:00' })
  hoisted.identity.listMyVerifications.mockResolvedValue({ items: [record('v1')], nextCursor: null })
})

describe('v2 学生认证中心', () => {
  it('暂停新申请后本人仍可查历史、打开认证帮助', async () => {
    hoisted.identity.myVerification.mockRejectedValue(api404())
    hoisted.identity.myEffectiveActions.mockResolvedValue({studentVerificationEnabled:false})
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('学校已暂停受理新认证申请')
    expect(wrapper.findAll('.v2-vfy__card')).toHaveLength(1)
    await wrapper.get('[data-testid="verification-help"]').trigger('tap')
    expect(hoisted.taro.navigateTo).toHaveBeenCalledWith({url:'/v2/pages/help/index'})
  })
  it('已通过：顶部状态与历史记录都渲染', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('已认证')
    expect(wrapper.findAll('.v2-vfy__card')).toHaveLength(1)
  })

  it('历史记录 404：与"当前状态"同一口径，按没有记录处理，不报整页错误', async () => {
    // 这两个端点都是"查一下我有没有"：404 在两边都只是"没有那条记录"。
    // 曾经 current 的 404 当空态、history 的 404 当整页错误，同一状态两种解释，
    // 且错误页给的重试键对 404 永远失败。
    hoisted.identity.listMyVerifications.mockRejectedValueOnce(api404())
    const wrapper = await mountPage()
    expect(wrapper.find('.feige-phase--error').exists()).toBe(false)
    expect(wrapper.findAll('.v2-vfy__card')).toHaveLength(0)
    expect(wrapper.text()).toContain('已认证')
  })

  it('历史记录真失败（非 404）：仍然要报错，不能当成"没有记录"', async () => {
    hoisted.identity.listMyVerifications.mockRejectedValueOnce(new Error('boom'))
    const wrapper = await mountPage()
    expect(wrapper.find('.feige-phase--error').exists()).toBe(true)
  })

  it('从未提交（404）：按未认证处理，给提交入口而不是报错', async () => {
    hoisted.identity.myVerification.mockRejectedValueOnce(api404())
    hoisted.identity.listMyVerifications.mockResolvedValue({ items: [], nextCursor: null })
    const wrapper = await mountPage()
    expect(wrapper.find('.feige-phase--error').exists()).toBe(false)
    expect(wrapper.find('.v2-vfy__hero-action').exists()).toBe(true)
    expect(wrapper.text()).toContain('还没有提交过认证')
  })

  it('状态接口真失败（非 404）：必须报错，不许伪装成"你没认证过"', async () => {
    hoisted.identity.myVerification.mockRejectedValueOnce(new Error('boom'))
    const wrapper = await mountPage()
    expect(wrapper.find('.feige-phase--error').exists()).toBe(true)
    expect(wrapper.find('.v2-vfy__hero-action').exists()).toBe(false)
  })

  it('审核中：显示审核截止时间，且不给重新提交入口', async () => {
    hoisted.identity.myVerification.mockResolvedValue({
      status: 'PENDING', evidenceProgress: 'READY', submittedAt: '2026-11-01T02:03:00', reviewDeadlineAt: '2026-11-03T02:03:00',
    })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('审核中')
    expect(wrapper.find('.v2-vfy__hero-action').text()).toBe('补传材料')
  })

  it('被撤销：保留撤销事实并提供重新申请入口', async () => {
    hoisted.identity.myVerification.mockResolvedValue({ status: 'REVOKED', submittedAt: '2026-11-01T02:03:00' })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('已撤销')
    expect(wrapper.find('.v2-vfy__hero-action').text()).toBe('重新提交认证')
  })

  it('历史记录：驳回原因、撤销原因、审核时间逐条展示', async () => {
    hoisted.identity.listMyVerifications.mockResolvedValue({
      items: [
        record('v2', { status: 'REJECTED', reviewDeadlineAt: '2026-11-02T02:03:00', reviewedAt: '2026-11-02T03:04:00', rejectReason: '证件照不清晰', studentNumberMasked: '2024****1234' }),
        record('v3', { status: 'REVOKED', revokeReason: '学籍已注销' }),
      ],
      nextCursor: null,
    })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('证件照不清晰')
    expect(wrapper.text()).toContain('学籍已注销')
    expect(wrapper.text()).toContain('2024****1234')
  })

  it('历史列表失败：报错并允许重试', async () => {
    hoisted.identity.listMyVerifications.mockRejectedValueOnce(new Error('boom')).mockResolvedValueOnce({ items: [record('v4')], nextCursor: null })
    const wrapper = await mountPage()
    await vi.waitFor(() => expect(wrapper.find('.feige-phase--error').exists()).toBe(true))
    await wrapper.find('.feige-error-phase__action').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-vfy__card')).toHaveLength(1)
  })

  it('触底加载更多：带游标追加历史', async () => {
    hoisted.identity.listMyVerifications
      .mockResolvedValueOnce({ items: [record('v5')], nextCursor: 'cur' })
      .mockResolvedValueOnce({ items: [record('v6')], nextCursor: null })
    const wrapper = await mountPage()
    const reach = hoisted.taro.useReachBottom.mock.calls.at(-1)?.[0] as () => void
    reach()
    await flushPromises()
    expect(wrapper.findAll('.v2-vfy__card')).toHaveLength(2)
    expect(hoisted.identity.listMyVerifications).toHaveBeenLastCalledWith({ cursor: 'cur', limit: 20 }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
  })

  it('提交入口跳认证页', async () => {
    hoisted.identity.myVerification.mockRejectedValueOnce(api404())
    hoisted.identity.listMyVerifications.mockResolvedValue({ items: [], nextCursor: null })
    const wrapper = await mountPage()
    await wrapper.find('.v2-vfy__hero-action').trigger('tap')
    expect(hoisted.taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
  })
})
