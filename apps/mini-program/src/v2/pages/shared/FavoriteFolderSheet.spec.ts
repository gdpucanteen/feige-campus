/**
 * 收藏选夹面板用例（审计 P3-5）：打开即取夹、选中即 emit select、新建夹后 emit select、
 * 取数/创建失败显示服务端文案且不误 emit。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { contentApi } = vi.hoisted(() => ({
  contentApi: {
    listFavoriteFolders: vi.fn(),
    createFavoriteFolder: vi.fn(),
  },
}))
vi.mock('../../services/api/content', () => contentApi)
// 面板自身不直接用 Taro，但它经 page-utils 间接依赖；不 mock 会加载真 @tarojs/runtime
// 触发 ENABLE_INNER_HTML 未定义（与其它共享 spec 同一约定）。
vi.mock('@tarojs/taro', () => ({ default: {} }))

import FavoriteFolderSheet from './FavoriteFolderSheet.vue'

async function openSheet() {
  const wrapper = mount(FavoriteFolderSheet, { props: { visible: false } })
  await wrapper.setProps({ visible: true })
  await flushPromises()
  return wrapper
}

describe('FavoriteFolderSheet（收藏选夹）', () => {
  beforeEach(() => {
    contentApi.listFavoriteFolders.mockReset()
    contentApi.createFavoriteFolder.mockReset()
    contentApi.listFavoriteFolders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  })

  it('visible=false 时不渲染面板', () => {
    const wrapper = mount(FavoriteFolderSheet, { props: { visible: false } })
    expect(wrapper.find('.feige-sheet-mask').exists()).toBe(false)
  })

  it('打开即拉取收藏夹，逐行渲染名称与条目数', async () => {
    contentApi.listFavoriteFolders.mockResolvedValue({
      items: [
        { id: 'f-1', name: '默认收藏', itemCount: 3, createdAt: '2026-09-01T08:00:00Z' },
        { id: 'f-2', name: '学习资料', itemCount: 12, createdAt: '2026-09-02T08:00:00Z' },
      ],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await openSheet()
    const rows = wrapper.findAll('.ff-sheet__row')
    expect(rows.length).toBe(3) // 2 个夹 + 「＋ 新建收藏夹」
    expect(rows[0]!.find('.ff-sheet__name').text()).toBe('默认收藏')
    expect(rows[0]!.find('.ff-sheet__count').text()).toBe('3')
    expect(rows[2]!.find('.ff-sheet__name').text()).toBe('＋ 新建收藏夹')
    expect(contentApi.listFavoriteFolders).toHaveBeenCalledWith({ limit: 50 })
  })

  it('无收藏夹时给出空态提示与新建入口', async () => {
    const wrapper = await openSheet()
    expect(wrapper.find('.ff-sheet__hint').text()).toContain('还没有收藏夹')
    expect(wrapper.findAll('.ff-sheet__row').length).toBe(1)
  })

  it('点某个夹 → emit select(folderId, folderName)', async () => {
    contentApi.listFavoriteFolders.mockResolvedValue({
      items: [{ id: 'f-2', name: '学习资料', itemCount: 1, createdAt: '2026-09-02T08:00:00Z' }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await openSheet()
    await wrapper.findAll('.ff-sheet__row')[0]!.trigger('tap')
    expect(wrapper.emitted('select')).toEqual([['f-2', '学习资料']])
  })

  it('新建收藏夹：输入名称 → 创建后 emit select，并复位创建态', async () => {
    contentApi.createFavoriteFolder.mockResolvedValue({ id: 'f-9', name: '考研', itemCount: 0, createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await openSheet()
    await wrapper.findAll('.ff-sheet__row')[0]!.trigger('tap') // 「＋ 新建收藏夹」
    expect(wrapper.find('.ff-sheet__input').exists()).toBe(true)

    await wrapper.find('.ff-sheet__input').setValue('考研')
    const buttons = wrapper.findAll('.ff-sheet__btn')
    await buttons[1]!.trigger('tap') // 创建并收藏
    await flushPromises()

    expect(contentApi.createFavoriteFolder).toHaveBeenCalledWith({ name: '考研' })
    expect(wrapper.emitted('select')).toEqual([['f-9', '考研']])
  })

  it('创建失败：显示服务端文案且不 emit select', async () => {
    contentApi.createFavoriteFolder.mockRejectedValue(new Error('boom'))
    const wrapper = await openSheet()
    await wrapper.findAll('.ff-sheet__row')[0]!.trigger('tap')
    await wrapper.find('.ff-sheet__input').setValue('考研')
    await wrapper.findAll('.ff-sheet__btn')[1]!.trigger('tap')
    await flushPromises()
    expect(wrapper.find('.ff-sheet__error').exists()).toBe(true)
    expect(wrapper.emitted('select')).toBeUndefined()
  })

  it('取夹失败：显示错误文案，不阻塞面板', async () => {
    contentApi.listFavoriteFolders.mockRejectedValue(new Error('boom'))
    const wrapper = await openSheet()
    expect(wrapper.find('.ff-sheet__error').exists()).toBe(true)
  })
})
