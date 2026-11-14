import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import MediaReview from './index.vue'
import { ElMessageBox } from 'element-plus'

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert: vi.fn(), confirm: vi.fn(), prompt: vi.fn() } }
})

vi.mock('../../api/admin', () => ({
  listAdminMediaModerationQueue: vi.fn(),
  decideAdminMediaModeration: vi.fn(),
  getAdminMediaAuditUrl: vi.fn(),
  getAdminMediaDownloadUrl: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)
const mockBox = vi.mocked(ElMessageBox, true)

const MEDIA_ID = '018f0000-0000-7000-8000-0000000000m1'.replace('m', 'a')
const queueRow = {
  id: '018f0000-0000-7000-8000-0000000000a2',
  mediaId: MEDIA_ID,
  targetType: 'MEDIA',
  policyCode: 'media.jpeg',
  machineDecision: 'REVIEW',
  state: 'OPEN',
  escalationDepth: 0,
  createdAt: '2026-10-13T02:00:00Z',
}

async function mountPage() {
  const wrapper = mount(MediaReview, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.listAdminMediaModerationQueue.mockResolvedValue({
    items: [queueRow] as never, nextCursor: null, hasMore: false,
  } as never)
})

describe('媒体审核台（P0-4，V2）', () => {
  it('首屏读队列且不带机审筛选：行就位、筛选为空', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.machineFilter).toBe('')
    expect(wrapper.vm.rows).toHaveLength(1)
    // 筛选为空时不得把那枚可选参数发成 machineDecision: '' —— 服务端按非空白收口，
    // 发空串与不发是两件事，而门禁 A 侧按调用点比对参数名。
    const query = mockAdminApi.listAdminMediaModerationQueue.mock.calls[0][0] as Record<string, unknown>
    expect(query).not.toHaveProperty('machineDecision')
    expect(query.limit).toBe(20)
  })

  it('加载失败进错误相位并可重试；不伪装成功', async () => {
    mockAdminApi.listAdminMediaModerationQueue.mockRejectedValue(new Error('网络断开'))
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('网络断开')

    mockAdminApi.listAdminMediaModerationQueue.mockResolvedValue({
      items: [queueRow] as never, nextCursor: null, hasMore: false,
    } as never)
    await wrapper.vm.reload()
    expect(wrapper.vm.phase).toBe('ready')
  })

  it('切机审结论筛选会重发请求并带上该值', async () => {
    const wrapper = await mountPage()
    wrapper.vm.machineFilter = 'BLOCK'
    await wrapper.vm.reload()
    const query = mockAdminApi.listAdminMediaModerationQueue.mock.calls.at(-1)?.[0] as Record<string, unknown>
    expect(query.machineDecision).toBe('BLOCK')
  })

  it('决策成功后回读队列（离开当前视线的行不留在列表里）', async () => {
    mockBox.prompt.mockResolvedValue({ value: '内容合规，通过' } as never)
    mockAdminApi.decideAdminMediaModeration.mockResolvedValue({
      mediaId: MEDIA_ID, moderationState: 'APPROVED', itemId: queueRow.id,
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDecision(wrapper.vm.rows[0], 'APPROVE')
    expect(mockAdminApi.decideAdminMediaModeration).toHaveBeenCalledWith(MEDIA_ID, {
      decision: 'APPROVE', reason: '内容合规，通过',
    })
    // 决策后必须重新取队列：媒体已不在待审队列里，本地把它摘掉等于凭空捏造服务端状态。
    expect(mockAdminApi.listAdminMediaModerationQueue).toHaveBeenCalledTimes(2)
  })

  it('驳回同样带上理由；理由进请求体而不是只留在弹窗里', async () => {
    mockBox.prompt.mockResolvedValue({ value: '图片含二维码广告' } as never)
    mockAdminApi.decideAdminMediaModeration.mockResolvedValue({
      mediaId: MEDIA_ID, moderationState: 'REJECTED', itemId: queueRow.id,
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDecision(wrapper.vm.rows[0], 'REJECT')
    expect(mockAdminApi.decideAdminMediaModeration).toHaveBeenCalledWith(MEDIA_ID, {
      decision: 'REJECT', reason: '图片含二维码广告',
    })
  })

  it('取消理由输入：不发决策、也不多发一次队列读取', async () => {
    mockBox.prompt.mockRejectedValue('cancel')
    const wrapper = await mountPage()
    await wrapper.vm.openDecision(wrapper.vm.rows[0], 'APPROVE')
    expect(mockAdminApi.decideAdminMediaModeration).not.toHaveBeenCalled()
    expect(mockAdminApi.listAdminMediaModerationQueue).toHaveBeenCalledTimes(1)
  })

  it('决策失败（409 已被他人处置）如实报错，不静默刷新掩盖冲突', async () => {
    mockBox.prompt.mockResolvedValue({ value: '尝试通过本次审核' } as never)
    mockAdminApi.decideAdminMediaModeration.mockRejectedValue(new Error('已被其他审核员处置'))
    const wrapper = await mountPage()
    await wrapper.vm.openDecision(wrapper.vm.rows[0], 'APPROVE')
    const alerted = mockBox.alert.mock.calls.at(-1)?.[0] as string
    expect(alerted).toContain('已被其他审核员处置')
    // 冲突后不刷新：刷新的语义是"看看最新状态"，而这里必须让管理员看到冲突本身。
    expect(mockAdminApi.listAdminMediaModerationQueue).toHaveBeenCalledTimes(1)
  })

  it('预览按需签发审核地址，不在列表加载时预取', async () => {
    mockAdminApi.getAdminMediaAuditUrl.mockResolvedValue({
      mediaId: MEDIA_ID, url: 'https://cdn.example/signed.png', expiresAt: '2026-10-13T03:00:00Z',
      moderationState: 'PENDING',
    } as never)
    const wrapper = await mountPage()
    // 首屏加载不得签发：每次签发单独写 media.audit-preview 审计，预取等于批量造假审计行。
    expect(mockAdminApi.getAdminMediaAuditUrl).not.toHaveBeenCalled()
    await wrapper.vm.openPreview(wrapper.vm.rows[0])
    expect(mockAdminApi.getAdminMediaAuditUrl).toHaveBeenCalledWith(MEDIA_ID)
    // 打开新窗必须带 noopener：同源 Web Storage 里的令牌会被新开的文档读到。
    const openSpy = vi.spyOn(window, 'open').mockReturnValue(null)
    mockAdminApi.getAdminMediaAuditUrl.mockClear()
    await wrapper.vm.openPreview(wrapper.vm.rows[0])
    expect(openSpy).toHaveBeenCalledWith('https://cdn.example/signed.png', '_blank', 'noopener')
    openSpy.mockRestore()
  })

  it('下载原件走 admin download-url 并按需签发；失败如实告警', async () => {
    mockAdminApi.getAdminMediaDownloadUrl.mockResolvedValue({
      mediaId: MEDIA_ID, url: 'https://cdn.example/original.jpg', expiresAt: '2026-10-13T03:00:00Z',
    } as never)
    const openSpy = vi.spyOn(window, 'open').mockReturnValue(null)
    const wrapper = await mountPage()
    expect(mockAdminApi.getAdminMediaDownloadUrl).not.toHaveBeenCalled()
    await wrapper.vm.openOriginal(wrapper.vm.rows[0])
    // 与审核预览分开：原件语义是 download-url（每次签发单独落审计），不能复用 audit-url。
    expect(mockAdminApi.getAdminMediaDownloadUrl).toHaveBeenCalledWith(MEDIA_ID, { skipCache: true })
    expect(mockAdminApi.getAdminMediaAuditUrl).not.toHaveBeenCalled()
    expect(openSpy).toHaveBeenCalledWith('https://cdn.example/original.jpg', '_blank', 'noopener')
    openSpy.mockRestore()

    mockAdminApi.getAdminMediaDownloadUrl.mockRejectedValue(new Error('存储未配置'))
    await wrapper.vm.openOriginal(wrapper.vm.rows[0])
    expect(mockBox.alert).toHaveBeenLastCalledWith(expect.stringContaining('存储未配置'), expect.anything())
  })

  it('加载更多沿用当前筛选与游标；期间切了筛选则丢弃这一页', async () => {
    const second = { ...queueRow, id: '018f0000-0000-7000-8000-0000000000a3' }
    mockAdminApi.listAdminMediaModerationQueue
      .mockResolvedValueOnce({ items: [queueRow] as never, nextCursor: 'cursor-1', hasMore: true } as never)
      .mockResolvedValueOnce({ items: [second] as never, nextCursor: null, hasMore: false } as never)
    const wrapper = await mountPage()
    expect(wrapper.vm.nextCursor).toBe('cursor-1')

    await wrapper.vm.loadMore()
    expect(wrapper.vm.rows).toHaveLength(2)
    const more = mockAdminApi.listAdminMediaModerationQueue.mock.calls.at(-1)?.[0] as Record<string, unknown>
    expect(more.cursor).toBe('cursor-1')

    // 旧档续页在途时切筛选：这一页属于旧档，追加到新档列表上就是错档渲染。
    wrapper.vm.machineFilter = 'BLOCK'
    await wrapper.vm.loadMore()
    expect(wrapper.vm.rows).toHaveLength(2)
  })
})