import { readFileSync } from 'node:fs'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, contentApi, clientApi } = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    navigateBack: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(),
    useReachBottom: vi.fn(),
    useDidShow: vi.fn(),
  },
  contentApi: {
    myContentsPager: vi.fn(),
    submitMyContent: vi.fn(),
    getMyContent: vi.fn(),
    updateContent: vi.fn(),
    listMyAppeals: vi.fn(),
    createAppeal: vi.fn(),
  },
  clientApi: {
    generateIdempotencyKey: vi.fn(() => 'test-idem-key-0001'),
    currentAccessToken: vi.fn(),
    lifecycleListeners: new Set<(event: 'saved' | 'cleared') => void>(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom, useDidShow: taro.useDidShow }))
vi.mock('../../services/api/content', () => contentApi)
// 部分替换：只固定幂等键生成，其余（V2ApiError/CursorPager 等）保持真实实现——
// describePageError 的错误分类依赖真实 V2ApiError。
vi.mock('../../services/api/client', async (importOriginal) => ({
  ...(await importOriginal<Record<string, unknown>>()),
  generateIdempotencyKey: clientApi.generateIdempotencyKey,
  currentAccessToken: clientApi.currentAccessToken,
  onTokensLifecycle: (listener: (event: 'saved' | 'cleared') => void) => {
    clientApi.lifecycleListeners.add(listener)
    return () => clientApi.lifecycleListeners.delete(listener)
  },
}))

function accessToken(account = 'author-a', school = 'school-a', nonce = 'first'): string {
  return `h.${btoa(JSON.stringify({ sub: account, sid: `session-${account}`, tnl: school, jti: nonce }))}.sig`
}

function changeSession(account: string, school: string, nonce = 'changed'): void {
  clientApi.currentAccessToken.mockReturnValue(accessToken(account, school, nonce))
  for (const listener of clientApi.lifecycleListeners) listener('saved')
}

function item(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'c-1',
    kind: 'POST',
    status: 'DRAFT',
    title: '我的第一条帖子',
    summary: '正文摘要',
    rejectReason: '含违规词，请修改后重提',
    createdAt: '2026-10-30T08:00:00Z',
    revision: 2,
    canResubmit: true,
    ...overrides,
  }
}

function pager(items: Record<string, unknown>[], hasMore = false): { next: ReturnType<typeof vi.fn> } {
  return { next: vi.fn().mockResolvedValue({ items, hasMore }) }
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
  clientApi.lifecycleListeners.clear()
  clientApi.currentAccessToken.mockReturnValue(accessToken())
  contentApi.myContentsPager.mockImplementation(() => pager([item()]))
  contentApi.submitMyContent.mockResolvedValue({ id: 'c-1', state: 'UNDER_REVIEW' })
  contentApi.getMyContent.mockResolvedValue({ ...item(), body: '完整正文'.repeat(100) })
  contentApi.updateContent.mockResolvedValue({ id: 'c-1', version: 3 })
  let key = 0
  clientApi.generateIdempotencyKey.mockImplementation(() => `test-idem-key-${++key}`)
  // 申诉列表默认空页（chip/按钮按无申诉态渲染）；generateIdempotencyKey 在 hoisted 里已给常量
  contentApi.listMyAppeals.mockResolvedValue({ items: [], hasMore: false, nextCursor: null })
})

