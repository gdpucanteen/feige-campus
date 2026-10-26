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
})
