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
    showActionSheet: vi.fn(),
    navigateTo: vi.fn(),
  },
  contentApi: {
    listFavoriteFolders: vi.fn(),
    createFavoriteFolder: vi.fn(),
    listFavoriteItems: vi.fn(),
    updateFavoriteFolder: vi.fn(),
    deleteFavoriteFolder: vi.fn(),
    removeReaction: vi.fn(),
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
    expect(wrapper.text()).toContain('这个收藏夹还是空的')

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

  it('条目跳转：CONTENT 进详情页；LISTING 进二手商品视图；COURSE 进课程详情页', async () => {
    contentApi.listFavoriteFolders.mockResolvedValue({ items: [folder('f-1')], nextCursor: null, hasMore: false })
    contentApi.listFavoriteItems.mockResolvedValue({
      items: [
        item('fi-1'),
        item('fi-2', { targetType: 'LISTING', targetId: 'ls-9' }),
        item('fi-3', { targetType: 'COURSE', targetId: 'co-9' }),
      ],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      folders: Array<Record<string, unknown>>
      openFolder: (folder: Record<string, unknown>) => Promise<void>
    }
    await vm.openFolder(vm.folders[0] ?? {})
    await flushPromises()
    // openItem 未在 defineExpose 暴露（内部函数），从卡片 tap 事件驱动
    const rows = wrapper.findAll('.v2-fav__item-main')
    expect(rows.length).toBe(3)
    await rows[0]!.trigger('tap')
    await rows[1]!.trigger('tap')
    await rows[2]!.trigger('tap')
    // CONTENT 进内容详情；LISTING 进二手交易页商品视图；COURSE 与校园页课程卡同参（?id=）直达课程详情页
    expect(taro.navigateTo).toHaveBeenCalledTimes(3)
    expect(taro.navigateTo).toHaveBeenCalledWith(
      expect.objectContaining({ url: expect.stringContaining('/v2/pages/content-detail/index?id=target-fi-1') }),
    )
    expect(taro.navigateTo).toHaveBeenCalledWith(
      expect.objectContaining({ url: expect.stringContaining('/v2/pages-trade/secondhand-order/index?listingId=ls-9') }),
    )
    expect(taro.navigateTo).toHaveBeenCalledWith(
      expect.objectContaining({ url: expect.stringContaining('/v2/pages-trade/course/index?id=co-9') }),
    )
    expect(contentApi.listFavoriteItems).toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('v2 我的收藏 · 收藏夹管理（论坛 Phase 1 入口）', () => {
  interface ManageVm {
    folders: Array<Record<string, unknown>>
    selectedFolder: Record<string, unknown> | null
    folderItems: Array<Record<string, unknown>>
    openFolder: (folder: Record<string, unknown>) => Promise<void>
    manageFolder: (folder: Record<string, unknown>) => Promise<void>
    removeItem: (item: Record<string, unknown>) => Promise<void>
  }

  async function mountWithOneFolder(): Promise<{ wrapper: VueWrapper<unknown>; vm: ManageVm }> {
    contentApi.listFavoriteFolders.mockResolvedValue({
      items: [folder('f-1', { name: '默认夹', visibility: 'PRIVATE' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ManageVm
    return { wrapper, vm }
  }

  it('重命名：动作表选重命名 → 可编辑弹窗确认 → updateFavoriteFolder 就地更新', async () => {
    const { wrapper, vm } = await mountWithOneFolder()
    taro.showActionSheet.mockResolvedValue({ tapIndex: 0 })
    taro.showModal.mockResolvedValue({ confirm: true, content: ' 改名夹 ' })
    contentApi.updateFavoriteFolder.mockResolvedValue(folder('f-1', { name: '改名夹' }))
    await vm.manageFolder(vm.folders[0] ?? {})
    expect(contentApi.updateFavoriteFolder).toHaveBeenCalledWith('f-1', { name: '改名夹' })
    expect(vm.folders[0]?.name).toBe('改名夹')
    wrapper.unmount()
  })

  it('重命名取消/同名：不发起更新请求', async () => {
    const { wrapper, vm } = await mountWithOneFolder()
    taro.showActionSheet.mockResolvedValue({ tapIndex: 0 })
    taro.showModal.mockResolvedValue({ confirm: false, content: '默认夹' })
    await vm.manageFolder(vm.folders[0] ?? {})
    taro.showModal.mockResolvedValue({ confirm: true, content: '默认夹' })
    await vm.manageFolder(vm.folders[0] ?? {})
    expect(contentApi.updateFavoriteFolder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('可见性切换：私密 → 公开，就地更新', async () => {
    const { wrapper, vm } = await mountWithOneFolder()
    taro.showActionSheet.mockResolvedValue({ tapIndex: 1 })
    contentApi.updateFavoriteFolder.mockResolvedValue(folder('f-1', { visibility: 'PUBLIC' }))
    await vm.manageFolder(vm.folders[0] ?? {})
    expect(contentApi.updateFavoriteFolder).toHaveBeenCalledWith('f-1', { visibility: 'PUBLIC' })
    expect(vm.folders[0]?.visibility).toBe('PUBLIC')
    wrapper.unmount()
  })

  it('删除收藏夹：二次确认后才删；删除后从列表移除；选中夹一并清空', async () => {
    const { wrapper, vm } = await mountWithOneFolder()
    await vm.openFolder(vm.folders[0] ?? {})
    await flushPromises()
    expect(vm.selectedFolder?.id).toBe('f-1')

    taro.showActionSheet.mockResolvedValue({ tapIndex: 2 })
    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.manageFolder(vm.folders[0] ?? {})
    expect(contentApi.deleteFavoriteFolder).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    contentApi.deleteFavoriteFolder.mockResolvedValue(undefined)
    await vm.manageFolder(vm.folders[0] ?? {})
    expect(contentApi.deleteFavoriteFolder).toHaveBeenCalledWith('f-1')
    expect(vm.folders).toHaveLength(0)
    expect(vm.selectedFolder).toBeNull()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已删除' }))
    wrapper.unmount()
  })

  it('取消收藏：确认后 DELETE /reactions/{id}，条目移除且夹计数回扣', async () => {
    const { wrapper, vm } = await mountWithOneFolder()
    contentApi.listFavoriteItems.mockResolvedValue({
      items: [item('fi-1'), item('fi-2')],
      nextCursor: null,
      hasMore: false,
    })
    await vm.openFolder(vm.folders[0] ?? {})
    await flushPromises()
    expect(vm.folderItems).toHaveLength(2)

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.removeItem(vm.folderItems[0] ?? {})
    expect(contentApi.removeReaction).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    contentApi.removeReaction.mockResolvedValue(undefined)
    await vm.removeItem(vm.folderItems[0] ?? {})
    expect(contentApi.removeReaction).toHaveBeenCalledWith('fi-1')
    expect(vm.folderItems).toHaveLength(1)
    expect(vm.selectedFolder?.itemCount).toBe(1)
    expect(vm.folders[0]?.itemCount).toBe(1)
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已取消收藏' }))
    wrapper.unmount()
  })
})