describe('v2 我的帖子（作者中心）', () => {
  it('展示标题/状态/驳回原因，DRAFT 提供重新提交入口', async () => {
    const wrapper = await mountPage()

    expect(contentApi.myContentsPager).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.text()).toContain('我的帖子')
    expect(wrapper.text()).toContain('我的第一条帖子')
    expect(wrapper.text()).toContain('草稿')
    expect(wrapper.text()).toContain('帖子')
    expect(wrapper.text()).toContain('含违规词，请修改后重提')
    expect(wrapper.find('.v2-my-posts__btn--primary').exists()).toBe(true)
    wrapper.unmount()
  })

  it('内容类型按真实 MyContentKind 渲染中文标签，不显示英文原值', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-lf', kind: 'LOST_AND_FOUND', status: 'PUBLISHED', canResubmit: false }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('失物招领')
    expect(wrapper.text()).not.toContain('LOST_AND_FOUND')
    wrapper.unmount()
  })

  it('匿名角标（§3.4）：MyContent.anonymous=true 出「匿名」标；缺省（旧服务端）不渲染', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-anon', anonymous: true }),
      item({ id: 'c-norm' }),
    ]))
    const wrapper = await mountPage()
    const anonTags = wrapper.findAll('.v2-my-posts__kind--anon')
    expect(anonTags).toHaveLength(1)
    expect(anonTags[0].text()).toBe('匿名')
    wrapper.unmount()
  })

  it('修改后重投先读取本人完整长文，保存标题正文后沿原ID送审且不带mediaIds/topicIds', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    expect(contentApi.getMyContent).toHaveBeenCalledWith('c-1')
    expect(contentApi.submitMyContent).not.toHaveBeenCalled()
    expect(wrapper.find('.v2-my-posts__edit-body').element).toHaveProperty('value', '完整正文'.repeat(100))
    await wrapper.find('.v2-my-posts__edit-title').setValue('修改后的标题')
    await wrapper.find('.v2-my-posts__edit-body').setValue('修改后的全文'.repeat(100))
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.updateContent).toHaveBeenCalledWith('c-1', {
      title: '修改后的标题', body: '修改后的全文'.repeat(100), expectedVersion: 2,
    }, { idempotencyKey: 'test-idem-key-1', skipRetry: true })
    expect(contentApi.submitMyContent).toHaveBeenCalledWith('c-1', { idempotencyKey: 'test-idem-key-2', skipRetry: true })
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已提交审核' }))
    expect(contentApi.myContentsPager).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('历史200字标题原样读取，正文单独修改时PATCH缺席未变标题，不放宽新标题120字规则', async () => {
    const title = '旧'.repeat(200)
    contentApi.getMyContent.mockResolvedValueOnce({ ...item(), title, body: '完整旧正文'.repeat(100) })
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-title').element).toHaveProperty('value', title)
    await wrapper.find('.v2-my-posts__edit-title').setValue('新'.repeat(121))
    expect(wrapper.find('.v2-my-posts__edit-submit').attributes('disabled')).toBeDefined()
    await wrapper.find('.v2-my-posts__edit-title').setValue(title)
    await wrapper.find('.v2-my-posts__edit-body').setValue('仅更新全文'.repeat(100))
    expect(wrapper.find('.v2-my-posts__edit-submit').attributes('disabled')).toBeUndefined()
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.updateContent).toHaveBeenCalledWith('c-1', {
      body: '仅更新全文'.repeat(100), expectedVersion: 2,
    }, expect.anything())
    wrapper.unmount()
  })

  it('PATCH未知结果保留全文，重试沿同载荷同键且成功后才送审', async () => {
    contentApi.updateContent.mockRejectedValueOnce(new Error('network lost'))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-body').setValue('网络失败仍保留'.repeat(100))
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-body').element).toHaveProperty('value', '网络失败仍保留'.repeat(100))
    expect(contentApi.submitMyContent).not.toHaveBeenCalled()
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.updateContent.mock.calls[1]).toEqual(contentApi.updateContent.mock.calls[0])
    expect(contentApi.submitMyContent).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('保存超时后遇409处理中沿原键原载荷再试，不转版本冲突或产生新写入', async () => {
    contentApi.updateContent.mockRejectedValueOnce(new Error('network timeout'))
      .mockRejectedValueOnce(Object.assign(new Error('processing'), { httpStatus: 409, code: 'IDEMPOTENT_REPLAY', number: 40001 }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-body').setValue('请求尚在处理的完整正文'.repeat(100))
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('仍在处理中')
    expect(wrapper.find('.v2-my-posts__edit-refresh').exists()).toBe(false)
    expect(wrapper.find('.v2-my-posts__edit-body').element).toHaveProperty('value', '请求尚在处理的完整正文'.repeat(100))
    expect(contentApi.submitMyContent).not.toHaveBeenCalled()
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.updateContent).toHaveBeenCalledTimes(3)
    expect(contentApi.updateContent.mock.calls[1]).toEqual(contentApi.updateContent.mock.calls[0])
    expect(contentApi.updateContent.mock.calls[2]).toEqual(contentApi.updateContent.mock.calls[0])
    expect(contentApi.submitMyContent).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('20k全文冲突对照与编辑及操作按钮位于明确限高的scroll-view中', async () => {
    contentApi.updateContent.mockRejectedValueOnce(Object.assign(new Error('conflict'), { httpStatus: 409, code: 'OPTIMISTIC_LOCK_CONFLICT' }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    contentApi.getMyContent.mockResolvedValueOnce({ ...item(), body: '长'.repeat(20000), revision: 6 })
    await wrapper.find('.v2-my-posts__edit-refresh').trigger('tap')
    await flushPromises()
    const scroll = wrapper.find('.v2-my-posts__edit-scroll')
    expect(scroll.exists()).toBe(true)
    expect(scroll.attributes('scroll-y')).toBe('true')
    expect(scroll.find('.v2-my-posts__latest').text()).toContain('长'.repeat(20000))
    expect(scroll.find('.v2-my-posts__edit-body').exists()).toBe(true)
    expect(scroll.find('.v2-my-posts__edit-submit').exists()).toBe(true)
    const source = readFileSync('src/v2/pages/my-posts/index.vue', 'utf8')
    expect(source).toMatch(/&__edit-scroll\s*\{[^}]*height:\s*65vh/)
    expect(source).toMatch(/&__edit-scroll\s*\{[^}]*max-height:\s*900rpx/)
    wrapper.unmount()
  })

  it('PATCH409保留编辑并解释冲突，不送审；可显式读最新版本后保留文本再保存', async () => {
    contentApi.updateContent.mockRejectedValueOnce(Object.assign(new Error('conflict'), { httpStatus: 409, code: 'OPTIMISTIC_LOCK_CONFLICT' }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-body').setValue('我的修改不能丢')
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-body').element).toHaveProperty('value', '我的修改不能丢')
    expect(wrapper.text()).toContain('内容已更新')
    expect(contentApi.submitMyContent).not.toHaveBeenCalled()
    contentApi.getMyContent.mockResolvedValueOnce({ ...item(), body: '别人最新版本', revision: 6 })
    await wrapper.find('.v2-my-posts__edit-refresh').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('别人最新版本')
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.updateContent.mock.calls[1][1]).toEqual(expect.objectContaining({ body: '我的修改不能丢', expectedVersion: 6 }))
    wrapper.unmount()
  })

  it('未知送审结果重放时若已被驳回，如实提示当前草稿而非宣称刚提交审核', async () => {
    contentApi.submitMyContent.mockResolvedValueOnce({ id: 'c-1', state: 'DRAFT' })
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '请求已处理，请查看最新审核结果' }))
    wrapper.unmount()
  })

  it('保存被拒绝保留标题全文，不直接送审', async () => {
    contentApi.updateContent.mockRejectedValueOnce(Object.assign(new Error('forbidden'), { httpStatus: 403 }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-title').setValue('作者未丢的标题')
    await wrapper.find('.v2-my-posts__edit-body').setValue('被拒绝后仍保留的全文'.repeat(50))
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-body').element).toHaveProperty('value', '被拒绝后仍保留的全文'.repeat(50))
    expect(wrapper.find('.v2-my-posts__edit-title').element).toHaveProperty('value', '作者未丢的标题')
    expect(contentApi.submitMyContent).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('重新提交失败')
    wrapper.unmount()
  })

  it('读取本人全文失败不退回摘要编辑，不直接送审', async () => {
    contentApi.getMyContent.mockRejectedValueOnce(new Error('denied'))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-body').exists()).toBe(false)
    expect(contentApi.submitMyContent).not.toHaveBeenCalled()
    expect(contentApi.updateContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('同账号切校时清除A列表和编辑，A本人全文慢返回不得在B打开', async () => {
    let resolve!: (value: unknown) => void
    contentApi.getMyContent.mockImplementationOnce(() => new Promise((done) => { resolve = done }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    contentApi.myContentsPager.mockImplementation(() => pager([item({ id: 'b-post', title: 'B学校帖子', summary: 'B校摘要' })]))
    changeSession('author-a', 'school-b')
    await flushPromises()
    resolve({ ...item(), body: 'A学校隐私全文'.repeat(100) })
    await flushPromises()
    expect(wrapper.text()).toContain('B学校帖子')
    expect(wrapper.text()).not.toContain('我的第一条帖子')
    expect(wrapper.find('.v2-my-posts__edit-body').exists()).toBe(false)
    expect(contentApi.submitMyContent).not.toHaveBeenCalled()
    wrapper.unmount()
    expect(clientApi.lifecycleListeners.size).toBe(0)
  })

  it('换账号时清除A输入和Map，A保存慢回包不得继续用B身份送审', async () => {
    let resolve!: (value: unknown) => void
    contentApi.updateContent.mockImplementationOnce(() => new Promise((done) => { resolve = done }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-body').setValue('A账号本地未公开修改')
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    contentApi.myContentsPager.mockImplementation(() => pager([item({ id: 'b-post', title: 'B账号帖子' })]))
    changeSession('author-b', 'school-a')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-body').exists()).toBe(false)
    resolve({ id: 'c-1', version: 3 })
    await flushPromises()
    expect(contentApi.submitMyContent).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('B账号帖子')
    contentApi.getMyContent.mockResolvedValueOnce({ ...item({ id: 'b-post' }), body: 'B账号完整正文' })
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-body').element).toHaveProperty('value', 'B账号完整正文')
    wrapper.unmount()
  })

  it('同账号同学校刷新token保留作者输入，不误清理成换号', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-body').setValue('刷新前保留的作者修改')
    changeSession('author-a', 'school-a', 'rotated')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-body').element).toHaveProperty('value', '刷新前保留的作者修改')
    expect(contentApi.myContentsPager).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('审核截止和过审预约发布时间来自真实回执，旧记录缺字段不伪造', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ status: 'UNDER_REVIEW', canResubmit: false, reviewDueAt: '2026-11-30T06:00:00Z', scheduledAt: '2026-12-01T05:00:00Z', reviewApproved: false }),
      item({ id: 'scheduled', status: 'UNDER_REVIEW', canResubmit: false, scheduledAt: '2026-12-01T05:00:00Z', publishAt: '2026-12-01T05:00:00Z', reviewApproved: true }),
      item({ id: 'legacy', status: 'UNDER_REVIEW', canResubmit: false }),
    ]))
    const wrapper = await mountPage()
    const cards = wrapper.findAll('.v2-my-posts__card')
    expect(cards[0].text()).toContain('审核截止')
    expect(cards[0].text()).toContain('2026-11-30 06:00')
    expect(cards[1].text()).toContain('审核通过，待发布')
    expect(cards[1].text()).toContain('预计公开')
    expect(cards[1].text()).toContain('2026-12-01 05:00')
    expect(cards[2].find('.v2-my-posts__receipt').exists()).toBe(false)
    wrapper.unmount()
  })

  it('空态：没有帖子时如实展示，不渲染卡片', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([]))
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('还没有帖子')
    expect(wrapper.find('.v2-my-posts__card').exists()).toBe(false)
    wrapper.unmount()
  })

  it('已发布内容不显示重新提交按钮', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-2', status: 'PUBLISHED', rejectReason: null, canResubmit: false }),
    ]))
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('已发布')
    expect(wrapper.find('.v2-my-posts__btn--primary').exists()).toBe(false)
    wrapper.unmount()
  })
})

