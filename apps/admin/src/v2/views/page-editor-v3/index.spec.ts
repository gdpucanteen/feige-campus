/**
 * 低代码编辑器视图交互测试（阶段三）。
 * 钉住最小闭环：模板新建 → 页面树渲染 → 组件面板插入 → 草稿保存/加载/乐观锁。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { instantiateTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'

const mocks = vi.hoisted(() => ({
  createPageDraft: vi.fn(),
  getPageDraft: vi.fn(),
  appendPageDraft: vi.fn(),
  releasePage: vi.fn(),
  route: { query: {} as Record<string, unknown> },
}))

vi.mock('../../api/admin', () => ({
  createPageDraft: (...args: unknown[]) => mocks.createPageDraft(...args),
  getPageDraft: (...args: unknown[]) => mocks.getPageDraft(...args),
  appendPageDraft: (...args: unknown[]) => mocks.appendPageDraft(...args),
  releasePage: (...args: unknown[]) => mocks.releasePage(...args),
}))

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

async function mountEditor() {
  const mod = await import('./index.vue')
  return mount(mod.default, createGlobalConfig())
}

beforeEach(() => {
  mocks.createPageDraft.mockReset()
  mocks.getPageDraft.mockReset()
  mocks.appendPageDraft.mockReset()
  mocks.releasePage.mockReset()
  mocks.route.query = {}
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

  it('组件面板插入节点：默认骨架进入树并触发必填校验错误', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="badge"]').trigger('click')
    expect(wrapper.find('[data-node-id="badge"]').exists()).toBe(true)
    expect(wrapper.find('.pe3__issue--error').exists()).toBe(true)
    wrapper.unmount()
  })

  it('保存草稿：无校验错误时调用 createPageDraft 并回写未脏状态', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    const body = mocks.createPageDraft.mock.calls[0][0] as { slug: string; name: string; schema: string }
    expect(body.slug).toBe('home')
    expect(body.name).toBe('校园首页')
    expect(JSON.parse(body.schema).schemaVersion).toBe('3.0')
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(wrapper.find('.pe3__dirty').exists()).toBe(false)
    wrapper.unmount()
  })

  it('第一次保存后再次保存使用 appendPageDraft，并携带服务端 version 乐观锁', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.appendPageDraft.mockResolvedValue({ pageId: 'p1', revision: 2, version: 4, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    await wrapper.find('[data-test="page-title"]').setValue('校园首页（二次编辑）')
    await wrapper.find('[data-test="page-title"]').trigger('change')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    expect(mocks.appendPageDraft).toHaveBeenCalledTimes(1)
    expect(mocks.appendPageDraft).toHaveBeenCalledWith('p1', {
      schema: expect.any(String),
      expectedVersion: 3,
    })
    expect(mockElMessage.success).toHaveBeenCalledTimes(2)
    expect(wrapper.find('.pe3__dirty').exists()).toBe(false)
    wrapper.unmount()
  })

  it('存在校验错误时保存被阻断（失败可见，不发请求）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="badge"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).not.toHaveBeenCalled()
    expect(mocks.appendPageDraft).not.toHaveBeenCalled()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('校验错误'))
    wrapper.unmount()
  })

  it('通过 pageId 加载服务器草稿，不被模板选择态覆盖', async () => {
    const schema = JSON.stringify(instantiateTemplate('campus-home-v1'))
    mocks.route.query = { pageId: 'p1' }
    mocks.getPageDraft.mockResolvedValue({
      pageId: 'p1',
      revision: 4,
      version: 7,
      state: 'DRAFT',
      schema,
    })

    const wrapper = await mountEditor()
    await flushPromises()

    expect(mocks.getPageDraft).toHaveBeenCalledWith('p1')
    expect(wrapper.find('.pe3__picker').exists()).toBe(false)
    expect(wrapper.find('[data-test="page-key"]').element).toHaveProperty('value', 'home')
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '校园首页')
    expect(wrapper.find('[data-test="save-draft"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('保存 409 冲突时显式提示，且保留本地修改和未保存标记', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.appendPageDraft.mockRejectedValue({ httpStatus: 409 })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    await wrapper.find('[data-test="page-title"]').setValue('本地未合并标题')
    await wrapper.find('[data-test="page-title"]').trigger('change')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.appendPageDraft).toHaveBeenCalledWith('p1', {
      schema: expect.any(String),
      expectedVersion: 3,
    })
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('409'))
    expect(wrapper.find('.pe3__dirty').exists()).toBe(true)
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '本地未合并标题')
    wrapper.unmount()
  })

  it('打开 H5 预览使用配置的公开路由，并携带会话 sourceId', async () => {
    const openSpy = vi.spyOn(window, 'open').mockReturnValue(null)
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="open-h5-preview"]').trigger('click')

    expect(openSpy).toHaveBeenCalledWith(
      expect.stringMatching(/^\/editor-preview-v3\?sourceId=editor-/),
      'feige-lowcode-v3-preview',
      'popup,width=430,height=860,resizable=yes,scrollbars=yes',
    )
    openSpy.mockRestore()
    wrapper.unmount()
  })

  it('保存并发布：先保存草稿，再复用正式发布接口指向该草稿 revision', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.releasePage.mockResolvedValue({ pageId: 'p1', revision: 1, state: 'PENDING' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-publish"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    expect(mocks.releasePage).toHaveBeenCalledWith({
      pageId: 'p1',
      action: 'PUBLISH',
      targetVersion: 1,
      expectedVersion: 3,
    })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('发布已受理'))
    wrapper.unmount()
  })
})
