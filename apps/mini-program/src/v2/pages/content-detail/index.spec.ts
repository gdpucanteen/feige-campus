/**
 * V2 内容详情页用例：受限占位（accessGranted=false）不展示正文、学生认证家族错误码、评论游标翻页。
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
    navigateTo: vi.fn(),
  },
  contentApi: {
    CONTENT_PATHS: { collection: '/api/v2/contents' },
    getContent: vi.fn(),
    listComments: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/content', () => contentApi)

function apiError(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus: 403,
    message,
    traceId: 'trace-detail-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

function content(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'ct-1',
    kind: 'POST',
    state: 'PUBLISHED',
    visibility: 'PUBLIC',
    title: '标题',
    body: '正文内容',
    accessGranted: true,
    author: {
      authorId: 'a-1',
      handle: '同学A',
      verification: 'VERIFIED',
    },
    createdAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

function comment(id: string, body: string): Record<string, unknown> {
  return {
    id,
    contentId: 'ct-1',
    body,
    author: { authorId: 'a-2', handle: '同学B', verification: 'VERIFIED' },
    createdAt: '2026-09-19T09:00:00Z',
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
  taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1' } } })
  taro.getStorageSync.mockReturnValue('')
})

describe('v2 内容详情页', () => {
  it('accessGranted=false 占位返回 → restricted 视图 + 认证引导文案，绝不加载/展示正文评论', async () => {
    contentApi.getContent.mockResolvedValue(content({
      accessGranted: false,
      body: undefined,
      excerpt: '完成学生认证后可查看全文',
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      restricted: boolean
      restrictedText: string
      content: { excerpt?: string } | null
    }
    expect(vm.state).toBe('success')
    expect(vm.restricted).toBe(true)
    expect(vm.restrictedText).toBe('完成学生认证后可查看')
    expect(vm.content?.excerpt).toBe('完成学生认证后可查看全文')
    expect(contentApi.listComments).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('getContent 返回 STUDENT_VERIFICATION_REQUIRED → error 态渲染家族统一文案', async () => {
    contentApi.getContent.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '内部细节'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; errorText: string }
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('完成学生认证后可查看')
    wrapper.unmount()
  })

  it('标题行只随真实标题出现：无标题内容不再顶一行「（无标题）」占位', async () => {
    // 服务端此前从不发 title（该列一直空），这一行恒显示占位；本轮服务端补齐后，
    // "没有标题"是常态（文字动态本来可以不带标题），不该再被渲染成一条叫「（无标题）」的标题。
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1' } } })
    contentApi.getContent.mockResolvedValue(content({ title: undefined }))
    contentApi.listComments.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const withoutTitle = await mountPage()
    expect((withoutTitle.vm as unknown as { state: string }).state).toBe('success')
    expect(withoutTitle.find('.v2-detail__title').exists()).toBe(false)
    expect(withoutTitle.text()).not.toContain('（无标题）')
    withoutTitle.unmount()

    contentApi.getContent.mockResolvedValue(content())
    const withTitle = await mountPage()
    expect(withTitle.find('.v2-detail__title').text()).toBe('标题')
    withTitle.unmount()
  })

  it('无内容参数 → empty；正常内容 → success 且评论游标 hasMore 置位，可加载第二页', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    const missing = await mountPage()
    expect((missing.vm as unknown as { state: string }).state).toBe('empty')
    expect(contentApi.getContent).not.toHaveBeenCalled()
    missing.unmount()

    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1' } } })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments
      .mockResolvedValueOnce({ items: [comment('cm-1', '第一条')], nextCursor: 'cur-2', hasMore: true })
      .mockResolvedValueOnce({ items: [comment('cm-2', '第二条')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      restricted: boolean
      comments: { id: string }[]
      hasMoreComments: boolean
      loadMoreComments: () => Promise<void>
    }
    expect(vm.state).toBe('success')
    expect(vm.restricted).toBe(false)
    expect(vm.hasMoreComments).toBe(true)
    await vm.loadMoreComments()
    await flushPromises()
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-1', 'cm-2'])
    expect(vm.hasMoreComments).toBe(false)
    expect(contentApi.listComments).toHaveBeenLastCalledWith('ct-1', { limit: 20, cursor: 'cur-2' })
    wrapper.unmount()
  })
})
