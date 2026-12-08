/**
 * 运营推送管理页（V126）最小挂载钉子（审计 batch 8 F14）：
 *  - 发送在途时预览按钮必须禁用（:disabled="sending"——迟到的 dry-run 不该再点得动）；
 *  - 发送开始后仍未返回的 dry-run 结果必须作废（代次守卫），不得把刚清掉的预览条再顶回来。
 * 历史列表与创建编排此前无 spec，这里只钉 F14 引入的行为，不扩全量覆盖。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type PushTaskView = Schemas['AdminPushTaskView']

const mockPushApi = {
  listPushTasks: vi.fn(),
  createPushTask: vi.fn(),
}
vi.mock('../../api/pushTasks', () => mockPushApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockConfirm = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: mockConfirm },
}))

function task(overrides: Partial<PushTaskView> = {}): PushTaskView {
  return {
    id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    title: '开学活动推送',
    targetType: 'ALL',
    targetScope: '',
    pushState: 'DONE',
    totalTargets: 120,
    deliveredCount: 100,
    skippedCount: 18,
    failedCount: 2,
    failureReason: '',
    ...overrides,
  } as PushTaskView
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

function findButtonByText(wrapper: ReturnType<typeof mount>, text: string) {
  return wrapper.findAll('button').find((button) => button.text() === text)
}

beforeEach(() => {
  vi.resetAllMocks()
  mockPushApi.listPushTasks.mockResolvedValue({ items: [task()] })
  mockConfirm.mockResolvedValue('confirm')
})

describe('运营推送管理页（V126）', () => {
  it('发送在途：预览按钮禁用；发送完成后恢复', async () => {
    let resolveSend: (value: PushTaskView) => void = () => undefined
    mockPushApi.createPushTask.mockImplementation((request: { dryRun: boolean }) =>
      request.dryRun
        ? Promise.resolve(task({ totalTargets: 7 }))
        : new Promise<PushTaskView>((resolve) => { resolveSend = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      form: { title: string; body: string }
      sending: boolean
      onSend: () => Promise<void>
    }
    vm.form.title = '开学活动'
    vm.form.body = '正文'
    const pending = vm.onSend()
    await flushPromises()
    expect(vm.sending).toBe(true)
    const previewButton = findButtonByText(wrapper, '预览')
    expect(previewButton, '预览按钮必须渲染').toBeDefined()
    expect(previewButton?.attributes('disabled'), '发送在途时预览按钮必须带 disabled').toBeDefined()

    resolveSend(task())
    await pending
    await flushPromises()
    expect(vm.sending).toBe(false)
    expect(findButtonByText(wrapper, '预览')?.attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })

  it('发送开始后仍在途的 dry-run 结果作废：预览条不得回填，previewing 正常复位', async () => {
    let resolvePreview: (value: PushTaskView) => void = () => undefined
    mockPushApi.createPushTask.mockImplementation((request: { dryRun: boolean }) =>
      request.dryRun
        ? new Promise<PushTaskView>((resolve) => { resolvePreview = resolve })
        : Promise.resolve(task()))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      form: { title: string; body: string }
      preview: { estimated: number; failed: boolean; message: string } | null
      previewing: boolean
      sending: boolean
      onPreview: () => Promise<void>
      onSend: () => Promise<void>
    }
    vm.form.title = '开学活动'
    vm.form.body = '正文'
    const pendingPreview = vm.onPreview()
    await flushPromises()
    expect(vm.previewing).toBe(true)
    expect(vm.preview).toBeNull()

    // 预览未回来就发送（mock 即时完成）：发送清空表单与预览
    const pendingSend = vm.onSend()
    await flushPromises()
    expect(vm.sending).toBe(false)
    expect(vm.preview).toBeNull()

    // 迟到的 dry-run 现在 resolve：代次守卫必须丢弃它
    resolvePreview(task({ totalTargets: 42 }))
    await pendingPreview
    await pendingSend
    await flushPromises()
    expect(vm.preview, '发送开始后的迟到预览必须被丢弃，不得回填').toBeNull()
    expect(vm.previewing, '迟到的请求结束后 loading 必须复位').toBe(false)
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('按校区推送：非正整数的校区 ID 不静默丢弃，校验拦下并回告非法项数', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      form: { title: string; body: string; targetType: string }
      schoolIdsText: string
      validate: () => boolean
    }
    vm.form.title = '开学活动'
    vm.form.body = '正文'
    vm.form.targetType = 'SCHOOLS'
    vm.schoolIdsText = 'abc, 2'
    expect(vm.validate()).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('不是正整数'))
    wrapper.unmount()
  })
})
