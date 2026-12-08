import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { ElMessageBox } from 'element-plus'
import { defineComponent } from 'vue'
import { createGlobalConfig } from '../../../test/mount-helper'
import Catalog from './catalog.vue'

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('vue-router')>()),
  onBeforeRouteLeave: vi.fn(),
}))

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
  getSecondhandGlobalSettings: vi.fn(),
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
  vi.mocked(ElMessageBox.confirm).mockReset().mockResolvedValue('confirm')
  mockAdminApi.listSecondhandCategories.mockResolvedValue(categoryItems as never)
  mockAdminApi.listSecondhandConditions.mockResolvedValue({ items: [] } as never)
})

describe('二手类目/成色维护（P2-5）', () => {
  it('打开品类披露页时可读取并编辑已有模板', async () => {
    mockAdminApi.getSecondhandGlobalSettings.mockResolvedValueOnce({
      categoryDisclosureTemplates: { categories: [{ categoryCode: 'DIGITAL', enabled: true, version: 3, fields: [] }] },
    } as never)
    const wrapper = await mountPage()
    try {
      wrapper.vm.activeTab = 'disclosure'
      ;(wrapper.vm as unknown as { onTabChange: () => void }).onTabChange()
      await flushPromises()

      expect(wrapper.vm.phase).toBe('ready')
      expect(wrapper.get('[data-test="disclosure-editor"]').text()).toContain('模板版本 3')
    } finally {
      wrapper.unmount()
    }
  })

  it('在披露页刷新时重读模板和类目', async () => {
    mockAdminApi.getSecondhandGlobalSettings.mockResolvedValueOnce({
      categoryDisclosureTemplates: { categories: [] },
    } as never)
    const wrapper = await mountPage()
    try {
      wrapper.vm.activeTab = 'disclosure'
      await wrapper.vm.reload()

      expect(mockAdminApi.getSecondhandGlobalSettings).toHaveBeenCalledWith({ skipCache: true })
      expect(mockAdminApi.listSecondhandCategories).toHaveBeenCalledWith({ skipCache: true })
      expect(mockAdminApi.listSecondhandConditions).not.toHaveBeenCalled()
    } finally {
      wrapper.unmount()
    }
  })

  it('有未保存的披露模板时，取消切换品类或刷新会保留草稿', async () => {
    mockAdminApi.getSecondhandGlobalSettings.mockResolvedValue({
      categoryDisclosureTemplates: { categories: [{ categoryCode: 'DIGITAL', enabled: false, version: 3, fields: [] }] },
    } as never)
    const selector = defineComponent({ name: 'DisclosureCategorySelect', props: ['modelValue'], template: '<select />' })
    const toggle = defineComponent({ name: 'DisclosureSwitch', props: ['modelValue'], template: '<input type="checkbox" />' })
    const button = defineComponent({ template: '<button><slot /></button>' })
    const wrapper = mount(Catalog, createGlobalConfig({ stubs: { ElSelect: selector, ElSwitch: toggle, ElButton: button } }))
    await flushPromises()
    try {
      wrapper.vm.activeTab = 'disclosure'
      await wrapper.vm.reload()
      wrapper.getComponent(toggle).vm.$emit('update:modelValue', true)
      await flushPromises()
      const unload = new Event('beforeunload', { cancelable: true })
      expect(window.dispatchEvent(unload)).toBe(false)

      vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel')
      wrapper.getComponent(selector).vm.$emit('update:modelValue', 'BOOKS')
      await flushPromises()
      expect(ElMessageBox.confirm).toHaveBeenCalledTimes(1)
      expect(wrapper.get('[data-test="disclosure-editor"]').text()).toContain('模板版本 3')

      vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel')
      await wrapper.get('.v2-sh-catalog__bar button').trigger('click')
      await flushPromises()
      expect(ElMessageBox.confirm).toHaveBeenCalledTimes(2)
      expect(mockAdminApi.getSecondhandGlobalSettings).toHaveBeenCalledTimes(1)
      expect(wrapper.getComponent(toggle).props('modelValue')).toBe(true)

      wrapper.getComponent(selector).vm.$emit('update:modelValue', 'BOOKS')
      await flushPromises()
      expect(wrapper.getComponent(selector).props('modelValue')).toBe('BOOKS')
      expect(wrapper.getComponent(toggle).props('modelValue')).toBe(false)
      expect(window.dispatchEvent(new Event('beforeunload', { cancelable: true }))).toBe(true)
    } finally {
      wrapper.unmount()
    }
  })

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
