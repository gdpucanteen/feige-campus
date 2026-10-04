/**
 * V2 我的收藏页用例：收藏夹列表（名称/数量/默认标记/游标加载更多）、新建收藏夹后刷新、空/错态、
 * 夹内条目（GET /favorites/folders/{id}/items：openFolder 拉取、loadMoreItems 游标翻页、
 * 空夹与失败如实展示、targetType 展示名）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
  },
  contentApi: {
    listFavoriteFolders: vi.fn(),
    createFavoriteFolder: vi.fn(),
    listFavoriteItems: vi.fn(),
    removeReaction: vi.fn(),
    addFavoriteItem: vi.fn(),
    updateFavoriteFolder: vi.fn(),
    deleteFavoriteFolder: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/content', () => contentApi)

function folder(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    name: `收藏夹 ${id}`,
    itemCount: 2,
    createdAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

function item(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    folderId: 'f-1',
    targetType: 'CONTENT',
    targetId: `target-${id}`,
    createdAt: '2026-09-20T08:00:00Z',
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
})

/** 页面 defineExpose 出来的那一面（三个 describe 共用，故放文件级而不是块级） */
interface FavVm {
  folders: Array<Record<string, unknown>>
  selectedFolder: Record<string, unknown> | null
  folderItems: Array<Record<string, unknown>>
  folderItemsHasMore: boolean
  folderItemsError: string
  openFolder: (folder: Record<string, unknown>) => Promise<void>
  loadMoreItems: () => Promise<void>
  closeFolder: () => void
}

