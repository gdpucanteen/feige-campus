/**
 * AI 聊天页交互测试 — P1 体验增强（停止生成 / 重新生成 / 复制 / 余额展示）
 * SSE 走微信端 Taro.request(enableChunked) 分支（vitest 无 TARO_ENV），用可注入的
 * thenable task 模拟 onChunkReceived/abort。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

// ============ Mock Taro ============
const mockTaro = {
  request: vi.fn(),
  setClipboardData: vi.fn((opts: { data?: string; success?: () => void }) => opts?.success?.()),
  showToast: vi.fn(),
  showModal: vi.fn(),
  navigateTo: vi.fn(),
  getStorageSync: vi.fn(() => ''),
}
vi.mock('@tarojs/taro', () => ({ default: mockTaro }))

// ============ Mock vue-i18n ============
vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

// ============ Mock AI API ============
const mockGetToken = vi.fn()
const mockListSessions = vi.fn()
const mockCreateSession = vi.fn()
const mockListMessages = vi.fn()
const mockDeleteSession = vi.fn()
vi.mock('@/services/api/ai', () => ({
  aiApi: { getToken: mockGetToken },
  aiChatApi: {
    listSessions: mockListSessions,
    createSession: mockCreateSession,
    listMessages: mockListMessages,
    deleteSession: mockDeleteSession,
    chatStreamUrl: (message: string, sessionId?: string) =>
      `https://api.test/v1/ai/chat/stream?message=${encodeURIComponent(message)}${sessionId ? `&sessionId=${sessionId}` : ''}`,
  },
}))

// ============ Mock auth store ============
const authState = { isAuthenticated: true, accessToken: 'tok-1', user: { id: 'u1' }, schoolId: 1 }
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => authState,
}))

vi.mock('@/components/CustomNavBar.vue', () => ({
  default: { template: '<div class="nav-bar-stub" />' },
}))

// ============ 可注入的 thenable request task ============
interface FakeTask {
  onChunkReceived: ReturnType<typeof vi.fn>
  abort: ReturnType<typeof vi.fn>
  __emit: (text: string) => void
  __finish: (statusCode?: number) => void
}
const makeSseTask = (): FakeTask => {
  let handler: ((res: { data: ArrayBuffer }) => void) | null = null
  let resolveFn: ((v: { statusCode: number }) => void) | null = null
  let rejectFn: ((e: unknown) => void) | null = null
  const task = {
    onChunkReceived: vi.fn((fn: (res: { data: ArrayBuffer }) => void) => { handler = fn }),
    abort: vi.fn(() => rejectFn?.({ errMsg: 'request:fail abort' })),
  }
  const promise = new Promise<{ statusCode: number }>((resolve, reject) => {
    resolveFn = resolve
    rejectFn = reject
  })
  Object.assign(task, {
    then: promise.then.bind(promise),
    catch: promise.catch.bind(promise),
    __emit: (text: string) => handler?.({ data: new TextEncoder().encode(text).buffer as ArrayBuffer }),
    __finish: (statusCode = 200) => resolveFn?.({ statusCode }),
  })
  return task as unknown as FakeTask
}

const mountPage = async () => {
  const mod = await import('./index.vue')
  return mount(mod.default, { global: { stubs: { 'scroll-view': { template: '<div><slot /></div>' } } } })
}

const findBtnByText = async (wrapper: Awaited<ReturnType<typeof mountPage>>, text: string) => {
  const btn = wrapper.findAll('button').find((b) => b.text().includes(text))
  return btn
}

const sseEvent = (delta: string) => `data: ${delta}\n\n`

describe('package_ai/ai-chat P1 交互', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetToken.mockResolvedValue({ balance: 58 })
    mockListSessions.mockResolvedValue({ records: [{ id: 's1', title: '会话一' }], total: 1 })
    mockListMessages.mockResolvedValue([
      { id: 'm1', sessionId: 's1', role: 'user', content: '第一问' },
      { id: 'm2', sessionId: 's1', role: 'assistant', content: '第一答' },
    ])
    mockCreateSession.mockResolvedValue({ id: 's2', title: '新对话' })
  })

  it('P1-2: 进入页面展示资源点余额，来源 aiApi.getToken', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    expect(mockGetToken).toHaveBeenCalled()
    expect(wrapper.find('.ai-session-bar__balance').text()).toContain('58')
  })

  it('P1-2: 余额接口失败静默降级，不阻塞聊天', async () => {
    mockGetToken.mockRejectedValue(new Error('network'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('.ai-session-bar__balance').text()).toContain('余额')
  })

  it('P1-1: 发送后"发送"切换为"停止"；点停止中断请求并保留已生成部分+标注', async () => {
    const task = makeSseTask()
    mockTaro.request.mockImplementation(() => task)
    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.find('input').setValue('第二问')
    const sendBtn = await findBtnByText(wrapper, '发送')
    await sendBtn?.trigger('tap')
    await flushPromises()

    // 流式中: 停止按钮出现，发送按钮消失
    expect(mockTaro.request).toHaveBeenCalledTimes(1)
    expect(await findBtnByText(wrapper, '停止')).toBeTruthy()
    expect(await findBtnByText(wrapper, '发送')).toBeFalsy()

    task.__emit(sseEvent('部分回答'))
    await flushPromises()
    await (await findBtnByText(wrapper, '停止'))?.trigger('tap')
    await flushPromises()

    expect(task.abort).toHaveBeenCalled()
    // 保留已生成部分并追加"已停止"标注
    const bubbles = wrapper.findAll('.ai-msg')
    const last = bubbles[bubbles.length - 1]
    expect(last.text()).toContain('部分回答')
    expect(last.text()).toContain('（已停止生成）')
    // 流结束后恢复发送按钮
    expect(await findBtnByText(wrapper, '发送')).toBeTruthy()
  })

  it('P1-1: 未生成任何内容即停止时显示"已停止生成"', async () => {
    const task = makeSseTask()
    mockTaro.request.mockImplementation(() => task)
    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.find('input').setValue('第三问')
    await (await findBtnByText(wrapper, '发送'))?.trigger('tap')
    await flushPromises()
    await (await findBtnByText(wrapper, '停止'))?.trigger('tap')
    await flushPromises()

    const bubbles = wrapper.findAll('.ai-msg')
    expect(bubbles[bubbles.length - 1].text()).toContain('已停止生成')
    // 停止产生的占位气泡同样提供复制/重新生成操作
    expect(bubbles[bubbles.length - 1].text()).toContain('复制')
  })

  it('P1-1: 完整流式回答后末条 bot 显示"重新生成"；点击后替换气泡并以同一问题+sessionId 重发', async () => {
    const task1 = makeSseTask()
    mockTaro.request.mockImplementation(() => task1)
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.findAll('.ai-msg')).toHaveLength(2) // 第一问 + 第一答

    await wrapper.find('input').setValue('第二问')
    await (await findBtnByText(wrapper, '发送'))?.trigger('tap')
    await flushPromises()
    task1.__emit(sseEvent('第一版回答'))
    task1.__finish(200)
    await flushPromises()

    expect(wrapper.findAll('.ai-msg')).toHaveLength(4)
    // 末条 bot 出现重新生成入口
    const regen = wrapper.findAll('.ai-msg__action').find((a) => a.text() === '重新生成')
    expect(regen).toBeTruthy()

    // 点击重新生成: 走同一 SSE 通道
    const task2 = makeSseTask()
    mockTaro.request.mockImplementation(() => task2)
    await regen?.trigger('tap')
    await flushPromises()

    expect(mockTaro.request).toHaveBeenCalledTimes(2)
    const url = mockTaro.request.mock.calls[1][0]?.url as string
    expect(url).toContain(`message=${encodeURIComponent('第二问')}`)
    expect(url).toContain('sessionId=s1')
    // 生成中不再提供重新生成入口
    expect(wrapper.findAll('.ai-msg__action').some((a) => a.text() === '重新生成')).toBe(false)

    task2.__emit(sseEvent('第二版回答'))
    task2.__finish(200)
    await flushPromises()

    // 气泡被替换而非追加（仍 4 条），内容更新
    const bubbles = wrapper.findAll('.ai-msg')
    expect(bubbles).toHaveLength(4)
    expect(bubbles[bubbles.length - 1].text()).toContain('第二版回答')
    expect(bubbles[bubbles.length - 1].text()).not.toContain('第一版回答')
  })

  it('P1-3: bot 消息操作区"复制"写入剪贴板；用户消息无操作区；欢迎语不提供复制', async () => {
    const task = makeSseTask()
    mockTaro.request.mockImplementation(() => task)
    const wrapper = await mountPage()
    await flushPromises()

    // 历史恢复: user + bot，均非欢迎语
    const bubbles = wrapper.findAll('.ai-msg')
    expect(bubbles[bubbles.length - 1].find('.ai-msg__action').exists()).toBe(true)
    expect(bubbles[0].find('.ai-msg__action').exists()).toBe(false) // user 气泡无操作区

    await bubbles[bubbles.length - 1].find('.ai-msg__action').trigger('tap')
    expect(mockTaro.setClipboardData).toHaveBeenCalled()
    expect(mockTaro.setClipboardData.mock.calls[0][0]?.data).toBe('第一答')
  })

  it('V5-R2-F10: 复制失败不再静默 — fail 回调给出 toast 提示', async () => {
    // 本用例临时让剪贴板写入走 fail 分支（部分平台超长内容会失败）
    const successOnly = (opts: { data?: string; success?: () => void }) => opts?.success?.()
    mockTaro.setClipboardData.mockImplementation(
      (opts: { data?: string; success?: () => void; fail?: () => void }) => opts?.fail?.(),
    )
    try {
      const task = makeSseTask()
      mockTaro.request.mockImplementation(() => task)
      const wrapper = await mountPage()
      await flushPromises()

      const bubbles = wrapper.findAll('.ai-msg')
      mockTaro.showToast.mockClear()
      await bubbles[bubbles.length - 1].find('.ai-msg__action').trigger('tap')

      expect(mockTaro.showToast).toHaveBeenCalledTimes(1)
      expect((mockTaro.showToast.mock.calls[0][0] as { title: string }).title).toBe('复制失败，内容可能过长')
    } finally {
      mockTaro.setClipboardData.mockImplementation(successOnly)
    }
  })

  it('P1-3: 欢迎语（无前置提问）不显示重新生成/复制', async () => {
    mockListSessions.mockResolvedValue({ records: [], total: 0 })
    mockListMessages.mockResolvedValue([])
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.findAll('.ai-msg__action')).toHaveLength(0)
  })

  it('P1-1: 生成中禁用会话切换/新建/删除', async () => {
    const task = makeSseTask()
    mockTaro.request.mockImplementation(() => task)
    const wrapper = await mountPage()
    await flushPromises()

    await wrapper.find('input').setValue('第四问')
    await (await findBtnByText(wrapper, '发送'))?.trigger('tap')
    await flushPromises()

    const newBtn = await findBtnByText(wrapper, '新对话')
    await newBtn?.trigger('tap')
    expect(mockCreateSession).not.toHaveBeenCalled()
    expect(mockTaro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '生成中，请先停止' }))

    // 收尾，避免 onUnmounted 之外的悬挂状态
    task.__finish(200)
    await flushPromises()
  })
})