describe('v2 我的帖子 · 分支补齐', () => {
  it('未知 kind/status 原样直出，不吞成空白', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-x', kind: 'MYSTERY', status: 'WEIRD' }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('MYSTERY')
    expect(wrapper.text()).toContain('WEIRD')
    wrapper.unmount()
  })

  it('没有标题的帖子显示「无标题」，不留空行', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-noTitle', title: '' }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('无标题')
    wrapper.unmount()
  })

  it('还有下一页：footer 给「加载更多」，点击后追加并收敛到「没有更多了」', async () => {
    let call = 0
    contentApi.myContentsPager.mockImplementation(() => ({
      next: vi.fn(() => Promise.resolve(call++ === 0
        ? { items: [item({ id: 'c-p1' })], hasMore: true }
        : { items: [item({ id: 'c-p2', title: '第二条' })], hasMore: false })),
    }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('加载更多')
    await wrapper.find('.feige-more').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('第二条')
    expect(wrapper.text()).toContain('没有更多了')
    wrapper.unmount()
  })

  it('加载更多失败：显示「重试」，再点成功后追加', async () => {
    let call = 0
    contentApi.myContentsPager.mockImplementation(() => ({
      next: vi.fn(() => {
        call += 1
        if (call === 1) return Promise.resolve({ items: [item({ id: 'c-q1' })], hasMore: true })
        if (call === 2) return Promise.reject(new Error('flaky'))
        return Promise.resolve({ items: [item({ id: 'c-q2', title: '补上了' })], hasMore: false })
      }),
    }))
    const wrapper = await mountPage()
    await wrapper.find('.feige-more').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.feige-more--error').exists()).toBe(true)
    await wrapper.find('.feige-more--error').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('补上了')
    wrapper.unmount()
  })

  it('重新提交失败：toast 如实说失败，不把失败当成功', async () => {
    contentApi.submitMyContent.mockRejectedValueOnce(new Error('审核服务不可用'))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__edit-body').element).toHaveProperty('value', '完整正文'.repeat(100))
    expect(wrapper.text()).toContain('重新提交失败')
    const firstSubmit = contentApi.submitMyContent.mock.calls[0]
    await wrapper.find('.v2-my-posts__edit-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.updateContent).toHaveBeenCalledTimes(1)
    expect(contentApi.submitMyContent.mock.calls[1]).toEqual(firstSubmit)
    wrapper.unmount()
  })
})

describe('v2 我的帖子 · 申诉（W2-I-P1-002）', () => {
  it('HIDDEN 帖子给「申诉」按钮；提交后按钮转为 OPEN chip，重复提交不再出现按钮', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([item({ id: 'c-h1', status: 'HIDDEN' })]))
    contentApi.createAppeal.mockResolvedValue({
      id: 'ap-1', targetType: 'CONTENT', targetId: 'c-h1', appellantId: 'a-1',
      originalState: 'HIDDEN', reason: '不该下架', status: 'OPEN', dueAt: '2026-11-23T00:00:00Z',
      createdAt: '2026-11-16T00:00:00Z',
    })
    const wrapper = await mountPage()

    const appealBtn = wrapper.findAll('button').find((b) => b.text() === '申诉')
    expect(appealBtn, 'HIDDEN 帖子必须给申诉入口').toBeTruthy()
    await appealBtn!.trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-my-posts__appeal-input').exists()).toBe(true)

    await wrapper.find('.v2-my-posts__appeal-input').setValue('这条内容没有违规，请复核')
    await wrapper.find('.v2-my-posts__appeal-submit').trigger('tap')
    await flushPromises()

    expect(contentApi.createAppeal).toHaveBeenCalledWith(
      { targetType: 'CONTENT', targetId: 'c-h1', reason: '这条内容没有违规，请复核' },
      expect.objectContaining({ idempotencyKey: 'test-idem-key-1' }),
    )
    expect(wrapper.text()).toContain('申诉复核中')
    expect(wrapper.findAll('button').some((b) => b.text() === '申诉'))
      .toBe(false)
    wrapper.unmount()
  })

  it('已有裁决的申诉以 chip 呈现结论，不再给申诉按钮', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([item({ id: 'c-h2', status: 'HIDDEN' })]))
    contentApi.listMyAppeals.mockResolvedValue({
      items: [{
        id: 'ap-2', targetType: 'CONTENT', targetId: 'c-h2', appellantId: 'a-1',
        originalState: 'HIDDEN', reason: '不该下架', status: 'REJECTED',
        decisionReason: '维持原判：确认违规', dueAt: '2026-11-23T00:00:00Z', createdAt: '2026-11-16T00:00:00Z',
      }],
      hasMore: false, nextCursor: null,
    })
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('维持原判')
    expect(wrapper.findAll('button').some((b) => b.text() === '申诉')).toBe(false)
    wrapper.unmount()
  })
})