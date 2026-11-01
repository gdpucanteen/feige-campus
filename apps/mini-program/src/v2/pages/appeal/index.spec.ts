/**
 * 账号封禁申诉页（M2）：公开页、学校来自公开目录、回执只显示工单号，不编造账号存在性。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, campusApi } = vi.hoisted(() => ({
  taro: {
    useRouter: vi.fn(() => ({ params: {} })),
    navigateTo: vi.fn(() => Promise.resolve({})),
    reLaunch: vi.fn(() => Promise.resolve({})),
    navigateBack: vi.fn(() => Promise.resolve({})),
  },
  campusApi: {
    listPublicCampuses: vi.fn(),
    submitAccountAppeal: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/campus', () => campusApi)

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

type AppealVm = {
  campusState: string
  campusError: string
  campuses: Array<{ tenantId: string; name: string }>
  campusIndex: number
  campusNames: string[]
  identifier: string
  detail: string
  canSubmit: boolean
  submitting: boolean
  submitError: string
  receipt: { ticketId: string; state: string; createdAt: string } | null
  onCampusChange: (event: { detail: { value: string | number } }) => void
  submit: () => Promise<void>
  backToLogin: () => void
}

describe('账号申诉页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    taro.useRouter.mockReturnValue({ params: { identifier: '13800001111' } })
    campusApi.listPublicCampuses.mockResolvedValue({
      items: [
        { tenantId: '101', name: '飞哥大学' },
        { tenantId: '202', name: '另一所大学' },
      ],
    })
    campusApi.submitAccountAppeal.mockResolvedValue({
      ticketId: 'ticket-1', state: 'OPEN', createdAt: '2026-10-31T08:00:00Z',
    })
  })

  it('加载公开学校目录并预填登录标识；标识不合法则不预填', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AppealVm
    expect(campusApi.listPublicCampuses).toHaveBeenCalledTimes(1)
    expect(vm.campusState).toBe('success')
    expect(vm.campusNames).toContain('飞哥大学')
    expect(vm.identifier).toBe('13800001111')
    wrapper.unmount()

    taro.useRouter.mockReturnValue({ params: { identifier: 'bad id!' } })
    const second = await mountPage()
    expect((second.vm as unknown as AppealVm).identifier).toBe('')
    second.unmount()
  })

  it('说明不足 10 字不可提交；合法提交携带 homeSchoolId/identifier/detail 并展示工单号', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AppealVm
    vm.detail = '太短'
    expect(vm.canSubmit).toBe(false)
    await vm.submit()
    expect(campusApi.submitAccountAppeal).not.toHaveBeenCalled()

    vm.campusIndex = 1
    vm.detail = '账号被误封，请平台复核处理'
    expect(vm.canSubmit).toBe(true)
    await vm.submit()
    await flushPromises()
    expect(campusApi.submitAccountAppeal).toHaveBeenCalledWith({
      homeSchoolId: '202',
      identifier: '13800001111',
      detail: '账号被误封，请平台复核处理',
    })
    expect(vm.receipt?.ticketId).toBe('ticket-1')
    expect(wrapper.text()).toContain('ticket-1')
    expect(wrapper.text()).toContain('申诉已提交')
    wrapper.unmount()
  })

  it('提交失败如实显示错误；学校目录为空显示不可用与重试', async () => {
    campusApi.submitAccountAppeal.mockRejectedValueOnce(new Error('network down'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AppealVm
    vm.detail = '账号被误封，请平台复核处理'
    await vm.submit()
    await flushPromises()
    expect(vm.submitError).not.toBe('')
    expect(vm.receipt).toBeNull()
    wrapper.unmount()

    campusApi.listPublicCampuses.mockResolvedValueOnce({ items: [] })
    const empty = await mountPage()
    const emptyVm = empty.vm as unknown as AppealVm
    expect(emptyVm.campusState).toBe('empty')
    expect(emptyVm.campusError).not.toBe('')
    empty.unmount()
  })

  it('返回登录：reLaunch 到登录页；失败回退 navigateBack', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AppealVm
    vm.backToLogin()
    await flushPromises()
    expect(taro.reLaunch).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })

    taro.reLaunch.mockRejectedValueOnce(new Error('no page'))
    vm.backToLogin()
    await flushPromises()
    expect(taro.navigateBack).toHaveBeenCalled()
    wrapper.unmount()
  })
})
