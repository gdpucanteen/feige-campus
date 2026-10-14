/**
 * V2 内容详情页用例：受限占位（accessGranted=false）不展示正文、学生认证家族错误码、评论游标翻页、
 * 互动栏（点赞/收藏/转发/举报）、评论发表与楼中楼回复、作者区（主页/关注/私信）、本人编辑（409）与删除、媒体渲染。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
import { resetReactionKindSettings } from '../shared/reaction-kinds'

const { taro, identity, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    showActionSheet: vi.fn(),
    pageScrollTo: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    redirectTo: vi.fn(),
    switchTab: vi.fn(),
    chooseMedia: vi.fn(),
  },
  identity: { me: vi.fn() },
  contentApi: {
    CONTENT_PATHS: { collection: '/api/v2/contents' },
    getContent: vi.fn(),
    contentThreadPager: vi.fn(),
    votePoll: vi.fn(),
    getMediaDownloadUrl: vi.fn(),
    listComments: vi.fn(),
    listCommentReplies: vi.fn(),
    deleteComment: vi.fn(),
    removeReaction: vi.fn(),
    react: vi.fn(),
    createComment: vi.fn(),
    replyToComment: vi.fn(),
    reportContent: vi.fn(),
    reportComment: vi.fn(),
    listFavoriteFolders: vi.fn(),
    createFavoriteFolder: vi.fn(),
    addFavoriteItem: vi.fn(),
    repostContent: vi.fn(),
    updateContent: vi.fn(),
    deleteContent: vi.fn(),
    setFollow: vi.fn(),
    createDmConversation: vi.fn(),
    listReactionActors: vi.fn(),
    getForumSettingsClient: vi.fn(),
  },
}))

const share = vi.hoisted(() => ({
  buildShareLink: vi.fn(() => 'https://h5.example.test/v2/pages/content-detail/index?id=ct-1'),
  copyText: vi.fn(() => Promise.resolve({ copied: true })),
  copyFailureHint: vi.fn(() => '复制失败，请长按选择文本'),
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useShareAppMessage: vi.fn() }))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../shared/share-link', () => ({ buildShareLink: share.buildShareLink }))
vi.mock('../../shared/clipboard', () => ({ copyText: share.copyText, copyFailureHint: share.copyFailureHint }))

const mediaApi = vi.hoisted(() => ({ uploadMediaFile: vi.fn() }))
vi.mock('../../services/api/media', () => mediaApi)

function apiError(code: string, message: string, httpStatus = 403): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus,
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
    version: 3,
    author: {
      authorId: 'a-1',
      handle: '同学A',
      verification: 'VERIFIED',
    },
    stats: { reactionCount: 2, commentCount: 1, repostCount: 0 },
    createdAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

function comment(id: string, body = ''): Record<string, unknown> {
  return {
    id,
    contentId: 'ct-1',
    body,
    author: { authorId: 'a-2', handle: '同学B', verification: 'VERIFIED' },
    createdAt: '2026-09-19T09:00:00Z',
  }
}

function emptyComments(): { items: never[]; nextCursor: null; hasMore: boolean } {
  return { items: [], nextCursor: null, hasMore: false }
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
  identity.me.mockResolvedValue({ userId: 'self-1', nickname: '本人' })
  contentApi.listComments.mockResolvedValue(emptyComments())
  contentApi.listCommentReplies.mockResolvedValue(emptyComments())
  // 串文链（V60 串文 v1）：默认空链，串用例自行覆盖
  contentApi.contentThreadPager.mockReturnValue({
    next: () => Promise.resolve({ items: [], hasMore: false }),
  })
  // 论坛设置 client 键：默认空值 → loader 按全默认降级（五档可见、主档 LIKE）。
  // loader 是模块级单例，先重置缓存，防止前一用例的档位配置泄漏进后续用例。
  resetReactionKindSettings()
  contentApi.getForumSettingsClient.mockResolvedValue({ values: {} })
})

describe('v2 内容详情页', () => {
  it('F1-g：主动作与信息流卡片统一为「赞 / 评论 / 转发 / 分享」四键，分享键复制链接', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const acts = wrapper.findAll('.v2-detail__act')
    expect(acts).toHaveLength(4)
    expect(wrapper.find('.v2-detail__share-btn').exists()).toBe(true)

    await wrapper.find('.v2-detail__share-btn').trigger('tap')
    await flushPromises()
    expect(share.buildShareLink).toHaveBeenCalledWith('/v2/pages/content-detail/index?id=ct-1')
    expect(share.copyText).toHaveBeenCalledWith('https://h5.example.test/v2/pages/content-detail/index?id=ct-1')
    expect(taro.showToast).toHaveBeenLastCalledWith(expect.objectContaining({ title: '链接已复制' }))
    wrapper.unmount()
  })

  it('F1-g：零计数隐藏数字（赞/评论/转发计数为 0 时不渲染数字，不显示假 0）', async () => {
    contentApi.getContent.mockResolvedValue(content({
      stats: { viewCount: 0, commentCount: 0, reactionCount: 0, repostCount: 0 },
    }))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.findAll('.v2-detail__act-count')).toHaveLength(0)
    // 非作者也看不到「查看赞过」入口（计数 0 时该入口本就不存在）
    expect(wrapper.text()).not.toContain('查看赞过')
    wrapper.unmount()
  })

  it('档位设置（B7-2）：面板按 reaction.publicKinds 收敛、tap 走 reaction.primaryKind', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.getForumSettingsClient.mockResolvedValue({
      values: { 'reaction.publicKinds': 'AGREE,INSIGHTFUL', 'reaction.primaryKind': 'AGREE' },
    })
    contentApi.react.mockResolvedValue({ id: 'rx-agree', targetType: 'CONTENT', targetId: 'ct-1', kind: 'AGREE', totalCounter: 3, createdAt: '2026-09-19T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      panelKinds: Array<{ kind: string }>
      primaryKind: string
      reactionByKind: Record<string, string>
      likeContent: () => Promise<void>
    }
    await flushPromises()
    await flushPromises()
    expect(vm.state).toBe('success')
    // 面板只渲染设置下发的两档（保序），LIKE 被配置排除
    expect(vm.panelKinds.map((entry) => entry.kind)).toEqual(['AGREE', 'INSIGHTFUL'])
    // tap 主档 = AGREE（不是硬编码 LIKE）
    expect(vm.primaryKind).toBe('AGREE')
    await vm.likeContent()
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'ct-1', kind: 'AGREE' })
    expect(vm.reactionByKind.AGREE).toBe('rx-agree')
    wrapper.unmount()
  })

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

  it('评论加载失败只降级评论区并可重试（论坛审查 P1-N6），整页保持 success 态', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '评论区故障', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      commentLoadError: string
      retryComments: () => Promise<void>
    }
    expect(vm.state).toBe('success')
    expect(vm.commentLoadError).toContain('评论区故障')
    expect(wrapper.text()).toContain('点击重试')

    await vm.retryComments()
    expect(vm.commentLoadError).toBe('')
    expect(contentApi.listComments).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('评论超 1000 码点发送前拦截（论坛审查 P1-N8）：不发请求并给出计数提示', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      commentDraft: string
      commentError: string
      submitComment: () => Promise<void>
    }
    vm.commentDraft = '评'.repeat(1001)
    await vm.submitComment()
    expect(contentApi.createComment).not.toHaveBeenCalled()
    expect(vm.commentError).toContain('1000')

    // 1000 码点（含 emoji 代理对）合法：emoji 按字符计
    contentApi.createComment.mockResolvedValue({ id: 'cm-ok', contentId: 'ct-1', body: 'ok', createdAt: '2026-09-20T08:00:00Z' })
    vm.commentDraft = '👍'.repeat(500) + '评'.repeat(500)
    vm.commentError = ''
    await vm.submitComment()
    expect(contentApi.createComment).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('F3 §5.1 第 3 条：未认证导致发表失败 → 错误条「真实原因 + 下一步」，点击进认证页', async () => {
    // 只报原因等于把用户留在死胡同里：能一键抵达的原因必须同时给出口。
    contentApi.getContent.mockResolvedValue(content())
    contentApi.createComment.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '该内容仅对已认证学生可见'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      commentDraft: string
      commentError: string
      composerRemedy: string
      replySheetVisible: boolean
      submitComment: () => Promise<void>
    }
    vm.commentDraft = '想说点什么'
    await vm.submitComment()
    await flushPromises()
    // 原因走家族统一文案（不暴露"内容存在但你看不了"之外的实现细节）
    expect(vm.commentError).toBe('完成学生认证后可查看')
    expect(vm.composerRemedy).toBe('去完成学生认证')

    vm.replySheetVisible = true
    await flushPromises()
    const remedy = wrapper.find('.v2-detail__composer-remedy')
    expect(remedy.exists()).toBe(true)
    expect(remedy.text()).toBe('去完成学生认证')
    await remedy.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    wrapper.unmount()
  })

  it('F3 §5.1 第 3 条：会话失效 → 出口是「去登录」；楼中楼回复失败走同一套', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-1', '第一条')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      commentDraft: string
      commentError: string
      replyDraft: string
      replyError: string
      composerRemedy: string
      beginReply: (comment: { id: string; author?: { handle?: string } }) => void
      submitComment: () => Promise<void>
      submitReply: () => Promise<void>
    }
    contentApi.createComment.mockRejectedValue(apiError('AUTH_TOKEN_EXPIRED', '登录已过期，请重新登录', 401))
    vm.commentDraft = '冒个泡'
    await vm.submitComment()
    expect(vm.commentError).toBe('登录已过期，请重新登录')
    expect(vm.composerRemedy).toBe('去登录')

    // 回复路径是第二个写入点：只改一处的话这里会漏
    contentApi.replyToComment.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '该内容仅对已认证学生可见'))
    vm.beginReply(vm.comments[0])
    vm.replyDraft = '回复内容'
    await vm.submitReply()
    expect(vm.replyError).toBe('完成学生认证后可查看')
    expect(vm.composerRemedy).toBe('去完成学生认证')
    wrapper.unmount()
  })

  it('F3 §5.1 第 3 条：应用内无处可去的原因如实不给出口（拉黑/停用/网络）', async () => {
    // 给一个点不动的按钮比不给更糟：拉黑关系、账号停用没有对应页面，硬跳只会再撞一次墙。
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      commentDraft: string
      commentError: string
      composerRemedy: string
      replySheetVisible: boolean
      submitComment: () => Promise<void>
    }
    for (const [code, message] of [
      ['USER_BLOCKED', '拉黑关系生效中，无法进行该操作'],
      ['ACCOUNT_DISABLED', '账号已停用，不能发表评论'],
      ['ACCESS_DENIED', '当前身份不能在该内容下发言'],
    ] as const) {
      contentApi.createComment.mockRejectedValueOnce(apiError(code, message))
      vm.commentDraft = '再试一次'
      await vm.submitComment()
      // 真实原因照服务端下发，不是客户端替它编一句话
      expect(vm.commentError).toBe(message)
      expect(vm.composerRemedy).toBe('')
    }
    vm.replySheetVisible = true
    await flushPromises()
    expect(wrapper.find('.v2-detail__composer-errorbar').exists()).toBe(true)
    expect(wrapper.find('.v2-detail__composer-remedy').exists()).toBe(false)
    wrapper.unmount()
  })

  it('F3 §5.1 第 3 条：出口与文案同源同清——上一轮的认证引导不会挂在本轮的超长校验错误旁', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.createComment.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '该内容仅对已认证学生可见'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      commentDraft: string
      commentError: string
      composerRemedy: string
      replySheetVisible: boolean
      submitComment: () => Promise<void>
    }
    vm.commentDraft = '想说点什么'
    await vm.submitComment()
    expect(vm.composerRemedy).toBe('去完成学生认证')

    // 本轮错误是本地校验（还没发请求）：出口必须跟着清掉
    vm.commentDraft = '评'.repeat(1001)
    await vm.submitComment()
    expect(vm.commentError).toContain('1000')
    expect(vm.composerRemedy).toBe('')
    vm.replySheetVisible = true
    await flushPromises()
    expect(wrapper.find('.v2-detail__composer-remedy').exists()).toBe(false)
    wrapper.unmount()
  })

  it('F3 §5.3 验收：评论写入超时后安全重试——同载荷复用幂等键、改载荷换键、成功即释放', async () => {
    // 验收原文：「评论写入超时后安全重试，不出现双评论或错误计数」。
    // 幂等键的三个不变量缺一不可：少一个就是"重试变成第二条"或"改完再发被当成重放被吞"。
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      commentSort: string
      commentDraft: string
      commentError: string
      comments: Array<{ id: string }>
      content: { stats?: { commentCount?: number } } | null
      submitComment: () => Promise<void>
    }
    // 排序口径**显式**钉在 NEWEST：本用例的主题是幂等键，不该被"热门序不就地插入"
    // 这类与幂等无关的口径变化带红（验收要求的"不出现双评论"按列表条目数与该断言即可证）。
    vm.commentSort = 'NEWEST'
    const keyOf = (index: number): string =>
      (contentApi.createComment.mock.calls[index] as unknown as [string, unknown, { idempotencyKey: string }])[2].idempotencyKey
    /** 「不出现双评论」的本义：每条只落一次——按条目数与去重后数量一起判，不依赖落点顺序。 */
    const expectNoDuplicate = (): void => {
      const ids = vm.comments.map((item) => item.id)
      expect(new Set(ids).size).toBe(ids.length)
    }

    // ① 超时：没写成就是没写成——报网络原因，且草稿不被清（用户还得能原样重试）
    contentApi.createComment.mockRejectedValueOnce(new NetworkError('request:fail timeout'))
    vm.commentDraft = '甲'
    await vm.submitComment()
    expect(vm.commentError).toBe('网络不稳定，请检查网络后重试')
    expect(vm.commentDraft).toBe('甲')
    // 计数不动 = 「不出现错误计数」（乐观 +1 后再回滚也属于这里，但根本不该乐观）
    expect(vm.comments).toHaveLength(0)
    expect(vm.content?.stats?.commentCount).toBe(1)

    // ② 失败后**改载荷**再发：旧键此时仍握在手里，必须换新键——否则新内容被吸进旧请求的结果
    contentApi.createComment.mockRejectedValueOnce(new NetworkError('request:fail timeout'))
    vm.commentDraft = '乙'
    await vm.submitComment()
    expect(keyOf(1)).not.toBe(keyOf(0))
    expect(vm.content?.stats?.commentCount).toBe(1)

    // ③ 原样重试（同一把键仍在手）：必须复用——服务端按首次结果重放，绝不会变出第二条
    contentApi.createComment.mockResolvedValueOnce(comment('cm-1', '乙'))
    await vm.submitComment()
    expect(contentApi.createComment).toHaveBeenCalledTimes(3)
    expect(keyOf(2)).toBe(keyOf(1))
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-1'])
    expectNoDuplicate()
    expect(vm.content?.stats?.commentCount).toBe(2)

    // ④ 成功即释放：把同一句话再发一次是**新的一条**，不能被上一轮的键吞掉
    contentApi.createComment.mockResolvedValueOnce(comment('cm-2', '乙'))
    vm.commentDraft = '乙'
    await vm.submitComment()
    expect(keyOf(3)).not.toBe(keyOf(2))
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-2', 'cm-1'])
    expectNoDuplicate()
    wrapper.unmount()
  })

  it('F3 §5.3 验收：翻页边界漂移不产生重复条目也不丢条目（评论与楼中楼两处 Map 合并同口径）', async () => {
    // 两处实现都声明"按 id 去重合并：游标翻页期间有新条目插入时服务端边界会漂移"，
    // 但此前**没有任何用例**钉住它；楼中楼第二页更是完全没被跑过（只有 toggleReplies 拉首页）。
    // 第二页故意返回一个与第一页重叠的 id：不去的实现会把它渲染成两条。
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments
      .mockResolvedValueOnce({
        items: [comment('cm-1', '一'), comment('cm-2', '二')], nextCursor: 'cur-2', hasMore: true,
      })
      .mockResolvedValueOnce({
        items: [comment('cm-2', '二'), comment('cm-3', '三')], nextCursor: null, hasMore: false,
      })
    contentApi.listCommentReplies
      .mockResolvedValueOnce({
        items: [comment('cm-r1', 'r1'), comment('cm-r2', 'r2')], nextCursor: 'rc-2', hasMore: true,
      })
      .mockResolvedValueOnce({
        items: [comment('cm-r2', 'r2'), comment('cm-r3', 'r3')], nextCursor: null, hasMore: false,
      })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      repliesByComment: Record<string, Array<{ id: string }>>
      hasMoreComments: boolean
      loadMoreComments: () => Promise<void>
      toggleReplies: (comment: { id: string }) => Promise<void>
      loadMoreReplies: (comment: { id: string }) => Promise<void>
    }

    // 主游标：重叠的 cm-2 只留一条，新的 cm-3 不能丢（"无重复"与"无漏项"两个方向一起判）
    await vm.loadMoreComments()
    await flushPromises()
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-1', 'cm-2', 'cm-3'])
    expect(vm.hasMoreComments).toBe(false)

    // 楼中楼：同一口径的第二处实现，只修一处会在这里漏
    await vm.toggleReplies({ id: 'cm-1' })
    await flushPromises()
    expect(vm.repliesByComment['cm-1'].map((item) => item.id)).toEqual(['cm-r1', 'cm-r2'])
    await vm.loadMoreReplies({ id: 'cm-1' })
    await flushPromises()
    expect(vm.repliesByComment['cm-1'].map((item) => item.id)).toEqual(['cm-r1', 'cm-r2', 'cm-r3'])
    wrapper.unmount()
  })

  it('F3 §5.3 验收：回复写入超时后同口径（楼中楼是第二对键/快照，只修一处会漏）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-1', '第一条')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      replyDraft: string
      replyError: string
      beginReply: (comment: { id: string; author?: { handle?: string } }) => void
      submitReply: () => Promise<void>
    }
    const keyOf = (index: number): string =>
      (contentApi.replyToComment.mock.calls[index] as unknown as [string, unknown, { idempotencyKey: string }])[2].idempotencyKey
    vm.beginReply(vm.comments[0])
    vm.replyDraft = '回复甲'
    contentApi.replyToComment.mockRejectedValueOnce(new NetworkError('request:fail timeout'))
    await vm.submitReply()
    expect(vm.replyError).toBe('网络不稳定，请检查网络后重试')
    expect(vm.replyDraft).toBe('回复甲')

    // 失败后改内容：旧键仍在手 → 必须换键（与主评论同一条不变量，第二对键/快照也要成立）
    contentApi.replyToComment.mockRejectedValueOnce(new NetworkError('request:fail timeout'))
    vm.replyDraft = '回复乙'
    await vm.submitReply()
    expect(keyOf(1)).not.toBe(keyOf(0))

    // 原样重试：复用同一把键
    contentApi.replyToComment.mockResolvedValueOnce(comment('cm-r1', '回复乙'))
    await vm.submitReply()
    expect(contentApi.replyToComment).toHaveBeenCalledTimes(3)
    expect(keyOf(2)).toBe(keyOf(1))
    // 失败不该把错误留在界面上（成功后清）
    expect(vm.replyError).toBe('')
    wrapper.unmount()
  })

  it('发表评论后就地插入（最新在前），不再整表重拉（论坛审查 P2-19）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-old', '旧评论')], nextCursor: null, hasMore: false })
    contentApi.createComment.mockResolvedValue({ id: 'cm-new', contentId: 'ct-1', body: '新评论', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      commentDraft: string
      submitComment: () => Promise<void>
      comments: Array<{ id: string }>
    }
    const listCallsBefore = (contentApi.listComments as ReturnType<typeof vi.fn>).mock.calls.length
    vm.commentDraft = '新评论'
    await vm.submitComment()
    await flushPromises()
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-new', 'cm-old'])
    expect((contentApi.listComments as ReturnType<typeof vi.fn>).mock.calls.length).toBe(listCallsBefore)
    wrapper.unmount()
  })

  it('内容已删/不存在（410 CONTENT_DELETED、404 RESOURCE_NOT_FOUND）→ 终态「内容不存在或已删除」，不给重试', async () => {
    // 通知/转发/收藏点进的已删内容都会落到这里：410 与 404 都是永久终态，
    // 挂在带重试键的通用错误页上等于让用户按一个必然再失败的按钮。
    contentApi.getContent.mockRejectedValue(apiError('CONTENT_DELETED', '内容已删除', 410))
    const deleted = await mountPage()
    expect((deleted.vm as unknown as { state: string }).state).toBe('empty')
    expect(deleted.text()).toContain('内容不存在或已删除')
    expect(deleted.find('.feige-error-phase').exists()).toBe(false)
    deleted.unmount()

    // 仅按 httpStatus 判、不看码：同族码换名也仍走终态（避免判据绑死某一个字符串）
    contentApi.getContent.mockRejectedValue(apiError('SOMETHING_GONE', '没有了', 404))
    const missing = await mountPage()
    expect((missing.vm as unknown as { state: string }).state).toBe('empty')
    missing.unmount()

    // 对照：非 gone 的错误仍走可重试错误页，别把"网络抖动"也判成"内容没了"
    contentApi.getContent.mockRejectedValue(apiError('INTERNAL_ERROR', '服务异常', 500))
    const transient = await mountPage()
    expect((transient.vm as unknown as { state: string }).state).toBe('error')
    transient.unmount()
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
    contentApi.getContent.mockResolvedValue(content({ title: undefined }))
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
    // 翻页必须沿用首屏的排序口径（论坛 P1-1）：默认热度序，故翻页携带 sort: 'HOTTEST'
    expect(contentApi.listComments).toHaveBeenLastCalledWith('ct-1', { limit: 20, sort: 'HOTTEST', cursor: 'cur-2' })
    wrapper.unmount()
  })

  it('点赞：react 收到 CONTENT/LIKE，计数以服务端 totalCounter 为准', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockResolvedValue({ id: 'r-1', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE', totalCounter: 9, createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { likeContent: () => Promise<void>; content: { stats?: { reactionCount?: number } } | null }
    await vm.likeContent()
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE' })
    expect(vm.content?.stats?.reactionCount).toBe(9)
    wrapper.unmount()
  })

  it('点赞失败 → toast 展示服务端文案，计数不变', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockRejectedValue(apiError('REACTION_DUPLICATE', '已赞过', 409))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { likeContent: () => Promise<void>; content: { stats?: { reactionCount?: number } } | null }
    await vm.likeContent()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已赞过', icon: 'none' })
    expect(vm.content?.stats?.reactionCount).toBe(2)
    wrapper.unmount()
  })

  it('发表一级评论：createComment({body, anonymous:false}) 后刷新评论列表并累加计数', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.createComment.mockResolvedValue({ id: 'cm-new', contentId: 'ct-1', body: '新评论', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      commentDraft: string
      commentSubmitting: boolean
      commentError: string
      comments: { id: string }[]
      content: { stats?: { commentCount?: number } } | null
      submitComment: () => Promise<void>
    }
    vm.commentDraft = '  新评论  '
    await vm.submitComment()
    expect(contentApi.createComment).toHaveBeenCalledWith('ct-1', { body: '新评论', anonymous: false },
      expect.objectContaining({ idempotencyKey: expect.any(String) }))
    expect(vm.commentDraft).toBe('')
    expect(vm.commentError).toBe('')
    expect(vm.content?.stats?.commentCount).toBe(2)
    wrapper.unmount()
  })

  it('回复评论：replyToComment 收到楼中楼目标，成功后收起输入并刷新', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-1', '第一条')], nextCursor: null, hasMore: false })
    contentApi.replyToComment.mockResolvedValue({ id: 'cm-reply', contentId: 'ct-1', parentId: 'cm-1', body: '回复内容', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      replyTarget: { commentId: string } | null
      replyDraft: string
      replyError: string
      beginReply: (comment: { id: string; author?: { handle?: string } }) => void
      submitReply: () => Promise<void>
    }
    vm.beginReply(vm.comments[0])
    expect(vm.replyTarget?.commentId).toBe('cm-1')
    vm.replyDraft = '回复内容'
    await vm.submitReply()
    expect(contentApi.replyToComment).toHaveBeenCalledWith('cm-1', { body: '回复内容', anonymous: false },
      expect.objectContaining({ idempotencyKey: expect.any(String) }))
    expect(vm.replyTarget).toBeNull()
    expect(vm.replyError).toBe('')
    wrapper.unmount()
  })

  it('删除自己的评论：二次确认后 deleteComment，就地换占位并计数-1；他人/已删评论不显示删除入口', async () => {
    // 回归（论坛 P1-7）：此前用户根本删不了自己的评论——领域 delete 用例无任何 REST 入口。
    identity.me.mockResolvedValue({ userId: 'a-2', nickname: '本人' })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [
        { ...comment('cm-own', '我自己的评论'), state: 'PUBLISHED' },
        { ...comment('cm-other', '别人的评论'), author: { authorId: 'a-9', handle: '同学C', verification: 'VERIFIED' }, state: 'PUBLISHED' },
      ],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.deleteComment.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string; body?: string; state?: string }>
      isSelfComment: (c: { author?: { authorId?: string; masked?: boolean }; state?: string }) => boolean
      removeComment: (c: { id: string }) => Promise<void>
    }
    expect(vm.isSelfComment({ author: { authorId: 'a-2' }, state: 'PUBLISHED' })).toBe(true)
    expect(vm.isSelfComment({ author: { authorId: 'a-9' }, state: 'PUBLISHED' })).toBe(false)
    expect(vm.isSelfComment({ author: { authorId: 'a-2' }, state: 'DELETED' })).toBe(false)

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.removeComment({ id: 'cm-own' })
    await flushPromises()
    expect(contentApi.deleteComment).toHaveBeenCalledWith('cm-own')
    expect((vm.comments.find((c) => c.id === 'cm-own') ?? {}).body).toBe('[评论已删除]')
    expect((vm.comments.find((c) => c.id === 'cm-own') ?? {}).state).toBe('DELETED')
    expect((wrapper.vm as unknown as { content: { stats?: { commentCount?: number } } | null }).content?.stats?.commentCount).toBe(0)

    // 取消确认 → 不发请求
    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.removeComment({ id: 'cm-own' })
    expect(contentApi.deleteComment).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('楼中楼：replyCount>0 显示展开入口，toggleReplies 拉取回复就地渲染，再点收起', async () => {    // 回归（论坛 P0-1）：契约此前没有 GET /comments/{id}/replies，回复发得出、读不了。
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '第一条'), replyCount: 2 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockResolvedValue({
      items: [{ ...comment('cm-r1', '这是回复'), parentId: 'cm-1' }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      expandedReplies: Record<string, boolean>
      repliesByComment: Record<string, Array<{ id: string }>>
      toggleReplies: (comment: { id: string }) => Promise<void>
    }
    // Threads 对齐：折叠入口文案为"显示回复"（实测 threads.com，无条数/破折号装饰）
    expect(wrapper.text()).toContain('显示回复')
    await vm.toggleReplies(vm.comments[0])
    await flushPromises()
    expect(contentApi.listCommentReplies).toHaveBeenCalledWith('cm-1', { limit: 20 })
    expect(vm.expandedReplies['cm-1']).toBe(true)
    expect(vm.repliesByComment['cm-1'].map((reply) => reply.id)).toEqual(['cm-r1'])
    expect(wrapper.text()).toContain('这是回复')
    // 并行会话 Threads 式重设计：展开后回复内联渲染，无独立收起按钮

    await vm.toggleReplies(vm.comments[0])
    expect(vm.expandedReplies['cm-1']).toBe(false)
    // 收起不清缓存：再展开命中本地数据，不发第二次请求
    const calls = (contentApi.listCommentReplies as ReturnType<typeof vi.fn>).mock.calls.length
    await vm.toggleReplies(vm.comments[0])
    expect((contentApi.listCommentReplies as ReturnType<typeof vi.fn>).mock.calls.length).toBe(calls)
    wrapper.unmount()
  })

  it('楼中楼动作（Threads 对齐）：回复行自带点赞与回复键；点赞直达 COMMENT 目标，回复键提交目标仍是父楼层且 @ 被回复人', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-1', '主楼层')],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockResolvedValue({
      items: [{
        ...comment('cm-r1', '这是回复'),
        parentId: 'cm-1',
        replyToAuthor: { authorId: 'a-9', handle: '被回复人' },
        reactionCount: 3,
      }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.react.mockResolvedValue({ id: 'rx-r1', targetType: 'COMMENT', targetId: 'cm-r1', kind: 'LIKE', totalCounter: 4, createdAt: '2026-09-19T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      repliesByComment: Record<string, Array<{ id: string; parentId?: string; reactionCount?: number }>>
      toggleReplies: (comment: { id: string }) => Promise<void>
      toggleCommentLike: (comment: { id: string; reactionCount?: number }) => Promise<void>
      commentLikedReactions: Record<string, string>
      openReplyToReply: (floor: { id: string }, reply: { id: string }) => void
      replyTarget: { commentId: string; handle: string; placeholder: string } | null
      replySheetVisible: boolean
    }
    await vm.toggleReplies(vm.comments[0])
    await flushPromises()
    const reply = vm.repliesByComment['cm-1'][0]
    // 回复上的点赞：契约回复即 Comment，react 直达该回复，计数就地收敛（patchComment 覆盖回复列表）
    await vm.toggleCommentLike(reply)
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'COMMENT', targetId: 'cm-r1', kind: 'LIKE' })
    expect(vm.commentLikedReactions['cm-r1']).toBe('rx-r1')
    expect(vm.repliesByComment['cm-1'][0].reactionCount).toBe(4)
    // 回复键：契约评论树两层，提交目标仍是父楼层 cm-1；@ 展示口径取被回复人快照
    vm.openReplyToReply(vm.comments[0], reply)
    expect(vm.replyTarget?.commentId).toBe('cm-1')
    expect(vm.replyTarget?.handle).toBe('被回复人')
    expect(vm.replyTarget?.placeholder).toContain('@被回复人')
    expect(vm.replySheetVisible).toBe(true)
    wrapper.unmount()
  })

  it('楼中楼逻辑（Threads 对齐）：删子回复同步父楼层 replyCount、清零自动收起；评论者可进主页（匿名不跳）；回复条占位带主帖作者名', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '主楼层'), replyCount: 1 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockResolvedValue({
      items: [{ ...comment('cm-r1', '这是回复'), parentId: 'cm-1' }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.deleteComment.mockResolvedValue(undefined)
    taro.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string; replyCount?: number; author?: { authorId?: string; handle?: string } }>
      repliesByComment: Record<string, Array<{ id: string; state?: string }>>
      expandedReplies: Record<string, boolean>
      toggleReplies: (comment: { id: string }) => Promise<void>
      removeComment: (comment: { id: string; parentId?: string }) => Promise<void>
      replyBarPlaceholder: string
      openCommenter: (comment: { author?: { authorId?: string; anonymous?: boolean; masked?: boolean } | null }) => void
    }
    await vm.toggleReplies(vm.comments[0])
    await flushPromises()
    // 占位：主帖作者可展示（Threads "回复{作者名}..." 口径）
    expect(vm.replyBarPlaceholder).toBe('回复 @同学A…')
    // 评论者点头像/昵称进主页；匿名/脱敏作者（别名 ID）不跳
    const navCallsBefore = taro.navigateTo.mock.calls.length
    vm.openCommenter(vm.comments[0])
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=a-2' })
    vm.openCommenter({ author: { authorId: 'alias-1', anonymous: true } })
    expect(taro.navigateTo.mock.calls.length).toBe(navCallsBefore + 1)
    // 删子回复：楼层回复就地软删 + 父楼层 replyCount -1 + 清零自动收起
    await vm.removeComment(vm.repliesByComment['cm-1'][0])
    expect(contentApi.deleteComment).toHaveBeenCalledWith('cm-r1')
    expect(vm.repliesByComment['cm-1'][0].state).toBe('DELETED')
    expect(vm.comments[0].replyCount).toBe(0)
    expect(vm.expandedReplies['cm-1']).toBe(false)
    wrapper.unmount()
  })

  it('评论配图（V64）：附件未就绪拦截提交；全就绪载荷携带 mediaIds，成功后清空附件', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.createComment.mockResolvedValue(comment('cm-new', '带图评论'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      composerDraft: string
      composerMedia: Array<{ key: string; filePath: string; status: string; mediaId?: string }>
      submitComposer: () => Promise<void>
      commentError: string
      composerRemedy: string
    }
    vm.composerDraft = '看图'
    // 先制造一次「带出口」的失败（未认证）：附件未就绪是**本地**校验，
    // 必须把上一轮的"去完成学生认证"清掉，否则按钮会挂在本轮配图错误的文案旁边。
    contentApi.createComment.mockRejectedValueOnce(apiError('STUDENT_VERIFICATION_REQUIRED', '该内容仅对已认证学生可见'))
    await vm.submitComposer()
    expect(vm.composerRemedy).toBe('去完成学生认证')
    // 上传中：拦截（"以为图发了其实没发"的错只在纠纷里暴露）
    vm.composerMedia = [{ key: 'k1', filePath: 'tmp://a.png', status: 'uploading' }]
    await vm.submitComposer()
    await flushPromises()
    expect(contentApi.createComment).toHaveBeenCalledTimes(1)
    expect(vm.composerRemedy).toBe('')
    // 失败：拦截并如实给文案
    vm.composerMedia = [{ key: 'k1', filePath: 'tmp://a.png', status: 'failed' }]
    await vm.submitComposer()
    await flushPromises()
    expect(contentApi.createComment).toHaveBeenCalledTimes(1)
    expect(vm.commentError).toContain('上传失败')
    // 全部就绪：载荷按顺序携带 mediaIds，成功后附件清空（幂等快照随之变化换新键）
    vm.composerMedia = [
      { key: 'k1', filePath: 'tmp://a.png', status: 'done', mediaId: 'md-9' },
      { key: 'k2', filePath: 'tmp://b.png', status: 'done', mediaId: 'md-8' },
    ]
    await vm.submitComposer()
    await flushPromises()
    expect(contentApi.createComment).toHaveBeenCalledWith(
      'ct-1', { body: '看图', anonymous: false, mediaIds: ['md-9', 'md-8'] }, expect.anything())
    expect(vm.composerMedia).toEqual([])
    wrapper.unmount()
  })

  it('评论配图上传链（V64）：选图直传完成态产出载荷；失败可重试/移除；列表配图解析失败落占位', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '带图评论'), mediaIds: ['md-1', 'md-2'] }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.getMediaDownloadUrl
      .mockResolvedValueOnce({ mediaId: 'md-1', url: 'https://cdn.example.com/md-1', expiresAt: '2026-09-20T09:00:00Z' })
      .mockRejectedValueOnce(apiError('MEDIA_NOT_FOUND', '不存在', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string; mediaIds?: string[] }>
      chooseComposerMedia: () => void
      composerMedia: Array<{ key: string; filePath: string; status: string; mediaId?: string; errorText?: string }>
      composerMediaIds: string[] | undefined
      retryComposerMedia: (key: string) => void
      removeComposerMedia: (key: string) => void
    }
    // 读侧：列表配图逐个解析签名链接，失败的缺席（渲染占位，不打断评论区）
    await flushPromises()
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledWith('md-1')
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledWith('md-2')

    // 选图 → 三步直传成功：done 态 + 载荷按顺序产出
    mediaApi.uploadMediaFile.mockReset()
    mediaApi.uploadMediaFile.mockResolvedValueOnce({ id: 'md-new' })
    taro.chooseMedia.mockImplementation((options: { success: (result: object) => void }) => {
      options.success({ tempFiles: [{ tempFilePath: 'tmp://x.png' }] })
    })
    vm.chooseComposerMedia()
    await flushPromises()
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://x.png', purpose: 'CONTENT_IMAGE' })
    expect(vm.composerMedia[0]).toMatchObject({ status: 'done', mediaId: 'md-new' })
    expect(vm.composerMediaIds).toEqual(['md-new'])

    // 直传失败 → errorText 如实标注；重试换队列位重走直传；移除清位
    mediaApi.uploadMediaFile.mockRejectedValueOnce(new Error('boom'))
    taro.chooseMedia.mockImplementation((options: { success: (result: object) => void }) => {
      options.success({ tempFiles: [{ tempFilePath: 'tmp://y.png' }] })
    })
    vm.chooseComposerMedia()
    await flushPromises()
    const failed = vm.composerMedia.find((item) => item.status === 'failed')
    expect(failed?.errorText).toContain('上传失败')
    // 重试 = 移除失败位并换新队列位重走直传：mock 要在触发前排队
    mediaApi.uploadMediaFile.mockResolvedValueOnce({ id: 'md-retry' })
    vm.retryComposerMedia(failed!.key)
    await flushPromises()
    expect(vm.composerMedia.some((item) => item.status === 'failed')).toBe(false)
    expect(vm.composerMedia.some((item) => item.mediaId === 'md-retry')).toBe(true)
    vm.removeComposerMedia(vm.composerMedia[0].key)
    expect(vm.composerMedia.every((item) => item.mediaId !== 'md-new')).toBe(true)
    wrapper.unmount()
  })

  it('回复成功后就地插入并保留已加载分页，不再重拉第一页（论坛审查 P2-1）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '第一条'), replyCount: 2 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.replyToComment.mockResolvedValue({ id: 'cm-reply', contentId: 'ct-1', parentId: 'cm-1', body: '回复内容', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string; replyCount?: number }>
      replyTarget: { commentId: string } | null
      replyDraft: string
      beginReply: (comment: { id: string; author?: { handle?: string } }) => void
      submitReply: () => Promise<void>
      repliesByComment: Record<string, Array<{ id: string }>>
      repliesCursor: Record<string, string | null>
      repliesHasMore: Record<string, boolean>
    }
    // 模拟已展开并翻到第二页的楼层：本地已有 2 条，游标在 cur-2
    vm.repliesByComment['cm-1'] = [{ id: 'cm-r1' }, { id: 'cm-r0' }]
    vm.repliesCursor['cm-1'] = 'cur-2'
    vm.repliesHasMore['cm-1'] = true
    const repliesCallsBefore = (contentApi.listCommentReplies as ReturnType<typeof vi.fn>).mock.calls.length
    const listCallsBefore = (contentApi.listComments as ReturnType<typeof vi.fn>).mock.calls.length

    vm.beginReply(vm.comments[0])
    vm.replyDraft = '回复内容'
    await vm.submitReply()
    await flushPromises()

    expect((vm.comments[0] as unknown as { replyCount?: number }).replyCount).toBe(3)
    expect(vm.replyTarget).toBeNull()
    // 新回复就地插到最前（回复流按 id 倒序 = 最新在前），已加载 2 条与游标/hasMore 原样保留
    expect(vm.repliesByComment['cm-1'].map((reply) => reply.id)).toEqual(['cm-reply', 'cm-r1', 'cm-r0'])
    expect(vm.repliesCursor['cm-1']).toBe('cur-2')
    expect(vm.repliesHasMore['cm-1']).toBe(true)
    expect((contentApi.listCommentReplies as ReturnType<typeof vi.fn>).mock.calls.length).toBe(repliesCallsBefore)
    expect((contentApi.listComments as ReturnType<typeof vi.fn>).mock.calls.length).toBe(listCallsBefore)
    wrapper.unmount()
  })

  it('回复从未展开过的楼层：自动拉取首页，其余回复不锁死（论坛执行计划 B1.4）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '热评'), replyCount: 3 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.replyToComment.mockResolvedValue({ id: 'cm-reply', contentId: 'ct-1', parentId: 'cm-1', body: '回复内容', createdAt: '2026-09-20T08:00:00Z' })
    contentApi.listCommentReplies.mockResolvedValue({
      items: [{ id: 'cm-reply', contentId: 'ct-1', parentId: 'cm-1' }, { id: 'cm-r1', contentId: 'ct-1', parentId: 'cm-1' }],
      nextCursor: 'cur-1',
      hasMore: true,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string; replyCount?: number }>
      replyTarget: { commentId: string } | null
      replyDraft: string
      beginReply: (comment: { id: string; author?: { handle?: string } }) => void
      submitReply: () => Promise<void>
      repliesByComment: Record<string, Array<{ id: string }>>
      repliesCursor: Record<string, string | null>
      repliesHasMore: Record<string, boolean>
    }
    // 楼层从未展开：repliesByComment/repliesCursor/repliesHasMore 均未初始化
    vm.beginReply(vm.comments[0])
    vm.replyDraft = '回复内容'
    await vm.submitReply()
    await flushPromises()

    expect(vm.replyTarget).toBeNull()
    // 自动拉取首页：其余回复不再锁死，"更多回复"入口随 hasMore 出现
    expect((contentApi.listCommentReplies as ReturnType<typeof vi.fn>).mock.calls.length).toBeGreaterThan(0)
    expect(vm.repliesHasMore['cm-1']).toBe(true)
    expect(vm.repliesCursor['cm-1']).toBe('cur-1')
    expect(vm.repliesByComment['cm-1'].map((reply) => reply.id)).toEqual(['cm-reply', 'cm-r1'])
    wrapper.unmount()
  })

  it('楼层回复加载失败：错误态可重试，不误显"暂无回复"（论坛审查 P2-2）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '第一条'), replyCount: 1 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '回复区故障', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      toggleReplies: (comment: { id: string }) => Promise<void>
      repliesError: Record<string, string>
    }
    await vm.toggleReplies(vm.comments[0])
    await flushPromises()
    expect(vm.repliesError['cm-1']).toContain('回复区故障')
    expect(wrapper.text()).toContain('点击重试')
    expect(wrapper.text()).not.toContain('暂无回复')

    // 失败后本地无缓存：收起再展开会重新拉取并恢复
    contentApi.listCommentReplies.mockResolvedValue({ items: [{ ...comment('cm-r1', '恢复') }], nextCursor: null, hasMore: false })
    await vm.toggleReplies(vm.comments[0])
    await vm.toggleReplies(vm.comments[0])
    await flushPromises()
    expect(vm.repliesError['cm-1']).toBe('')
    wrapper.unmount()
  })

  it('并行展开两个楼层互不阻塞：第一层在飞时第二层照常发请求（论坛审查 P2-2）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '一楼'), replyCount: 1 }, { ...comment('cm-2', '二楼'), replyCount: 1 }],
      nextCursor: null,
      hasMore: false,
    })
    let releaseFirst: () => void = () => undefined
    const firstPage = new Promise<{ items: unknown[]; nextCursor: null; hasMore: boolean }>((resolve) => {
      releaseFirst = () => resolve({ items: [{ ...comment('cm-r1') }], nextCursor: null, hasMore: false })
    })
    contentApi.listCommentReplies.mockImplementationOnce(() => firstPage)
    contentApi.listCommentReplies.mockResolvedValueOnce({ items: [{ ...comment('cm-r2') }], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      toggleReplies: (comment: { id: string }) => Promise<void>
      repliesLoading: Record<string, boolean>
    }
    void vm.toggleReplies(vm.comments[0])
    await vm.toggleReplies(vm.comments[1])
    expect((contentApi.listCommentReplies as ReturnType<typeof vi.fn>).mock.calls.length).toBe(2)
    releaseFirst()
    await flushPromises()
    expect(vm.repliesLoading['cm-1']).toBe(false)
    expect(vm.repliesLoading['cm-2']).toBe(false)
    wrapper.unmount()
  })

  it('详情点赞双态：react 持事实 ID，再点走 DELETE 取消且计数回落（论坛审查 P2-15）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockResolvedValue({ id: 'rx-1', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE', totalCounter: 3, createdAt: '2026-09-19T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      likeContent: () => Promise<void>
      reactionByKind: Record<string, string>
      content: { stats?: { reactionCount?: number } } | null
    }
    await vm.likeContent()
    expect(vm.reactionByKind.LIKE).toBe('rx-1')
    expect(vm.content?.stats?.reactionCount).toBe(3)
    await vm.likeContent()
    expect(contentApi.removeReaction).toHaveBeenCalledWith('rx-1')
    expect(vm.reactionByKind.LIKE).toBeUndefined()
    expect(vm.content?.stats?.reactionCount).toBe(2)
    wrapper.unmount()
  })

  it('表态面板（B7）：长按开面板，选档按 kind 独立成事实，换档并存，再点取消', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockImplementation((body: { kind: string }) =>
      Promise.resolve({ id: `rx-${body.kind}`, targetType: 'CONTENT', targetId: 'ct-1', kind: body.kind, totalCounter: 4, createdAt: '2026-09-19T08:00:00Z' }))
    contentApi.removeReaction.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openReactionPanel: () => void
      closeReactionPanel: () => void
      reactionPanelVisible: boolean
      reactionByKind: Record<string, string>
      pickReaction: (kind: 'LIKE' | 'AGREE' | 'INSIGHTFUL' | 'FUNNY' | 'SAD') => Promise<void>
      content: { stats?: { reactionCount?: number } } | null
    }

    vm.openReactionPanel()
    expect(vm.reactionPanelVisible).toBe(true)

    // 选 AGREE：独立事实入库（与 LIKE 并存），计数 +1
    await vm.pickReaction('AGREE')
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'ct-1', kind: 'AGREE' })
    expect(vm.reactionByKind.AGREE).toBe('rx-AGREE')
    expect(vm.content?.stats?.reactionCount).toBe(4)

    // 再选 INSIGHTFUL：并存不互斥
    await vm.pickReaction('INSIGHTFUL')
    expect(vm.reactionByKind.INSIGHTFUL).toBe('rx-INSIGHTFUL')

    // 再点 AGREE：取消该档，其余保留
    await vm.pickReaction('AGREE')
    expect(contentApi.removeReaction).toHaveBeenCalledWith('rx-AGREE')
    expect(vm.reactionByKind.AGREE).toBeUndefined()
    expect(vm.reactionByKind.INSIGHTFUL).toBe('rx-INSIGHTFUL')

    vm.closeReactionPanel()
    expect(vm.reactionPanelVisible).toBe(false)
    wrapper.unmount()
  })

  it('tap 点赞与面板选 LIKE 同源：互为镜像（B7）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockResolvedValue({ id: 'rx-LIKE', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE', totalCounter: 2, createdAt: '2026-09-19T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      likeContent: () => Promise<void>
      reactionByKind: Record<string, string>
    }
    await vm.likeContent()
    expect(vm.reactionByKind.LIKE).toBe('rx-LIKE')
    wrapper.unmount()
  })

  it('评论表态：COMMENT 目标 react 取服务端 totalCounter，再点取消回落（论坛审查 Phase 2）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '第一条'), reactionCount: 2 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.react.mockResolvedValue({ id: 'rx-2', targetType: 'COMMENT', targetId: 'cm-1', kind: 'LIKE', totalCounter: 5, createdAt: '2026-09-19T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string; reactionCount?: number }>
      toggleCommentLike: (comment: { id: string; reactionCount?: number }) => Promise<void>
      commentLikedReactions: Record<string, string>
    }
    await vm.toggleCommentLike(vm.comments[0])
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'COMMENT', targetId: 'cm-1', kind: 'LIKE' })
    expect(vm.commentLikedReactions['cm-1']).toBe('rx-2')
    expect((vm.comments[0] as unknown as { reactionCount?: number }).reactionCount).toBe(5)
    await vm.toggleCommentLike(vm.comments[0])
    expect(contentApi.removeReaction).toHaveBeenCalledWith('rx-2')
    expect((vm.comments[0] as unknown as { reactionCount?: number }).reactionCount).toBe(4)
    wrapper.unmount()
  })

  it('收藏（P3-5 选夹）：点收藏只打开选夹面板不落盘，选定目标夹后才以 targetType=CONTENT 写入', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.addFavoriteItem.mockResolvedValue({ id: 'fi-1', folderId: 'folder-1', targetType: 'CONTENT', targetId: 'ct-1', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      favoriteContent: () => Promise<void>
      favoriteSheetOpen: boolean
      onFavoriteFolderSelected: (folderId: string, folderName: string) => Promise<void>
    }
    await vm.favoriteContent()
    expect(vm.favoriteSheetOpen).toBe(true)
    expect(contentApi.addFavoriteItem).not.toHaveBeenCalled()

    await vm.onFavoriteFolderSelected('folder-1', '默认收藏')
    expect(vm.favoriteSheetOpen).toBe(false)
    expect(contentApi.addFavoriteItem).toHaveBeenCalledWith('folder-1', { targetType: 'CONTENT', targetId: 'ct-1' })
    wrapper.unmount()
  })

  it('收藏：写入失败时不置已藏态、面板已关闭（服务端文案弹 toast）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.addFavoriteItem.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      favoriteContent: () => Promise<void>
      favoriteSheetOpen: boolean
      favoritedItemId: string
      onFavoriteFolderSelected: (folderId: string, folderName: string) => Promise<void>
    }
    await vm.favoriteContent()
    await vm.onFavoriteFolderSelected('folder-0', '默认收藏')
    expect(vm.favoriteSheetOpen).toBe(false)
    expect(vm.favoritedItemId).toBe('')
    wrapper.unmount()
  })

  it('取消收藏：收藏后持 reaction 事实 ID，再点走 DELETE /reactions/{id} 且计数回落', async () => {
    // 回归（论坛 P1-7/18）：收藏此前只进不出，全端没有任何取消入口
    contentApi.getContent.mockResolvedValue(content())
    contentApi.addFavoriteItem.mockResolvedValue({ id: 'fi-2', folderId: 'folder-0', targetType: 'CONTENT', targetId: 'ct-1', createdAt: '2026-09-20T08:00:00Z' })
    contentApi.removeReaction.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      favoriteContent: () => Promise<void>
      favoritedItemId: string
      content: { stats?: { favoriteCount?: number } } | null
      onFavoriteFolderSelected: (folderId: string, folderName: string) => Promise<void>
    }
    await vm.favoriteContent()
    await vm.onFavoriteFolderSelected('folder-0', '默认收藏')
    expect(vm.favoritedItemId).toBe('fi-2')
    expect(vm.content?.stats?.favoriteCount).toBe(1)

    await vm.favoriteContent()
    await flushPromises()
    expect(contentApi.removeReaction).toHaveBeenCalledWith('fi-2')
    expect(vm.favoritedItemId).toBe('')
    expect(vm.content?.stats?.favoriteCount).toBe(0)
    wrapper.unmount()
  })

  it('举报向导：选原因 → 确认 → reportContent（契约枚举）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.reportContent.mockResolvedValue({ reportId: 'rp-1', status: 'RECEIVED', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      reportSheetOpen: boolean
      openReportSheet: () => void
      pickReportReason: (value: string) => void
      submitReport: () => Promise<void>
    }
    await vm.openReportSheet()
    expect(vm.reportSheetOpen).toBe(true)
    vm.pickReportReason('PORN')
    await vm.submitReport()
    await flushPromises()
    expect(contentApi.reportContent).toHaveBeenCalledWith('ct-1', { reason: 'PORN' })
    expect(vm.reportSheetOpen).toBe(false)
    wrapper.unmount()
  })

  it('举报取消：未选原因直接关闭 → 不发请求；选中后关闭重置 → 也不发请求', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      reportSheetOpen: boolean
      reportPickedReason: string | null
      openReportSheet: () => void
      pickReportReason: (value: string) => void
      closeReportSheet: () => void
      submitReport: () => Promise<void>
    }

    // 未选原因直接关闭
    await vm.openReportSheet()
    vm.closeReportSheet()
    await vm.submitReport()
    await flushPromises()
    expect(contentApi.reportContent).not.toHaveBeenCalled()

    // 选中后关闭重置（reason 被清空 → submitReport 幂等拒绝）
    await vm.openReportSheet()
    vm.pickReportReason('PORN')
    vm.closeReportSheet()
    vm.submitReport()
    await flushPromises()
    expect(contentApi.reportContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('评论举报（契约 POST /comments/{id}/reports）：长按他人评论 → 菜单举报 → 向导按目标分发 reportComment；本人评论菜单给删除', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-1', '他人评论')],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.reportComment.mockResolvedValue({ reportId: 'rp-2', status: 'RECEIVED', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      openCommentMenu: (comment: { id: string }) => void
      commentMenuVisible: boolean
      commentMenuActions: Array<{ key: string }>
      onCommentMenuPick: (key: string) => void
      reportTarget: { kind: string; id: string } | null
      pickReportReason: (value: string) => void
      submitReport: () => Promise<void>
      isSelfComment: (comment: { author?: { authorId?: string } | null }) => boolean
    }
    vm.openCommentMenu(vm.comments[0])
    expect(vm.commentMenuVisible).toBe(true)
    // 他人评论：长按菜单 = 回复/复制 + 举报（Threads 口径），不给删除（本人删除走行内键）
    expect(vm.commentMenuActions.map((action) => action.key)).toEqual(['reply', 'copy', 'report'])
    vm.onCommentMenuPick('report')
    expect(vm.commentMenuVisible).toBe(false)
    expect(vm.reportTarget).toEqual({ kind: 'COMMENT', id: 'cm-1' })
    vm.pickReportReason('HARASSMENT')
    await vm.submitReport()
    await flushPromises()
    expect(contentApi.reportComment).toHaveBeenCalledWith('cm-1', { reason: 'HARASSMENT' })
    expect(contentApi.reportContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('折叠态迷你头像堆叠：服务端 replyAuthors 预览优先（展开前即可见），无预览回退本地缓存', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [
        { ...comment('cm-1', '有预览楼层'), replyCount: 2, replyAuthors: [{ authorId: 'ra-1', handle: '预览甲' }, { authorId: 'ra-2', handle: '认证用户' }] },
        { ...comment('cm-2', '无预览楼层'), replyCount: 1 },
      ],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockResolvedValue({
      items: [{ ...comment('cm-r2', '缓存回复'), parentId: 'cm-2' }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      miniStackOf: (comment: { id: string; replyAuthors?: Array<{ authorId: string; handle?: string }> | null }) => Array<{ key: string; initial: string }>
      toggleReplies: (comment: { id: string }) => Promise<void>
    }
    const preview = vm.miniStackOf({ id: 'cm-1', replyAuthors: [{ authorId: 'ra-1', handle: '预览甲' }, { authorId: 'ra-2', handle: '认证用户' }] })
    expect(preview.map((item) => item.initial)).toEqual(['预', '认'])
    // 无预览：展开缓存回退（服务端预览缺席时不伪造）
    await vm.toggleReplies({ id: 'cm-2' })
    await flushPromises()
    const fallback = vm.miniStackOf({ id: 'cm-2', replyAuthors: null })
    expect(fallback.map((item) => item.initial)).toEqual(['同'])
    wrapper.unmount()
  })

  it('转发（运行后端口径：必带附言）：面板填附言确认后带 comment 按根转发，留在原页', async () => {
    contentApi.getContent.mockResolvedValue(content({ repostRoot: 'root-1' }))
    contentApi.repostContent.mockResolvedValue(content({ id: 'ct-new', kind: 'REPOST', repostOf: 'ct-1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openRepostSheet: () => void
      confirmRepost: () => Promise<void>
      repostSheetOpen: boolean
      repostComment: string
    }
    // 点 ↻ 只弹附言面板（无二次确认弹窗）
    vm.openRepostSheet()
    expect(vm.repostSheetOpen).toBe(true)
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    // 空附言：本地拦截（运行后端要求转发必带附言）
    await vm.confirmRepost()
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    // 填附言确认 → 带 comment 按根转发；Threads 口径留在原页只出 toast，不再跳转新帖
    vm.repostComment = '好帖，帮顶'
    await vm.confirmRepost()
    expect(contentApi.repostContent).toHaveBeenCalledWith('ct-1', { rootContentId: 'root-1', comment: '好帖，帮顶' })
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '转发成功' }))
    expect(taro.navigateTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('作者区：点作者进用户主页；关注按 setFollow 返回的 FollowState 切换文案', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.setFollow
      .mockResolvedValueOnce({ targetUserId: 'a-1', following: true, followedAt: '2026-09-20T08:00:00Z' })
      .mockResolvedValueOnce({ targetUserId: 'a-1', following: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openAuthorProfile: () => void
      toggleFollow: () => Promise<void>
      following: boolean
      showAuthorActions: boolean
    }
    expect(vm.showAuthorActions).toBe(true)
    vm.openAuthorProfile()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=a-1' })

    await vm.toggleFollow()
    expect(contentApi.setFollow).toHaveBeenLastCalledWith({ targetUserId: 'a-1', follow: true })
    expect(vm.following).toBe(true)
    await vm.toggleFollow()
    expect(contentApi.setFollow).toHaveBeenLastCalledWith({ targetUserId: 'a-1', follow: false })
    expect(vm.following).toBe(false)
    wrapper.unmount()
  })

  it('私信：createDmConversation(source=CONTENT) 成功后进会话页（?id=会话ID）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.createDmConversation.mockResolvedValue({ id: 'conv-9', peerUserId: 'a-1', lastMessageAt: '2026-09-20T08:00:00Z', unreadCount: 0 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { startDm: () => Promise<void> }
    await vm.startDm()
    expect(contentApi.createDmConversation).toHaveBeenCalledWith({ peerUserId: 'a-1', source: 'CONTENT' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=conv-9' })
    wrapper.unmount()
  })

  it('本人内容：作者===me().userId → 不显示关注/私信，显示编辑/删除', async () => {
    identity.me.mockResolvedValue({ userId: 'a-1', nickname: '本人' })
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { isSelfContent: boolean; showAuthorActions: boolean }
    expect(vm.isSelfContent).toBe(true)
    expect(vm.showAuthorActions).toBe(false)
    expect(wrapper.text()).toContain('编辑')
    expect(wrapper.text()).toContain('删除')
    expect(wrapper.text()).not.toContain('私信')
    wrapper.unmount()
  })

  it('匿名作者：authorId 是稳定别名，不提供主页/关注/私信入口', async () => {
    contentApi.getContent.mockResolvedValue(content({
      author: { authorId: 'alias-1', handle: '匿名同学', verification: 'UNVERIFIED', anonymous: true },
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { authorInteractable: boolean; showAuthorActions: boolean; openAuthorProfile: () => void }
    expect(vm.authorInteractable).toBe(false)
    expect(vm.showAuthorActions).toBe(false)
    vm.openAuthorProfile()
    expect(taro.navigateTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('编辑：updateContent 带 expectedVersion 保存；409 → 「内容已被修改，请刷新后重试」', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openEditor: () => void
      editTitle: string
      editBody: string
      editError: string
      editConflict: boolean
      editorVisible: boolean
      saveEdit: () => Promise<void>
      refreshAfterConflict: () => Promise<void>
      content: { title?: string; body?: string } | null
    }
    vm.openEditor()
    expect(vm.editorVisible).toBe(true)
    expect(vm.editTitle).toBe('标题')
    vm.editBody = '改过的正文'
    contentApi.updateContent.mockResolvedValue(content({ body: '改过的正文', version: 4 }))
    await vm.saveEdit()
    expect(contentApi.updateContent).toHaveBeenCalledWith('ct-1', { body: '改过的正文', title: '标题', expectedVersion: 3 })
    expect(vm.editorVisible).toBe(false)

    vm.openEditor()
    vm.editBody = '再改一次'
    contentApi.updateContent.mockRejectedValue(apiError('OPTIMISTIC_LOCK_CONFLICT', 'conflict', 409))
    await vm.saveEdit()
    expect(vm.editError).toBe('内容已被修改，请刷新后重试')
    expect(vm.editConflict).toBe(true)

    // 冲突后的"刷新内容"：重新拉取服务端当前版本并关闭编辑器
    contentApi.getContent.mockResolvedValue(content({ body: '服务端最新正文', version: 5 }))
    contentApi.listComments.mockResolvedValue(emptyComments())
    await vm.refreshAfterConflict()
    await flushPromises()
    expect(vm.editorVisible).toBe(false)
    expect(vm.editConflict).toBe(false)
    expect((wrapper.vm as unknown as { content: { version?: number } | null }).content?.version).toBe(5)
    wrapper.unmount()
  })

  it('删除：二次确认后 deleteContent 并返回上一页', async () => {
    contentApi.getContent.mockResolvedValue(content())
    taro.showModal.mockResolvedValue({ confirm: true })
    taro.navigateBack.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { confirmDelete: () => Promise<void> }
    await vm.confirmDelete()
    expect(contentApi.deleteContent).toHaveBeenCalledWith('ct-1')
    expect(taro.navigateBack).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('删除取消确认 → 不发删除请求', async () => {
    contentApi.getContent.mockResolvedValue(content())
    taro.showModal.mockResolvedValue({ confirm: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { confirmDelete: () => Promise<void> }
    await vm.confirmDelete()
    expect(contentApi.deleteContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('媒体：mediaIds 逐个换下载链接渲染；失败的那张置为占位', async () => {
    contentApi.getContent.mockResolvedValue(content({ mediaIds: ['m-1', 'm-2'] }))
    contentApi.getMediaDownloadUrl
      .mockResolvedValueOnce({ mediaId: 'm-1', url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z' })
      .mockRejectedValueOnce(apiError('MEDIA_NOT_FOUND', '不存在', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mediaViews: Array<{ mediaId: string; url: string; failed: boolean }>
      onMediaError: (index: number) => void
    }
    await flushPromises()
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledTimes(2)
    expect(vm.mediaViews[0]).toMatchObject({ mediaId: 'm-1', url: 'https://cdn.example.com/m-1?sig=1', failed: false })
    expect(vm.mediaViews[1]).toMatchObject({ mediaId: 'm-2', url: '', failed: true })
    expect(wrapper.find('.v2-detail__media-image').attributes('src')).toBe('https://cdn.example.com/m-1?sig=1')
    wrapper.unmount()
  })

  it('无媒体的内容不渲染媒体区', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-detail__media').exists()).toBe(false)
    expect(contentApi.getMediaDownloadUrl).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('互动明细：点「N 赞」拉取表态人并渲染，注销账号如实显示，分页续传拼接', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listReactionActors
      .mockResolvedValueOnce({
        items: [
          { actorId: 'a-2', kind: 'LIKE', handle: '同学B', createdAt: '2026-09-19T09:00:00Z' },
          { actorId: 'a-3', kind: 'AGREE', handle: null, createdAt: '2026-09-19T10:00:00Z' },
        ],
        nextCursor: 'cur-1',
        hasMore: true,
      })
      .mockResolvedValueOnce({
        items: [{ actorId: 'a-4', kind: 'LIKE', handle: '同学D', createdAt: '2026-09-19T11:00:00Z' }],
        nextCursor: null,
        hasMore: false,
      })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      actorsSheet: { visible: boolean; items: Array<{ actorId: string; handle: string | null; kind: string }>; hasMore: boolean; cursor: string | null; loading: boolean }
      openReactionActors: () => void
      loadMoreReactionActors: () => void
    }
    vm.openReactionActors()
    await flushPromises()
    expect(contentApi.listReactionActors).toHaveBeenCalledWith('CONTENT', 'ct-1', { cursor: undefined, limit: 20 })
    expect(vm.actorsSheet.items).toHaveLength(2)
    // 注销账号 handle 为 null：页面层渲染"已注销账号"，不伪装成真实用户
    expect(wrapper.text()).toContain('已注销账号')
    // 下一页拼接而非覆盖
    vm.loadMoreReactionActors()
    await flushPromises()
    expect(contentApi.listReactionActors).toHaveBeenLastCalledWith('CONTENT', 'ct-1', { cursor: 'cur-1', limit: 20 })
    expect(vm.actorsSheet.items).toHaveLength(3)
    expect(vm.actorsSheet.hasMore).toBe(false)
    wrapper.unmount()
  })

  it('互动明细 403（非作者）：内联错误可重试，不整页打断', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listReactionActors.mockRejectedValueOnce(apiError('ACCESS_DENIED', '只有作者可以查看互动明细'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      actorsSheet: { visible: boolean; error: string; loading: boolean }
      openReactionActors: () => void
    }
    vm.openReactionActors()
    await flushPromises()
    expect(vm.actorsSheet.visible).toBe(true)
    expect(vm.actorsSheet.error).toBe('只有作者可以查看互动明细')
    expect(vm.actorsSheet.loading).toBe(false)
    expect(wrapper.text()).toContain('只有作者可以查看互动明细 · 点击重试')
    wrapper.unmount()
  })

  it('投票卡：渲染选项与计数；点非本人票即改票（响应整体替换）；同票短路不发请求', async () => {
    contentApi.getContent.mockResolvedValue(content({
      kind: 'POLL',
      poll: {
        options: [
          { id: 'opt-1', label: '图书馆蹲守', voteCount: 1 },
          { id: 'opt-2', label: '线上腾讯会议', voteCount: 0 },
        ],
        totalVoters: 1,
        myOptionId: 'opt-1',
      },
    }))
    contentApi.votePoll.mockResolvedValue({
      options: [
        { id: 'opt-1', label: '图书馆蹲守', voteCount: 0 },
        { id: 'opt-2', label: '线上腾讯会议', voteCount: 2 },
      ],
      totalVoters: 2,
      myOptionId: 'opt-2',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      poll: { totalVoters: number; myOptionId: string | null } | null
      castVote: (optionId: string) => Promise<void>
    }
    expect(vm.poll).not.toBeNull()
    expect(wrapper.text()).toContain('图书馆蹲守')
    expect(wrapper.text()).toContain('1 人投票')

    // 同票短路：不触发请求
    await vm.castVote('opt-1')
    expect(contentApi.votePoll).not.toHaveBeenCalled()

    // 改票 opt-1 → opt-2：响应整体替换本地态
    await vm.castVote('opt-2')
    expect(contentApi.votePoll).toHaveBeenCalledWith('ct-1', 'opt-2', expect.anything())
    expect(vm.poll?.totalVoters).toBe(2)
    expect(vm.poll?.myOptionId).toBe('opt-2')
    wrapper.unmount()
  })

  it('串文链：POST 拉链渲染追加帖（叙事正序），点链项进对应详情', async () => {
    contentApi.getContent.mockResolvedValue(content({ kind: 'POST', threadRootId: 'ct-root' }))
    contentApi.contentThreadPager.mockReturnValue({
      next: () => Promise.resolve({
        items: [
          { id: 'ct-app-1', author: { handle: '串主' }, excerpt: '第二段内容' },
          { id: 'ct-app-2', author: { handle: '串主' }, excerpt: '第三段内容' },
        ],
        hasMore: false,
      }),
    })
    const wrapper = await mountPage()
    expect(contentApi.contentThreadPager).toHaveBeenCalledWith('ct-1', { limit: 50 })
    expect(wrapper.text()).toContain('本串 · 2 条续写')
    expect(wrapper.text()).toContain('第三段内容')

    const vm = wrapper.vm as unknown as { openDetail: (id: string) => void }
    vm.openDetail('ct-app-2')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-app-2' })
    wrapper.unmount()
  })

  it('排序切换与在途加载更多竞态（D-FA-052）：旧序页不得混入新序列表', async () => {
    // 自洽前置：不依赖前序用例遗留的 mock 实现
    contentApi.getContent.mockResolvedValue(content())
    let releaseStalePage: (page: {
      items: Array<Record<string, unknown>>
      nextCursor: string | null
      hasMore: boolean
    }) => void = () => undefined
    let listCall = 0
    // 第 1 次 listComments：HOTTEST 首屏（立即返回，hasMore=true）；
    // 第 2 次：在途的 HOTTEST 第 2 页（挂住）；第 3 次：切换后的 NEWEST 首屏。
    contentApi.listComments.mockImplementation((_id: string, _opts: { sort?: string; cursor?: string }) => {
      listCall += 1
      if (listCall === 1) {
        return Promise.resolve({
          items: [{ id: 'cm-hot-1', body: '热评', author: { authorId: 'u-1' }, likeCount: 9 }],
          nextCursor: 'cursor-hot-2',
          hasMore: true,
        })
      }
      if (listCall === 2) {
        return new Promise((resolve) => {
          releaseStalePage = resolve
        })
      }
      return Promise.resolve({
        items: [{ id: 'cm-new-1', body: '最新评论', author: { authorId: 'u-2' }, likeCount: 0 }],
        nextCursor: null,
        hasMore: false,
      })
    })

    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      commentSort: string
      switchCommentSort: () => void
      loadMoreComments: () => Promise<void>
    }
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-hot-1'])

    const pendingMore = vm.loadMoreComments()
    await flushPromises()
    vm.switchCommentSort() // 切到 NEWEST：重载首屏（第 3 次调用）
    await flushPromises()
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-new-1'])

    // 在途的 HOTTEST 第 2 页此刻回来：代际守卫必须丢弃
    releaseStalePage({
      items: [{ id: 'cm-hot-2', body: '热评第二页', author: { authorId: 'u-3' }, likeCount: 5 }],
      nextCursor: 'cursor-hot-3',
      hasMore: false,
    })
    await pendingMore
    await flushPromises()

    expect(vm.comments.map((item) => item.id)).toEqual(['cm-new-1'])
    wrapper.unmount()
  })

  // ---------- 媒体双击点赞（F3 §5.1 第 7 条：双击 / 长按 / 普通点击互不误触） ----------

  it('双击媒体 → 主档点赞一次，计数以服务端 totalCounter 为准', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockResolvedValue({ id: 'r-1', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE', totalCounter: 9, createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { onMediaTap: () => void; content: { stats?: { reactionCount?: number } } | null }

    vi.useFakeTimers()
    vi.setSystemTime(1_000_000)
    vm.onMediaTap()
    vi.setSystemTime(1_000_150)
    vm.onMediaTap()
    vi.useRealTimers()
    await flushPromises()

    expect(contentApi.react).toHaveBeenCalledTimes(1)
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE' })
    expect(vm.content?.stats?.reactionCount).toBe(9)
    wrapper.unmount()
  })

  it('媒体单击不点赞', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { onMediaTap: () => void }

    vi.useFakeTimers()
    vi.setSystemTime(1_000_000)
    vm.onMediaTap()
    vi.useRealTimers()
    await flushPromises()

    expect(contentApi.react).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('媒体两击超出双击窗口 → 不点赞，且后一击重新起算', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockResolvedValue({ id: 'r-1', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE', totalCounter: 9, createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { onMediaTap: () => void }

    vi.useFakeTimers()
    vi.setSystemTime(1_000_000)
    vm.onMediaTap()
    // 400ms > 300ms 窗口：配不上，第一击作废
    vi.setSystemTime(1_000_400)
    vm.onMediaTap()
    vi.useRealTimers()
    await flushPromises()
    expect(contentApi.react).not.toHaveBeenCalled()

    // 作废后第二击成为新的"待配对"，其 200ms 后的第三击应配成双击
    vi.useFakeTimers()
    vi.setSystemTime(1_000_600)
    vm.onMediaTap()
    vi.useRealTimers()
    await flushPromises()
    expect(contentApi.react).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('连击只算一次赞：配对成功后清零，第三击只作新的"第一击"', async () => {
    contentApi.getContent.mockResolvedValue(content())
    // 点赞被拒 → reactionByKind 始终为空，于是"已点亮守卫"不会吸收后续连击，
    // 第三击是否被配对就只取决于"配对后有没有清零"，本用例才真正测到那一支。
    contentApi.react.mockRejectedValue(apiError('REACTION_REJECTED', '表态失败', 403))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { onMediaTap: () => void }

    vi.useFakeTimers()
    vi.setSystemTime(3_000_000)
    vm.onMediaTap()
    vi.setSystemTime(3_000_100)
    vm.onMediaTap() // 与上一击配对 → 第 1 次触发（本条被拒）
    // 必须先让第 1 次请求走完：否则 likeSubmitting 仍为 true，第三击会被它挡掉，
    // 看不出"配对后有没有清零"，变异就成了 no-op。
    vi.useRealTimers()
    await flushPromises()
    vi.useFakeTimers()
    vi.setSystemTime(3_000_200)
    vm.onMediaTap() // 未清零的话会再与上一击配成"第二对"
    vi.useRealTimers()
    await flushPromises()

    expect(contentApi.react).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('已点亮后双击媒体不取消（双击语义是"赞"，不是"切换"）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockResolvedValue({ id: 'r-1', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE', totalCounter: 9, createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { onMediaTap: () => void; likeContent: () => Promise<void>; content: { stats?: { reactionCount?: number } } | null }

    await vm.likeContent()
    expect(contentApi.react).toHaveBeenCalledTimes(1)

    vi.useFakeTimers()
    vi.setSystemTime(2_000_000)
    vm.onMediaTap()
    vi.setSystemTime(2_000_100)
    vm.onMediaTap()
    vi.useRealTimers()
    await flushPromises()

    expect(contentApi.removeReaction).not.toHaveBeenCalled()
    expect(contentApi.react).toHaveBeenCalledTimes(1)
    expect(vm.content?.stats?.reactionCount).toBe(9)
    wrapper.unmount()
  })

  // ---------- 作者视角的状态标签（F2 §4.1 第 7 条） ----------

  it('作者打开自己审核中的内容 → 渲染「审核中」状态横幅', async () => {
    contentApi.getContent.mockResolvedValue(content({ state: 'PENDING_REVIEW' }))
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-detail__state-banner').exists()).toBe(true)
    expect(wrapper.text()).toContain('审核中')
    wrapper.unmount()
  })

  it('公开态不渲染状态横幅', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-detail__state-banner').exists()).toBe(false)
    wrapper.unmount()
  })

  it('已下架（响应侧词汇 REMOVED）显示为「已下架」', async () => {
    contentApi.getContent.mockResolvedValue(content({ state: 'REMOVED' }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('已下架')
    wrapper.unmount()
  })
})
