/**
 * V2 意见反馈页用例：分类枚举选项渲染、必填校验（未选分类/空正文不发请求）、
 * 提交成功展示受理回执（id/state/时间）、"再提一条"重置、
 * 我的反馈列表回显管理员回复、服务端/网络错误如实展示、提交中防重复点击、字数计数与上限。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { formatDateTime } from '../shared/page-utils'

const { taro, campusApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showLoading: vi.fn(),
    hideLoading: vi.fn(),
    navigateTo: vi.fn(),
    useRouter: vi.fn(() => ({ params: {} })),
  },
  campusApi: {
    submitFeedback: vi.fn(),
    listFeedback: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/campus', () => campusApi)

function feedbackReceipt(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'fb-1',
    category: 'BUG',
    state: 'OPEN',
    createdAt: '2026-09-28T08:00:00Z',
    ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
  campusApi.listFeedback.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
})

describe('v2 意见反馈', () => {
  it('渲染五个分类选项（中文标签 + 枚举值）与字数计数', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { BODY_MAX: number; CATEGORY_OPTIONS: Array<{ value: string; label: string }>; canSubmit: boolean }
    expect(vm.CATEGORY_OPTIONS.map((option) => option.value)).toEqual(['BUG', 'SUGGESTION', 'ABUSE', 'PAYMENT', 'OTHER'])
    expect(wrapper.text()).toContain('功能异常')
    expect(wrapper.text()).toContain('建议反馈')
    expect(wrapper.text()).toContain('违规举报')
    expect(wrapper.text()).toContain('支付问题')
    expect(wrapper.text()).toContain('其他')
    expect(wrapper.text()).toContain('0/4000')
    expect(vm.BODY_MAX).toBe(4000)
    // 契约事实：subject 非空值服务端 400，页面不提供主题输入
    expect(wrapper.text()).not.toContain('主题')
    wrapper.unmount()
  })

  it('必填校验：未选分类或正文为空时 canSubmit=false，submit 不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { category: string | null; body: string; canSubmit: boolean; submit: () => Promise<void> }
    expect(vm.canSubmit).toBe(false)

    await vm.submit()
    expect(campusApi.submitFeedback).not.toHaveBeenCalled()

    vm.category = 'BUG'
    vm.body = '   '
    expect(vm.canSubmit).toBe(false)
    await vm.submit()
    expect(campusApi.submitFeedback).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('提交期间 showLoading(mask) 且 finally hideLoading 兜底（提交反馈统一通道）', async () => {
    campusApi.submitFeedback.mockRejectedValueOnce(new Error('提交失败'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { category: string | null; body: string; submit: () => Promise<void> }
    vm.category = 'BUG'
    vm.body = '占位内容'
    await vm.submit()
    await flushPromises()
    // 失败路径同样走 finally 收口：showLoading(mask) 开启 → hideLoading 兜底
    expect(taro.showLoading).toHaveBeenCalledTimes(1)
    expect(taro.showLoading).toHaveBeenCalledWith({ title: '', mask: true })
    expect(taro.hideLoading).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('提交成功：submitFeedback({category, body}) 收到回执并展示 id/状态/时间；如实告知进度不可查询', async () => {
    campusApi.submitFeedback.mockResolvedValueOnce(feedbackReceipt())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { category: string | null; body: string; receipt: unknown; submit: () => Promise<void>; stateLabel: (state: string) => string }
    vm.category = 'BUG'
    vm.body = '  打开收藏夹闪退  '
    await vm.submit()
    expect(campusApi.submitFeedback).toHaveBeenCalledWith({ category: 'BUG', body: '打开收藏夹闪退' })
    expect(vm.receipt).not.toBeNull()
    expect(wrapper.text()).toContain('反馈已提交')
    expect(wrapper.text()).toContain('fb-1')
    expect(wrapper.text()).toContain('已受理')
    expect(wrapper.text()).toContain(formatDateTime('2026-09-28T08:00:00Z'))
    expect(wrapper.text()).toContain('可以在下方')
    expect(vm.stateLabel('CLOSED')).toBe('已结单')
    wrapper.unmount()
  })

  it('我的反馈：渲染管理员回复与状态（GET /api/v2/feedback）', async () => {
    campusApi.listFeedback.mockResolvedValueOnce({
      items: [{
        id: 'fb-2', category: 'BUG', content: '页面白屏', state: 'CLOSED',
        reply: '已修复，请更新到最新版本', createdAt: '2026-09-28T08:00:00Z',
        repliedAt: '2026-09-29T08:00:00Z',
      }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    expect(campusApi.listFeedback).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.text()).toContain('我的反馈')
    expect(wrapper.text()).toContain('页面白屏')
    expect(wrapper.text()).toContain('已修复，请更新到最新版本')
    expect(wrapper.text()).toContain('客服回复')
    wrapper.unmount()
  })

  it('"再提一条"：resetForm 清空分类/正文/回执，回到表单', async () => {
    campusApi.submitFeedback.mockResolvedValueOnce(feedbackReceipt())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { category: string | null; body: string; receipt: unknown; submit: () => Promise<void>; resetForm: () => void }
    vm.category = 'SUGGESTION'
    vm.body = '希望增加夜间模式'
    await vm.submit()
    expect(vm.receipt).not.toBeNull()

    vm.resetForm()
    await flushPromises()
    expect(vm.category).toBeNull()
    expect(vm.body).toBe('')
    expect(vm.receipt).toBeNull()
    expect(wrapper.text()).toContain('提交反馈')
    wrapper.unmount()
  })

  it('服务端/网络错误：如实展示错误文案，按钮恢复可提交', async () => {
    campusApi.submitFeedback.mockRejectedValueOnce(new V2ApiError({
      code: 'FEEDBACK_UNAVAILABLE', number: 10_503, httpStatus: 503,
      message: '反馈服务暂不可用', traceId: 't', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { category: string | null; body: string; submitError: string; submitting: boolean; submit: () => Promise<void> }
    vm.category = 'PAYMENT'
    vm.body = '支付失败'
    await vm.submit()
    expect(vm.submitError).toBe('反馈服务暂不可用')
    expect(vm.submitting).toBe(false)
    expect(wrapper.text()).toContain('反馈服务暂不可用')

    // 非契约信封（网关层异常）→ 保守兜底文案
    campusApi.submitFeedback.mockRejectedValueOnce(new Error('boom'))
    await vm.submit()
    expect(vm.submitError).toBe('反馈提交失败')
    wrapper.unmount()
  })

  it('帮助中心深链预填：合法 category 与 body 进表单；非法 category 被忽略', async () => {
    taro.useRouter.mockReturnValue({ params: { category: 'PAYMENT', body: '关于「退款多久能到账？」' } })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { category: string | null; body: string }
    expect(vm.category).toBe('PAYMENT')
    expect(vm.body).toContain('退款多久能到账')
    wrapper.unmount()

    taro.useRouter.mockReturnValue({ params: { category: 'NOT_A_CATEGORY', body: 'x' } })
    const second = await mountPage()
    const secondVm = second.vm as unknown as { category: string | null }
    expect(secondVm.category).toBeNull()
    second.unmount()
  })

  it('提交中防重复：第一次提交未返回前再次 submit 不发第二个请求', async () => {
    let resolveFirst: (value: unknown) => void = () => undefined
    campusApi.submitFeedback.mockImplementationOnce(() => new Promise((resolve) => { resolveFirst = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { category: string | null; body: string; submitting: boolean; submit: () => Promise<void> }
    vm.category = 'OTHER'
    vm.body = '其他问题'

    const first = vm.submit()
    await flushPromises()
    expect(vm.submitting).toBe(true)

    await vm.submit()
    expect(campusApi.submitFeedback).toHaveBeenCalledTimes(1)

    resolveFirst(feedbackReceipt())
    await first
    expect(vm.submitting).toBe(false)
    wrapper.unmount()
  })
})