describe('v2 我的收藏 · 收藏夹', () => {
  it('渲染收藏夹列表：名称/条数/默认标记；hasMore 置位可加载第二页', async () => {
    contentApi.listFavoriteFolders
      .mockResolvedValueOnce({
        items: [folder('f-1', { isDefault: true, itemCount: 5 })],
        nextCursor: 'cur-2',
        hasMore: true,
      })
      .mockResolvedValueOnce({ items: [folder('f-2')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      folders: Array<{ id: string }>
      hasMore: boolean
      loadMore: () => Promise<void>
    }
    expect(vm.state).toBe('success')
    expect(vm.folders.map((entry) => entry.id)).toEqual(['f-1'])
    expect(wrapper.text()).toContain('收藏夹 f-1')
    expect(wrapper.text()).toContain('5 条内容')
    expect(wrapper.text()).toContain('默认')

    await vm.loadMore()
    expect(contentApi.listFavoriteFolders).toHaveBeenLastCalledWith({ limit: 20, cursor: 'cur-2' })
    expect(vm.folders.map((entry) => entry.id)).toEqual(['f-1', 'f-2'])
    expect(vm.hasMore).toBe(false)
    wrapper.unmount()
  })

  it('新建收藏夹：createFavoriteFolder({name}) 后整表刷新并清空输入', async () => {
    contentApi.listFavoriteFolders
      .mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
      .mockResolvedValueOnce({
        items: [folder('f-new', { name: '考研资料' })],
        nextCursor: null,
        hasMore: false,
      })
    contentApi.createFavoriteFolder.mockResolvedValue(folder('f-new', { name: '考研资料' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      newFolderName: string
      createError: string
      folders: Array<{ id: string }>
      createFolder: () => Promise<void>
    }
    vm.newFolderName = ' 考研资料 '
    await vm.createFolder()
    expect(contentApi.createFavoriteFolder).toHaveBeenCalledWith({ name: '考研资料' })
    expect(vm.newFolderName).toBe('')
    expect(vm.createError).toBe('')
    expect(vm.folders.map((entry) => entry.id)).toEqual(['f-new'])
    wrapper.unmount()
  })

  it('新建失败（空名不发请求；服务端拒绝展示文案）', async () => {
    contentApi.listFavoriteFolders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      newFolderName: string
      createError: string
      createFolder: () => Promise<void>
    }
    vm.newFolderName = '   '
    await vm.createFolder()
    expect(contentApi.createFavoriteFolder).not.toHaveBeenCalled()

    vm.newFolderName = '超长名称'
    contentApi.createFavoriteFolder.mockRejectedValue(new V2ApiError({
      code: 'FAVORITE_FOLDER_LIMIT', number: 10_409, httpStatus: 409,
      message: '收藏夹数量已达上限', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    await vm.createFolder()
    expect(vm.createError).toBe('收藏夹数量已达上限')
    wrapper.unmount()
  })

  it('空收藏夹 → 空态；加载失败 → error 渲染服务端文案并可重试', async () => {
    contentApi.listFavoriteFolders.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    expect(empty.text()).toContain('还没有收藏夹')
    empty.unmount()

    contentApi.listFavoriteFolders.mockRejectedValueOnce(new V2ApiError({
      code: 'AUTH_TOKEN_EXPIRED', number: 10_401, httpStatus: 401,
      message: '登录已过期', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const failed = await mountPage()
    const failedVm = failed.vm as unknown as { state: string; errorText: string }
    expect(failedVm.state).toBe('error')
    expect(failedVm.errorText).toBe('登录已过期')
    failed.unmount()
  })
})

describe('v2 我的收藏 · 夹内条目', () => {
  it('点文件夹 → listFavoriteItems 拉取条目并渲染类型/目标；loadMoreItems 按游标翻页', async () => {
    contentApi.listFavoriteFolders.mockResolvedValue({ items: [folder('f-1')], nextCursor: null, hasMore: false })
    contentApi.listFavoriteItems
      .mockResolvedValueOnce({
        items: [item('fi-1'), item('fi-2', { targetType: 'LISTING', targetId: 'ls-9' })],
        nextCursor: 'i-2',
        hasMore: true,
      })
      .mockResolvedValueOnce({ items: [item('fi-3', { targetType: 'COURSE' })], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as FavVm
    await vm.openFolder(vm.folders[0] ?? {})
    await flushPromises()
    expect(contentApi.listFavoriteItems).toHaveBeenCalledWith('f-1', { limit: 20 })
    expect(vm.selectedFolder?.id).toBe('f-1')
    expect(vm.folderItems).toHaveLength(2)
    // targetType 用契约枚举的展示名渲染，不发明目标摘要
    expect(wrapper.text()).toContain('内容')
    expect(wrapper.text()).toContain('商品')
    expect(wrapper.text()).toContain('目标：target-fi-1')
    expect(wrapper.text()).toContain('收藏于')

    await vm.loadMoreItems()
    await flushPromises()
    expect(contentApi.listFavoriteItems).toHaveBeenLastCalledWith('f-1', { limit: 20, cursor: 'i-2' })
    expect(vm.folderItems).toHaveLength(3)
    expect(vm.folderItemsHasMore).toBe(false)
    wrapper.unmount()
  })

  it('空夹如实提示；条目加载失败如实报错并可重试', async () => {
    contentApi.listFavoriteFolders.mockResolvedValue({ items: [folder('f-1')], nextCursor: null, hasMore: false })
    contentApi.listFavoriteItems
      .mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
      .mockRejectedValueOnce(new V2ApiError({
        code: 'INTERNAL_ERROR', number: 10_500, httpStatus: 500,
        message: '服务异常', traceId: 't', retryable: false, details: {}, envelope: true,
      }))
      .mockResolvedValueOnce({ items: [item('fi-ok')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as FavVm

    await vm.openFolder(vm.folders[0] ?? {})
    await flushPromises()
    expect(vm.folderItems).toHaveLength(0)
    expect(wrapper.text()).toContain('该收藏夹还没有条目')

    vm.closeFolder()
    await vm.openFolder(vm.folders[0] ?? {})
    await flushPromises()
    expect(vm.folderItemsError).toBe('服务异常')
    expect(wrapper.text()).toContain('服务异常')

    // 点击重试 → 成功后错误清空、条目渲染
    await vm.openFolder(vm.folders[0] ?? {})
    await flushPromises()
    expect(vm.folderItemsError).toBe('')
    expect(vm.folderItems).toHaveLength(1)
    wrapper.unmount()
  })
})

/**
 * 取消收藏 = 即时生效 + 常驻可撤销横幅（规格 §15/§18.4 的三件套形状）。
 * 反向通道用既有 POST /favorites/folders/{id}/items，同夹重放由 P1-N4① 的复活补登记兜住。
 */
describe('v2 我的收藏 · 取消收藏可撤销', () => {
  interface UndoVm extends FavVm {
    undo: { folderId: string; folderName: string; targetType: string; targetId: string } | null
    undoError: string
    undoing: boolean
    removeItem: (item: Record<string, unknown>) => Promise<void>
    undoRemove: () => Promise<void>
    dismissUndo: () => void
  }

  /** 进夹并备好两条条目，返回可直接点的移除钮 */
  async function openWithItems(): Promise<{ wrapper: VueWrapper<unknown>; vm: UndoVm }> {
    contentApi.listFavoriteFolders.mockResolvedValue({
      items: [folder('f-1', { itemCount: 2 }), folder('f-2', { name: '另一个夹' })],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listFavoriteItems.mockResolvedValue({ items: [item('fi-1'), item('fi-2')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as UndoVm
    await vm.openFolder(vm.folders[0] ?? {})
    await flushPromises()
    return { wrapper, vm }
  }

  it('点「取消收藏」→ 立即撤回、不弹确认框、横幅给出撤销入口', async () => {
    const { wrapper, vm } = await openWithItems()
    contentApi.removeReaction.mockResolvedValue(true)

    await wrapper.findAll('.v2-fav__item-remove')[0]?.trigger('tap')
    await flushPromises()

    expect(contentApi.removeReaction).toHaveBeenCalledWith('fi-1')
    expect(taro.showModal).not.toHaveBeenCalled()
    expect(vm.folderItems).toHaveLength(1)
    expect(vm.undo).toMatchObject({ folderId: 'f-1', folderName: '收藏夹 f-1', targetId: 'target-fi-1' })
    expect(wrapper.find('.v2-fav__undo').text()).toContain('撤销')
  })

  it('点「撤销」→ 用同一夹 + 原目标重放，成功后重取条目并收起横幅', async () => {
    const { wrapper, vm } = await openWithItems()
    contentApi.removeReaction.mockResolvedValue(true)
    contentApi.addFavoriteItem.mockResolvedValue(item('fi-1'))
    contentApi.listFavoriteItems.mockResolvedValue({ items: [item('fi-1'), item('fi-2')], nextCursor: null, hasMore: false })

    await wrapper.findAll('.v2-fav__item-remove')[0]?.trigger('tap')
    await flushPromises()
    expect(vm.folderItems).toHaveLength(1)

    await wrapper.find('.v2-fav__undo-action').trigger('tap')
    await flushPromises()

    const [folderId, body, options] = contentApi.addFavoriteItem.mock.calls[0] ?? []
    expect(folderId).toBe('f-1')
    expect(body).toEqual({ targetType: 'CONTENT', targetId: 'target-fi-1' })
    expect((options as { idempotencyKey?: string })?.idempotencyKey).toBeTruthy()
    expect(vm.undo).toBeNull()
    expect(vm.folderItems).toHaveLength(2)
  })

  it('撤销失败 → 横幅如实报错且保留入口，不假装已恢复', async () => {
    const { wrapper, vm } = await openWithItems()
    contentApi.removeReaction.mockResolvedValue(true)
    contentApi.addFavoriteItem.mockRejectedValue(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 10_404, httpStatus: 404,
      message: '收藏夹不存在', traceId: 't', retryable: false, details: {}, envelope: true,
    }))

    await wrapper.findAll('.v2-fav__item-remove')[0]?.trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-fav__undo-action').trigger('tap')
    await flushPromises()

    expect(vm.undo).not.toBeNull()
    expect(vm.undoError).toBe('收藏夹不存在')
    expect(vm.folderItems).toHaveLength(1)
    expect(wrapper.find('.v2-fav__undo').text()).toContain('收藏夹不存在')
  })

  it('收起横幅之后不再有撤销入口，条目也不被自动补回', async () => {
    const { wrapper, vm } = await openWithItems()
    contentApi.removeReaction.mockResolvedValue(true)

    await wrapper.findAll('.v2-fav__item-remove')[0]?.trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-fav__undo').exists()).toBe(true)

    await wrapper.find('.v2-fav__undo-close').trigger('tap')
    await flushPromises()

    expect(vm.undo).toBeNull()
    expect(wrapper.find('.v2-fav__undo').exists()).toBe(false)
    expect(contentApi.addFavoriteItem).not.toHaveBeenCalled()
    expect(vm.folderItems).toHaveLength(1)
  })

  it('换到别的夹之后仍可撤销：目标夹取横幅里记下的那个，当前视图不被拽走', async () => {
    const { wrapper, vm } = await openWithItems()
    contentApi.removeReaction.mockResolvedValue(true)
    contentApi.addFavoriteItem.mockResolvedValue(item('fi-1'))

    await wrapper.findAll('.v2-fav__item-remove')[0]?.trigger('tap')
    await flushPromises()
    // 横幅是常驻的：用户可以退回夹列表、再进**另一个夹**，之后再点撤销
    vm.closeFolder()
    await vm.openFolder(vm.folders[1] ?? {})
    await flushPromises()
    expect(vm.selectedFolder?.id).toBe('f-2')

    await wrapper.find('.v2-fav__undo-action').trigger('tap')
    await flushPromises()

    expect(contentApi.addFavoriteItem.mock.calls[0]?.[0]).toBe('f-1')
    expect(vm.undo).toBeNull()
    // 不该把人从 f-2 拽回 f-1，也不该拿 f-1 的条目覆盖当前视图
    expect(vm.selectedFolder?.id).toBe('f-2')
    expect(vm.folderItems).toHaveLength(2)
    // 只回补目标夹的计数
    expect(vm.folders[0]).toMatchObject({ id: 'f-1', itemCount: 2 })
    expect(vm.folders[1]).toMatchObject({ id: 'f-2', itemCount: 2 })
  })

  it('撤回请求本身失败 → 不出横幅（没做成的事不给"撤销"）', async () => {
    const { wrapper, vm } = await openWithItems()
    contentApi.removeReaction.mockRejectedValue(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_500, httpStatus: 500,
      message: '服务异常', traceId: 't', retryable: false, details: {}, envelope: true,
    }))

    await wrapper.findAll('.v2-fav__item-remove')[0]?.trigger('tap')
    await flushPromises()

    expect(vm.undo).toBeNull()
    expect(wrapper.find('.v2-fav__undo').exists()).toBe(false)
    expect(vm.folderItems).toHaveLength(2)
    expect(taro.showToast).toHaveBeenCalled()
  })
})
