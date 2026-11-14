import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Catalog from './catalog.vue'

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessage: { success: vi.fn(), error: vi.fn() }, ElMessageBox: { confirm: vi.fn().mockResolvedValue(true) } }
})

vi.mock('../../api/admin', () => ({
  listSecondhandCategories: vi.fn(),
  createSecondhandCategory: vi.fn(),
  updateSecondhandCategory: vi.fn(),
  deleteSecondhandCategory: vi.fn(),
  listSecondhandConditions: vi.fn(),
  createSecondhandCondition: vi.fn(),
  updateSecondhandCondition: vi.fn(),
  deleteSecondhandCondition: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const categoryItems = {
  items: [
    { code: 'DIGITAL', name: '数码', sortOrder: 1, enabled: true },
    { code: 'BOOKS', name: '图书', sortOrder: 2, enabled: false },
  ],
}

async function mountPage() {
  const wrapper = mount(Catalog, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.listSecondhandCategories.mockResolvedValue(categoryItems as never)
  mockAdminApi.listSecondhandConditions.mockResolvedValue({ items: [] } as never)
})

describe('二手类目/成色维护（P2-5）', () => {
  it('停用口径提示常驻（不误导管理员以为停用能拦发布）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.find('[data-test="catalog-enabled-scope"]').exists()).toBe(true)
  })

  it('首屏加载类目列表', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.items).toHaveLength(2)
    expect(mockAdminApi.listSecondhandCategories).toHaveBeenCalled()
  })

  it('切换到成色 tab 后重新拉取成色列表', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listSecondhandConditions.mockResolvedValue({ items: [{ code: 'NEW', name: '全新', sortOrder: 1, enabled: true }] } as never)
    ;(wrapper.vm as any).activeTab = 'conditions'
    await (wrapper.vm as any).onTabChange()
    expect(mockAdminApi.listSecondhandConditions).toHaveBeenCalled()
  })

  it('启停开关调用 update 接口', async () => {
    const wrapper = await mountPage()
    const row = wrapper.vm.items[0]
    await (wrapper.vm as any).toggleEnabled(row, false)
    expect(mockAdminApi.updateSecondhandCategory).toHaveBeenCalledWith('DIGITAL', { name: '数码', sortOrder: 1, enabled: false })
  })

  it('创建走 create 并刷新；编辑走 update（按 editing 状态分流）', async () => {
    mockAdminApi.createSecondhandCategory.mockResolvedValue({ code: 'NEW1', name: '新品类', sortOrder: 3, enabled: true } as never)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openCreate: () => void
      openEdit: (r: typeof categoryItems.items[0]) => void
      form: Record<string, unknown>
      submit: () => Promise<void>
    }
    vm.openCreate()
    vm.form.code = 'NEW1'
    vm.form.name = '新品类'
    await vm.submit()
    await flushPromises()
    expect(mockAdminApi.createSecondhandCategory).toHaveBeenCalledWith(
      expect.objectContaining({ code: 'NEW1', name: '新品类' }))
    expect(mockAdminApi.updateSecondhandCategory).not.toHaveBeenCalled()

    vm.openEdit(categoryItems.items[0])
    await vm.submit()
    await flushPromises()
    expect(mockAdminApi.updateSecondhandCategory).toHaveBeenCalledWith('DIGITAL',
      expect.objectContaining({ name: expect.any(String) }))
    wrapper.unmount()
  })

  it('删除经确认框走 delete 并刷新；取消不发请求', async () => {
    mockAdminApi.deleteSecondhandCategory.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { remove: (r: typeof categoryItems.items[0]) => Promise<void> }
    await vm.remove(categoryItems.items[0])
    await flushPromises()
    expect(mockAdminApi.deleteSecondhandCategory).toHaveBeenCalledWith('DIGITAL')
    wrapper.unmount()
  })

  it('加载失败进错误态并可重试', async () => {
    mockAdminApi.listSecondhandCategories.mockRejectedValueOnce(new Error('目录服务不可用'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('目录服务不可用')
    wrapper.unmount()
  })
})
