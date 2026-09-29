/**
 * 低代码编辑器视图交互测试（阶段三）。
 * 钉住最小闭环：模板新建 → 页面树渲染 → 组件面板插入 → 草稿保存（复用 PageDraft API，校验错误阻断保存）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const mockCreatePageDraft = vi.fn()
vi.mock('../../api/admin', () => ({ createPageDraft: (...args: unknown[]) => mockCreatePageDraft(...args) }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

async function mountEditor() {
  const mod = await import('./index.vue')
  return mount(mod.default, createGlobalConfig())
}

beforeEach(() => {
  mockCreatePageDraft.mockReset()
  Object.values(mockElMessage).forEach((fn) => fn.mockReset())
})

describe('PageEditorV3', () => {
  it('未建页时展示固定模板选择，点击模板进入工作台', async () => {
    const wrapper = await mountEditor()
    expect(wrapper.find('[data-template="campus-home-v1"]').exists()).toBe(true)
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    expect(wrapper.find('.pe3__tree').exists()).toBe(true)
    expect(wrapper.text()).toContain('区域 · header-region')
    expect(wrapper.text()).toContain('home-banner')
    wrapper.unmount()
  })

  it('组件面板插入节点：默认骨架进树并触发必填校验错误', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="badge"]').trigger('click')
    expect(wrapper.find('[data-node-id="badge"]').exists()).toBe(true)
    expect(wrapper.find('.pe3__issue--error').exists()).toBe(true)
    wrapper.unmount()
  })

  it('保存草稿：无校验错误时调用 createPageDraft 并回写未脏状态', async () => {
    mockCreatePageDraft.mockResolvedValue({ pageId: 'p1', revision: 3, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mockCreatePageDraft).toHaveBeenCalledTimes(1)
    const body = mockCreatePageDraft.mock.calls[0][0] as { slug: string; name: string; schema: string }
    expect(body.slug).toBe('home')
    expect(body.name).toBe('校园首页')
    expect(JSON.parse(body.schema).schemaVersion).toBe('3.0')
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('存在校验错误时保存被阻断（失败可见，不发请求）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="badge"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mockCreatePageDraft).not.toHaveBeenCalled()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('校验错误'))
    wrapper.unmount()
  })

  it('保存 409（页面标识重复）显式提示', async () => {
    mockCreatePageDraft.mockRejectedValue({ status: 409 })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('409'))
    wrapper.unmount()
  })
})
