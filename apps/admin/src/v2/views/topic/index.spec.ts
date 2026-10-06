/**
 * 管理端话题管理页用例：挂载即拉列表、创建走幂等回执（created 两种文案）、失败报错不打断页面。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { adminApi, elMessage } = vi.hoisted(() => ({
  adminApi: {
    listAdminTopics: vi.fn(),
    createAdminTopic: vi.fn(),
  },
  elMessage: { success: vi.fn(), error: vi.fn() },
}))

vi.mock('@/v2/api/admin', () => adminApi)
vi.mock('element-plus', () => ({ ElMessage: elMessage }))
vi.mock('../shared/errors', () => ({ describeActionFailure: (cause: unknown) => `失败:${String(cause)}` }))

async function mountPage(): Promise<ReturnType<typeof mount>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  adminApi.listAdminTopics.mockResolvedValue({
    items: [{ id: 't-1', name: '校园树洞', contentCount: 5 }],
    nextCursor: null,
    hasMore: false,
  })
})

describe('v2 管理端话题管理页', () => {
  it('挂载即拉列表并填充行数据（el-table 异步渲染，断言走组件态）', async () => {
    const wrapper = await mountPage()
    expect(adminApi.listAdminTopics).toHaveBeenCalledWith({ limit: 100 })
    const vm = wrapper.vm as unknown as { items: Array<{ id: string; name: string; contentCount: number }> }
    expect(vm.items).toEqual([{ id: 't-1', name: '校园树洞', contentCount: 5 }])
    wrapper.unmount()
  })

  it('创建：回执 created=true 提示已创建并刷新列表', async () => {
    adminApi.createAdminTopic.mockResolvedValue({
      topic: { id: 't-2', name: '考研互助', contentCount: 0 },
      created: true,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      name: string
      submit: () => Promise<void>
    }
    vm.name = '考研互助'
    await vm.submit()
    await flushPromises()
    expect(adminApi.createAdminTopic).toHaveBeenCalledWith('考研互助')
    expect(elMessage.success).toHaveBeenCalledWith('已创建「考研互助」')
    // 创建后刷新列表（第二次调用）
    expect(adminApi.listAdminTopics.mock.calls.length).toBeGreaterThanOrEqual(2)
    wrapper.unmount()
  })

  it('幂等重放：created=false 提示已存在（非错误）', async () => {
    adminApi.createAdminTopic.mockResolvedValue({
      topic: { id: 't-1', name: '校园树洞', contentCount: 5 },
      created: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { name: string; submit: () => Promise<void> }
    vm.name = '校园树洞'
    await vm.submit()
    await flushPromises()
    expect(elMessage.success).toHaveBeenCalledWith('「校园树洞」已存在（幂等）')
    expect(elMessage.error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('创建失败：报错文案且不清空输入', async () => {
    adminApi.createAdminTopic.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { name: string; submit: () => Promise<void>; creating: boolean }
    vm.name = '会失败的'
    await vm.submit()
    await flushPromises()
    expect(elMessage.error).toHaveBeenCalledWith('失败:Error: boom')
    expect(vm.name).toBe('会失败的')
    wrapper.unmount()
  })
})
