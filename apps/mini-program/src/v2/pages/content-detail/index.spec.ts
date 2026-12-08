/**
 * V2 内容详情页用例：受限占位（accessGranted=false）不展示正文、学生认证家族错误码、评论游标翻页、
 * 互动栏（点赞/收藏/转发/举报）、评论发表与楼中楼回复、作者区（主页/关注/私信）、本人编辑（409）与删除、媒体渲染。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
import { resetReactionKindSettings } from '../shared/reaction-kinds'
import { resetToastDedupeForTest } from '../../shared/toast'
import { resetAbilities, __setAbilitiesForTest } from '../shared/abilities'
import FeigeEmojiPicker from '../shared/FeigeEmojiPicker.vue'
import FavoriteFolderSheet from '../shared/FavoriteFolderSheet.vue'
import FeigeActionSheet from '../shared/FeigeActionSheet.vue'

const { taro, identity, contentApi } = vi.hoisted(() => ({
  taro: {
    request: vi.fn(),
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    showActionSheet: vi.fn(),
    pageScrollTo: vi.fn(),
    useDidHide: vi.fn<(cb: () => void) => void>(),
    useDidShow: vi.fn<(cb: () => void) => void>(),
    useReachBottom: vi.fn<(cb: () => void) => void>(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    redirectTo: vi.fn(),
    switchTab: vi.fn(),
    chooseMedia: vi.fn(),
    vibrateShort: vi.fn(),
    vibrateLong: vi.fn(),
    // 同步回调执行：页内 submitReply 的滚动定位依赖 nextTick，走真实调度会漏覆盖
    nextTick: vi.fn((callback: () => void) => callback()),
  },
  identity: { me: vi.fn(), myPermissions: vi.fn() },
  contentApi: {
    CONTENT_PATHS: { collection: '/api/v2/contents' },
    getContent: vi.fn(),
    contentThreadPager: vi.fn(),
    votePoll: vi.fn(),
    createMedia: vi.fn(), completeMediaUpload: vi.fn(), uploadMediaBytes: vi.fn(),
    getMyMediaStatus: vi.fn(),
    getMediaDownloadUrl: vi.fn(),
    getMediaDownloadUrls: vi.fn(),
    listComments: vi.fn(),
    pinCommentByAuthor: vi.fn(),
    unpinCommentByAuthor: vi.fn(),
    listCommentReplies: vi.fn(),
    getCommentContext: vi.fn(),
    listFollows: vi.fn(),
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
  copyText: vi.fn(async (_text: string): Promise<import('../../shared/clipboard').CopyOutcome> => ({
    copied: true,
  })),
  copyFailureHint: vi.fn(() => '复制失败，请长按选择文本'),
}))

/** useShareAppMessage 回调捕获：页面注册后由用例直接调用，覆盖分享卡片取数口径。 */
const shareCallback = vi.hoisted(() => ({ current: null as null | (() => unknown) }))

const adminApi = vi.hoisted(() => ({
  MUTE_DURATION_LABEL_KEYS: { '1H': 'mini.enums.muteDuration.hour1', '24H': 'mini.enums.muteDuration.hour24', '7D': 'mini.enums.muteDuration.day7', '30D': 'mini.enums.muteDuration.day30', PERMANENT: 'mini.enums.muteDuration.permanent' } as Record<string, string>,
  muteDurationLabel: (_t: unknown, duration: string) =>
    ({ '1H': '1小时', '24H': '24小时', '7D': '7天', '30D': '30天', PERMANENT: '永久' } as Record<string, string>)[duration] ?? '',
  adminHideContent: vi.fn(),
  adminUnfoldContent: vi.fn(),
  adminRestoreContent: vi.fn(),
  adminDeleteContent: vi.fn(),
  adminPinContent: vi.fn(),
  adminFeatureContent: vi.fn(),
  adminDeleteComment: vi.fn(),
  adminMuteUser: vi.fn(),
  adminBanUser: vi.fn(),
  adminGetUserDetail: vi.fn(),
  adminListContentComments: vi.fn(),
  adminUnmuteUser: vi.fn(),
}))

/** 写守卫：默认放行（与生产 NONE 态同口径），受限用例按需一次性翻转。 */
const restriction = vi.hoisted(() => ({
  alertAccountRestrictionOnEnter: vi.fn(),
  assertWriteAllowed: vi.fn(() => Promise.resolve(true)),
}))

vi.mock('../../shared/PrivacyAuthorizationSheet.vue', () => ({ default: { name: 'PrivacyAuthorizationSheetStub', render: () => null } }))
const sessionClaims = vi.hoisted(() => ({ sub: 'user-a', tnl: 'school-a', sid: 'session-a' }))
vi.mock('../../services/api/client', async (load) => ({
  ...await load<typeof import('../../services/api/client')>(),
  currentAccessToken: () => taro.getStorageSync('v2_access_token') || `test.${btoa(JSON.stringify(sessionClaims))}.test`,
}))
vi.mock('@tarojs/taro', () => ({
  default: taro,
  useDidShow: taro.useDidShow, useDidHide: taro.useDidHide,
  useShareAppMessage: vi.fn((callback: () => unknown) => { shareCallback.current = callback }),
}))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/admin', () => adminApi)
vi.mock('../shared/account-restriction', async (importOriginal) => ({
  ...await importOriginal<typeof import('../shared/account-restriction')>(),
  ...restriction,
}))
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
  contentApi.getCommentContext.mockReset()
  // feigeToast 3s 同文案去重会跨用例吞掉断言：每用例前清空去重窗
  resetToastDedupeForTest()
  taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1' } } })
  taro.getStorageSync.mockReturnValue('')
  identity.me.mockResolvedValue({ userId: 'self-1', nickname: '本人' })
  // 管理能力默认空（普通用户视角）；管理用例经 __setAbilitiesForTest 注入权限键
  resetAbilities()
  __setAbilitiesForTest([])
  contentApi.listComments.mockResolvedValue(emptyComments())
  contentApi.listCommentReplies.mockResolvedValue(emptyComments())
  // 串文链（V60 串文 v1）：默认空链，串用例自行覆盖
  contentApi.contentThreadPager.mockReturnValue({
    next: () => Promise.resolve({ items: [], hasMore: false }),
  })
  // 管理动作默认成功（用例按需翻转）；禁言子菜单档位键与契约一一对应
  for (const action of ['adminHideContent', 'adminUnfoldContent', 'adminRestoreContent', 'adminDeleteContent', 'adminPinContent', 'adminFeatureContent', 'adminDeleteComment', 'adminMuteUser', 'adminBanUser', 'adminUnmuteUser'] as const) {
    adminApi[action].mockResolvedValue(undefined)
  }
  // 论坛设置 client 键：默认空值 → loader 按全默认降级（五档可见、主档 LIKE）。
  // loader 是模块级单例，先重置缓存，防止前一用例的档位配置泄漏进后续用例。
  resetReactionKindSettings()
  contentApi.getForumSettingsClient.mockResolvedValue({ values: {} })
})

// 管理能力是模块级集合：每个用例后强制复位，防止权限泄漏进后续用例
afterEach(() => {
  __setAbilitiesForTest([])
  resetAbilities()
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
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/verification/index' })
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

  it('评论翻页收到本校关闭评论读取后，移除已显示的评论并保留原帖', async () => {
    contentApi.getContent.mockResolvedValue(content({ body: '仍可读的原帖' }))
    const denial = apiError('SCHOOL_ACTION_DENIED', '本校已暂停查看评论')
    denial.details.action = 'forum.comments.read'
    contentApi.listComments.mockResolvedValueOnce({ items: [comment('cm-1', '旧评论正文')], nextCursor: 'c2', hasMore: true })
      .mockRejectedValueOnce(denial)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { comments: unknown[]; loadMoreComments(): Promise<void> }
    await vm.loadMoreComments()
    expect(vm.comments).toEqual([])
    expect(wrapper.text()).toContain('仍可读的原帖')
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

  it('发表评论后按排序口径落点：HOTTEST 不就地插入（热门序本地插顶会打乱排序），NEWEST 插顶且不整表重拉（P2-19）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-old', '旧评论')], nextCursor: null, hasMore: false })
    contentApi.createComment
      .mockResolvedValueOnce({ id: 'cm-new', contentId: 'ct-1', body: '新评论', createdAt: '2026-09-20T08:00:00Z' })
      .mockResolvedValueOnce({ id: 'cm-new2', contentId: 'ct-1', body: '新评论二', createdAt: '2026-09-20T08:01:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      commentSort: string
      commentDraft: string
      submitComment: () => Promise<void>
      comments: Array<{ id: string }>
    }
    const listCallsBefore = (contentApi.listComments as ReturnType<typeof vi.fn>).mock.calls.length
    // 默认 HOTTEST：新评论零热度，就地顶上去会打乱服务端热门序——只 +1 计数并提示，不插入列表
    vm.commentDraft = '新评论'
    await vm.submitComment()
    await flushPromises()
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-old'])
    // 切 NEWEST：时间倒序，新评论插顶；不再整表重拉把阅读位置打回第一页（论坛审查 P2-19）
    vm.commentSort = 'NEWEST'
    vm.commentDraft = '新评论二'
    await vm.submitComment()
    await flushPromises()
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-new2', 'cm-old'])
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

  it('评论列表保留置顶摘要，置顶卡片可定位到原评论楼层', async () => {
    const pinned = { ...comment('cm-pin', '管理员置顶答疑'), state: 'PUBLISHED' }
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [pinned], nextCursor: null, hasMore: false, pinnedComment: pinned, pinSource: 'ADMIN',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      pinnedComment: { id: string; body: string } | null
      pinSource: string | null
      jumpToPinnedComment: () => void
      anchorFocusedDomId: string
    }
    expect(vm.pinnedComment?.id).toBe('cm-pin')
    expect(vm.pinSource).toBe('ADMIN')
    expect(wrapper.find('.v2-detail__pinned-comment').exists()).toBe(true)
    expect(wrapper.text()).toContain('管理员置顶答疑')
    vm.jumpToPinnedComment()
    expect(vm.anchorFocusedDomId).toBe('c-cm-pin')
    wrapper.unmount()
  })

  it('帖子作者可置顶本人可见评论，回执更新置顶卡并可取消', async () => {
    const ownComment = { ...comment('cm-own', '我的补充答疑'), state: 'PUBLISHED', ownedByViewer: true }
    contentApi.getContent.mockResolvedValue(content({ ownedByViewer: true }))
    contentApi.listComments.mockResolvedValue({ items: [ownComment], nextCursor: null, hasMore: false })
    contentApi.pinCommentByAuthor.mockResolvedValue({ contentId: 'ct-1', commentId: 'cm-own', source: 'AUTHOR', revision: 1 })
    contentApi.unpinCommentByAuthor.mockResolvedValue({ contentId: 'ct-1', commentId: 'cm-own', source: 'NONE', revision: 2 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<Record<string, unknown>>
      commentMenuActions: Array<{ key: string }>
      openCommentMenu: (target: Record<string, unknown>) => void
      onCommentMenuPick: (key: string) => void
      pinnedComment: { id: string } | null
    }
    vm.openCommentMenu(vm.comments[0])
    expect(vm.commentMenuActions.some(action => action.key === 'author-pin')).toBe(true)
    vm.onCommentMenuPick('author-pin')
    await flushPromises()
    expect(contentApi.pinCommentByAuthor).toHaveBeenCalledWith('ct-1', 'cm-own')
    expect(vm.pinnedComment?.id).toBe('cm-own')

    vm.openCommentMenu(vm.comments[0])
    expect(vm.commentMenuActions.some(action => action.key === 'author-unpin')).toBe(true)
    vm.onCommentMenuPick('author-unpin')
    await flushPromises()
    expect(contentApi.unpinCommentByAuthor).toHaveBeenCalledWith('ct-1', 'cm-own')
    expect(vm.pinnedComment).toBeNull()
    wrapper.unmount()
  })

  it('管理员置顶时作者菜单不提供覆盖置顶操作', async () => {
    const ownComment = { ...comment('cm-own', '自己的评论'), state: 'PUBLISHED', ownedByViewer: true }
    contentApi.getContent.mockResolvedValue(content({ ownedByViewer: true }))
    contentApi.listComments.mockResolvedValue({
      items: [ownComment], nextCursor: null, hasMore: false,
      pinnedComment: comment('cm-admin', '管理员选择的评论'), pinSource: 'ADMIN',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<Record<string, unknown>>
      commentMenuActions: Array<{ key: string }>
      openCommentMenu: (target: Record<string, unknown>) => void
    }
    vm.openCommentMenu(vm.comments[0])
    expect(vm.commentMenuActions.some(action => action.key.startsWith('author-'))).toBe(false)
    expect(contentApi.pinCommentByAuthor).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('点赞：聚合实际数和展示数以服务端回执为准，不把单档 totalCounter 当总数', async () => {
    contentApi.getContent.mockResolvedValue(content({ stats: { reactionCount: 14, actualReactionCount: 5, commentCount: 1 } }))
    contentApi.react.mockResolvedValue({ id: 'r-1', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE',
      totalCounter: 2, actualReactionCount: 7, reactionCount: 16, createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { likeContent: () => Promise<void>; content: { stats?: { reactionCount?: number; actualReactionCount?: number } } | null }
    await vm.likeContent()
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE' })
    expect(vm.content?.stats?.reactionCount).toBe(16)
    expect(vm.content?.stats?.actualReactionCount).toBe(7)
    wrapper.unmount()
  })

  it('点赞失败 → toast 展示服务端文案，计数不变', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockRejectedValue(apiError('FORBIDDEN', '不能操作该内容', 403))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { likeContent: () => Promise<void>; content: { stats?: { reactionCount?: number } } | null }
    await vm.likeContent()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '不能操作该内容', icon: 'none' })
    expect(vm.content?.stats?.reactionCount).toBe(2)
    wrapper.unmount()
  })

  it('点赞重复（409 REACTION_DUPLICATE）→ 静默吞掉：不弹错误 toast，以服务端计数为准', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockRejectedValue(apiError('REACTION_DUPLICATE', '已赞过', 409))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { likeContent: () => Promise<void>; content: { stats?: { reactionCount?: number } } | null }
    await vm.likeContent()
    expect(taro.showToast).not.toHaveBeenCalled()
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
    expect(contentApi.createComment).toHaveBeenCalledWith('ct-1', { body: '新评论' },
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
    expect(contentApi.replyToComment).toHaveBeenCalledWith('cm-1', {
      body: '回复内容', replyToCommentId: 'cm-1',
    }, expect.objectContaining({ idempotencyKey: expect.any(String) }))
    expect(vm.replyTarget).toBeNull()
    expect(vm.replyError).toBe('')
    wrapper.unmount()
  })

  it('P1-4 回归：顶栏取消关闭抽屉后回复目标一并清理——再提交走主评论流', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-1', '第一条')], nextCursor: null, hasMore: false })
    contentApi.createComment.mockResolvedValue({ id: 'cm-new', contentId: 'ct-1', body: '独立评论', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      replyTarget: { commentId: string } | null
      composerDraft: string
      beginReply: (comment: { id: string }) => void
      closeReplySheet: () => void
      submitComposer: () => Promise<void>
    }
    vm.beginReply(vm.comments[0])
    expect(vm.replyTarget?.commentId).toBe('cm-1')
    // 顶栏取消关闭抽屉：旧实现不清 replyTarget，残留目标会把后续独立评论路由成楼中楼回复
    vm.closeReplySheet()
    expect(vm.replyTarget).toBeNull()
    vm.composerDraft = '独立评论'
    await vm.submitComposer()
    expect(contentApi.replyToComment).not.toHaveBeenCalled()
    expect(contentApi.createComment).toHaveBeenCalledWith('ct-1',
      expect.objectContaining({ body: '独立评论' }), expect.objectContaining({ idempotencyKey: expect.any(String) }))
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
        author: { authorId: 'pseudo', masked: true, anonymous: true, anonymousName: '秋天的木', anonymousAvatar: 'leaf' },
        replyToCommentId: 'cm-r0',
        replyTarget: { commentId: 'cm-r0', state: 'PUBLISHED', author: { handle: '被回复人' } },
        actualReactionCount: 3,
        reactionCount: 3,
      }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.react.mockResolvedValue({ id: 'rx-r1', targetType: 'COMMENT', targetId: 'cm-r1', kind: 'LIKE',
      totalCounter: 4, actualReactionCount: 4, reactionCount: 8, createdAt: '2026-09-19T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      repliesByComment: Record<string, Array<{ id: string; parentId?: string; actualReactionCount?: number; reactionCount?: number }>>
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
    expect(vm.repliesByComment['cm-1'][0].reactionCount).toBe(8)
    expect(vm.repliesByComment['cm-1'][0].actualReactionCount).toBe(4)
    // 回复键：契约评论树两层，提交目标仍是父楼层 cm-1；@ 展示口径取被回复人快照
    vm.openReplyToReply(vm.comments[0], reply)
    expect(vm.replyTarget?.commentId).toBe('cm-1')
    expect(vm.replyTarget?.handle).toBe('秋天的木')
    expect(vm.replyTarget?.placeholder).toContain('秋天的木')
    expect(wrapper.find('.v2-detail__reply-mention').text()).toContain('被回复人')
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
      'ct-1', { body: '看图', mediaIds: ['md-9', 'md-8'] }, expect.anything())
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
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    mediaApi.uploadMediaFile.mockReset()
    mediaApi.uploadMediaFile.mockResolvedValueOnce({ id: 'md-new', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    taro.chooseMedia.mockImplementation((options: { success: (result: object) => void }) => {
      options.success({ tempFiles: [{ tempFilePath: 'tmp://x.png' }] })
    })
    vm.chooseComposerMedia()
    await flushPromises()
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://x.png', purpose: 'FORUM_IMAGE' }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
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
    mediaApi.uploadMediaFile.mockResolvedValueOnce({ id: 'md-retry', state: 'AVAILABLE', mimeType: 'image/jpeg' })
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
      Promise.resolve({ id: `rx-${body.kind}`, targetType: 'CONTENT', targetId: 'ct-1', kind: body.kind,
        totalCounter: 1, actualReactionCount: 3, reactionCount: 4, createdAt: '2026-09-19T08:00:00Z' }))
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
      items: [{ ...comment('cm-1', '第一条'), actualReactionCount: 2, reactionCount: 2 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.react.mockResolvedValue({ id: 'rx-2', targetType: 'COMMENT', targetId: 'cm-1', kind: 'LIKE',
      totalCounter: 1, actualReactionCount: 3, reactionCount: 6, createdAt: '2026-09-19T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string; actualReactionCount?: number; reactionCount?: number }>
      toggleCommentLike: (comment: { id: string; actualReactionCount?: number; reactionCount?: number }) => Promise<void>
      commentLikedReactions: Record<string, string>
    }
    await vm.toggleCommentLike(vm.comments[0])
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'COMMENT', targetId: 'cm-1', kind: 'LIKE' })
    expect(vm.commentLikedReactions['cm-1']).toBe('rx-2')
    expect((vm.comments[0] as unknown as { reactionCount?: number }).reactionCount).toBe(6)
    await vm.toggleCommentLike(vm.comments[0])
    expect(contentApi.removeReaction).toHaveBeenCalledWith('rx-2')
    expect((vm.comments[0] as unknown as { reactionCount?: number }).reactionCount).toBe(5)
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

  it('作者区：点作者进用户主页；关注为单向 follow:true 语义（契约无查关系端点，不做翻转）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.setFollow
      .mockResolvedValueOnce({ targetUserId: 'a-1', following: true, followedAt: '2026-09-20T08:00:00Z' })
      .mockResolvedValueOnce({ targetUserId: 'a-1', following: true })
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
    // 单向关注：再点一次仍只发 follow:true——此前 following 初值 false 导致对已关注作者
    // 点一下翻成 follow:false 误取关，已按中性态修复（服务端重复关注冲突由调用方静默吞掉）。
    await vm.toggleFollow()
    expect(contentApi.setFollow).toHaveBeenLastCalledWith({ targetUserId: 'a-1', follow: true })
    expect(vm.following).toBe(true)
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

  it('匿名评论：匿名只标在 Comment 顶层、author 里残留 handle/头像时仍按匿名渲染', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{
        ...comment('cm-anon', '匿名楼'),
        anonymous: true,
        // 服务端只标了顶层匿名、author 快照里残留真实 handle 与头像：展示层不能照抄
        author: { authorId: 'alias-7', handle: '真名同学', avatarUrl: 'https://cdn.example.com/real.png' },
      }],
      nextCursor: null, hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      comments: Array<Record<string, unknown>>
      commentDisplayNameOf: (c: Record<string, unknown>) => string
      commentAvatarUrlOf: (c: Record<string, unknown>) => string | undefined
      commentAvatarInitialOf: (c: Record<string, unknown>) => string
      commentAuthorInteractable: (c: Record<string, unknown>) => boolean
      openCommenter: (c: Record<string, unknown>) => void
    }
    const target = vm.comments[0]
    expect(vm.commentDisplayNameOf(target)).toBe('匿名同学')
    expect(vm.commentAvatarUrlOf(target)).toBeUndefined()
    expect(vm.commentAvatarInitialOf(target)).toBe('匿')
    expect(vm.commentAuthorInteractable(target)).toBe(false)
    vm.openCommenter(target)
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

  it('冲突态关闭编辑器要二次确认：取消保留草稿，确认才丢弃（AZ-10）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openEditor: () => void
      editBody: string
      editConflict: boolean
      editorVisible: boolean
      saveEdit: () => Promise<void>
      closeEditor: () => Promise<void>
    }
    vm.openEditor()
    vm.editBody = '冲突后不能悄悄丢掉的正文'
    contentApi.updateContent.mockRejectedValue(apiError('OPTIMISTIC_LOCK_CONFLICT', 'conflict', 409))
    await vm.saveEdit()
    expect(vm.editConflict).toBe(true)

    taro.showModal.mockResolvedValueOnce({ confirm: false })
    await vm.closeEditor()
    expect(vm.editorVisible).toBe(true)
    expect(vm.editBody).toBe('冲突后不能悄悄丢掉的正文')

    taro.showModal.mockResolvedValueOnce({ confirm: true })
    await vm.closeEditor()
    expect(vm.editorVisible).toBe(false)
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

  it('互动明细：通知带 focus=actors 进页后自动拉取并打开面板', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', focus: 'actors' } } })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listReactionActors.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { actorsSheet: { visible: boolean } }
    expect(contentApi.listReactionActors).toHaveBeenCalledWith('CONTENT', 'ct-1', { cursor: undefined, limit: 20 })
    expect(vm.actorsSheet.visible).toBe(true)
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

  it('学校暂停投票时仍能看原投票，并可从投票卡去学校帮助', async () => {
    contentApi.getContent.mockResolvedValue(content({ kind: 'POLL',
      poll: { options: [{ id: 'opt-1', label: '今天', voteCount: 3 }], totalVoters: 3 } }))
    const denied = apiError('SCHOOL_ACTION_DENIED', '本校已暂停参与投票')
    denied.details.recovery = 'SCHOOL_HELP'
    contentApi.votePoll.mockRejectedValue(denied)
    const wrapper = await mountPage()
    await wrapper.get('.v2-detail__poll-option').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('本校已暂停参与投票')
    expect(wrapper.text()).toContain('3 人投票')
    await wrapper.get('.v2-detail__action-remedy').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/help/index' })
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

  it('双击媒体 → 主档点赞一次，计数以服务端聚合展示数为准', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.react.mockResolvedValue({ id: 'r-1', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE',
      totalCounter: 1, actualReactionCount: 6, reactionCount: 9, createdAt: '2026-09-20T08:00:00Z' })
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
    contentApi.react.mockResolvedValue({ id: 'r-1', targetType: 'CONTENT', targetId: 'ct-1', kind: 'LIKE',
      totalCounter: 1, actualReactionCount: 6, reactionCount: 9, createdAt: '2026-09-20T08:00:00Z' })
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

describe('v2 内容详情页 · 入口 / 媒体 / 回复抽屉 / 评论交互', () => {
  it('话题 chip → 话题流页（名字编码进路由参数）', async () => {
    contentApi.getContent.mockResolvedValue(content({ topics: [{ id: 'tp-1', name: '校园美食' }] }))
    const wrapper = await mountPage()
    const chip = wrapper.find('.v2-detail__topic-chip')
    expect(chip.exists()).toBe(true)
    expect(chip.text()).toContain('校园美食')
    await chip.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/topic-feed/index?id=tp-1&name=%E6%A0%A1%E5%9B%AD%E7%BE%8E%E9%A3%9F',
    })
    wrapper.unmount()
  })

  it('本人 POST 帖「续一条」：自身为串根，跳发布页带 threadRootId', async () => {
    identity.me.mockResolvedValue({ userId: 'a-1', nickname: '本人' })
    contentApi.getContent.mockResolvedValue(content({ kind: 'POST' }))
    const wrapper = await mountPage()
    await flushPromises()
    const append = wrapper.findAll('.feige-pill--plain').find((node) => node.text().includes('续一条'))
    expect(append).toBeDefined()
    await append!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/publish/index?threadRootId=ct-1' })
    wrapper.unmount()
  })

  it('⋯ 菜单「复制链接」走统一复制出口并提示', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await wrapper.find('.v2-detail__author-more').trigger('tap')
    await flushPromises()
    const copyRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('复制链接'))
    expect(copyRow).toBeDefined()
    await copyRow!.trigger('tap')
    await flushPromises()
    expect(share.copyText).toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '链接已复制', icon: 'none' })
    wrapper.unmount()
  })

  it('媒体：批量端点可用时一次换全量链接；单张 error 事件置为占位', async () => {
    contentApi.getContent.mockResolvedValue(content({ mediaIds: ['m-1', 'm-2'] }))
    contentApi.getMediaDownloadUrls.mockResolvedValue({
      urls: {
        'm-1': { mediaId: 'm-1', url: 'https://cdn.example.com/m-1' },
        'm-2': { mediaId: 'm-2', url: 'https://cdn.example.com/m-2' },
      },
      rejected: [],
    })
    const wrapper = await mountPage()
    await flushPromises()
    // 批量命中：不再逐条扇出
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledWith(['m-1', 'm-2'], expect.objectContaining({ onImage: expect.any(Function) }))
    expect(contentApi.getMediaDownloadUrl).not.toHaveBeenCalled()

    const images = wrapper.findAll('.v2-detail__media-image')
    expect(images).toHaveLength(2)
    const vm = wrapper.vm as unknown as { mediaViews: Array<{ mediaId: string; url: string; failed: boolean }> }
    await images[1]!.trigger('error')
    await flushPromises()
    // 加载失败标记落在对应那一格（链接仍在，故模板仍渲染 image；标记供占位/降级判断使用）
    expect(vm.mediaViews[1]).toMatchObject({ mediaId: 'm-2', failed: true })
    expect(vm.mediaViews[0]!.failed).toBe(false)
    wrapper.unmount()
  })

  it('互动明细面板：打开后点遮罩即关闭', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listReactionActors.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      actorsSheet: { visible: boolean }
      openReactionActors: () => void | Promise<void>
    }
    await vm.openReactionActors()
    await flushPromises()
    expect(vm.actorsSheet.visible).toBe(true)
    await wrapper.find('.v2-actors__mask').trigger('tap')
    expect(vm.actorsSheet.visible).toBe(false)
    wrapper.unmount()
  })

  it('scrollToComments：按选择器平滑滚动；底层拒绝时静默不抛', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { scrollToComments: () => void }
    vm.scrollToComments()
    expect(taro.pageScrollTo).toHaveBeenCalledWith({ selector: '.v2-detail__comments', duration: 300 })

    taro.pageScrollTo.mockReturnValueOnce(Promise.reject(new Error('unsupported')))
    expect(() => vm.scrollToComments()).not.toThrow()
    await flushPromises()
    wrapper.unmount()
  })

  it('编辑器：closeEditor 收起并一并清掉错误与冲突标记', async () => {
    identity.me.mockResolvedValue({ userId: 'a-1', nickname: '本人' })
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      editorVisible: boolean
      editError: string
      editConflict: boolean
      openEditor: () => void
      closeEditor: () => Promise<void>
    }
    vm.openEditor()
    expect(vm.editorVisible).toBe(true)
    vm.editError = '版本冲突'
    vm.editConflict = true
    taro.showModal.mockResolvedValueOnce({ confirm: true })
    await vm.closeEditor()
    expect(vm.editorVisible).toBe(false)
    expect(vm.editError).toBe('')
    expect(vm.editConflict).toBe(false)
    wrapper.unmount()
  })

  it('回复抽屉：主评论回复键打开 → 取消回复目标 → 顶栏取消关抽屉并清草稿', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-1', '第一条评论')], nextCursor: null, hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { replyTarget: { handle?: string } | null; composerDraft: string }

    // 评论动作行第二格是回复键（第一格是点赞）
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await flushPromises()
    expect(vm.replyTarget).not.toBeNull()
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(true)

    // 取消回复目标：只清目标，抽屉留在原地
    await wrapper.find('.v2-detail__replytarget-cancel').trigger('tap')
    expect(vm.replyTarget).toBeNull()
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(true)

    // 顶栏「取消」：关抽屉 + 清草稿
    vm.composerDraft = '半截草稿'
    await wrapper.find('.v2-detail__sheet-cancel').trigger('tap')
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(false)
    expect(vm.composerDraft).toBe('')
    wrapper.unmount()
  })

  it('emoji 面板插入：表情追加到草稿尾部', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { composerDraft: string }
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    await flushPromises()
    vm.composerDraft = '你好'
    wrapper.findComponent(FeigeEmojiPicker).vm.$emit('insert', '😀')
    await flushPromises()
    expect(vm.composerDraft).toBe('你好😀')
    wrapper.unmount()
  })

  it('@ 提及联想：本地已关注列表按 handle 过滤，选中补全并补空格', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listFollows.mockResolvedValue({
      items: [{ userId: 'u-2', handle: 'alice' }, { userId: 'u-3', handle: 'bob' }],
      nextCursor: null, hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { composerDraft: string }
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    await flushPromises()
    expect(contentApi.listFollows).toHaveBeenCalledWith({ relation: 'FOLLOWING', limit: 50 })

    vm.composerDraft = '@al'
    await flushPromises()
    const rows = wrapper.findAll('.v2-detail__mention-suggest-row')
    expect(rows).toHaveLength(1)
    expect(rows[0]!.text()).toContain('alice')
    await rows[0]!.trigger('tap')
    await flushPromises()
    expect(vm.composerDraft).toBe('@alice ')
    wrapper.unmount()
  })

  it('@ 联想拉取失败：列表为空且允许下次重试（不阻塞回复）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listFollows.mockRejectedValue(apiError('NETWORK', '网络异常', 503))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { composerDraft: string }
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    await flushPromises()
    vm.composerDraft = '@a'
    await flushPromises()
    expect(wrapper.findAll('.v2-detail__mention-suggest-row')).toHaveLength(0)
    wrapper.unmount()
  })

  it('长评论折叠：默认截断显示「展开」，点开变「收起」并放开行数', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-1', '长'.repeat(120))], nextCursor: null, hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('.v2-detail__comment-body--clamped').exists()).toBe(true)
    const toggle = wrapper.find('.v2-detail__comment-expand')
    expect(toggle.text()).toBe('展开')

    await toggle.trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-detail__comment-expand').text()).toBe('收起')
    expect(wrapper.find('.v2-detail__comment-body--clamped').exists()).toBe(false)

    // 再点正文本身也回到截断态
    await wrapper.find('.v2-detail__comment-body').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-detail__comment-body--clamped').exists()).toBe(true)
    wrapper.unmount()
  })

  it('短评论不参与折叠：点正文无动作、也不出展开钮', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-1', '短评论')], nextCursor: null, hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('.v2-detail__comment-expand').exists()).toBe(false)
    expect(wrapper.find('.v2-detail__comment-body--clamped').exists()).toBe(false)
    await wrapper.find('.v2-detail__comment-body').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-detail__comment-body--clamped').exists()).toBe(false)
    wrapper.unmount()
  })

  it('楼层回复加载失败 → 就地重试重新拉取并渲染', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '楼主'), replyCount: 2 }], nextCursor: null, hasMore: false,
    })
    contentApi.listCommentReplies.mockRejectedValueOnce(apiError('NETWORK', '网络异常', 503))
    const wrapper = await mountPage()
    await flushPromises()
    await wrapper.find('.v2-detail__replies-toggle').trigger('tap')
    await flushPromises()
    const errorRow = wrapper.find('.v2-detail__comments-error')
    expect(errorRow.exists()).toBe(true)

    contentApi.listCommentReplies.mockResolvedValue({
      items: [{ ...comment('rp-1', '回复一'), parentId: 'cm-1' }], nextCursor: null, hasMore: false,
    })
    await errorRow.trigger('tap')
    await flushPromises()
    expect(contentApi.listCommentReplies).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('回复一')
    wrapper.unmount()
  })

  it('评论长按菜单：复制内容进剪贴板并提示', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-1', '要被复制的评论')], nextCursor: null, hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    await wrapper.find('.v2-detail__comment-row').trigger('longpress')
    await flushPromises()
    const copyRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('复制内容'))
    expect(copyRow).toBeDefined()
    await copyRow!.trigger('tap')
    await flushPromises()
    expect(share.copyText).toHaveBeenCalledWith('要被复制的评论')
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已复制', icon: 'none' })
    wrapper.unmount()
  })
})

describe('v2 内容详情页 · 管理能力（长按菜单 / 处置理由 / 反向动作）', () => {
  /** 注入管理能力（能力驱动，不再看角色）。 */
  function asAdmin(): void {
    identity.me.mockResolvedValue({ userId: 'admin-1', role: 'MODERATOR', nickname: '管理员' })
    __setAbilitiesForTest(['forum.contents', 'users.act'])
  }

  it('有内容/用户能力：长按主帖出管理菜单，他人作者可处置；无能力时长按不出菜单', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    // 不再有"管理模式"黄条：管理身份不在页面顶部昭示
    expect(wrapper.find('.v2-detail__admin-banner').exists()).toBe(false)

    const vm = wrapper.vm as unknown as {
      adminPostSheetVisible: boolean
      onPostLongPress: () => void
      adminPostSheetActions: Array<{ key: string }>
    }
    vm.onPostLongPress()
    expect(vm.adminPostSheetVisible).toBe(true)
    // 作者可互动（非匿名非本人）：四项内容动作 + 三项用户动作齐全
    expect(vm.adminPostSheetActions.map((action) => action.key)).toEqual([
      'admin-hide', 'admin-delete', 'admin-pin', 'admin-feature', 'admin-mute', 'admin-ban', 'admin-view-user',
    ])
    wrapper.unmount()

    __setAbilitiesForTest([])
    contentApi.getContent.mockResolvedValue(content())
    const plain = await mountPage()
    await flushPromises()
    expect(plain.find('.v2-detail__admin-banner').exists()).toBe(false)
    const plainVm = plain.vm as unknown as { adminPostSheetVisible: boolean; onPostLongPress: () => void }
    plainVm.onPostLongPress()
    expect(plainVm.adminPostSheetVisible).toBe(false)
    plain.unmount()
  })

  it('处置动作带具体理由（不再统一写"小程序处置"），成功 toast、失败原样上屏', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      adminPostSheetVisible: boolean
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
    }
    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-hide')
    // 第二个参数是给人看的理由（≥2 字），不是固定模板
    expect(adminApi.adminHideContent).toHaveBeenCalledWith('ct-1', expect.any(String))
    expect((adminApi.adminHideContent as ReturnType<typeof vi.fn>).mock.calls[0]![1]).toContain('折叠')
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已隐藏帖子', icon: 'none' })

    await vm.onAdminPostPick('admin-pin')
    expect(adminApi.adminPinContent).toHaveBeenCalledWith('ct-1', true, expect.any(String))
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已置顶', icon: 'none' })

    await vm.onAdminPostPick('admin-feature')
    expect(adminApi.adminFeatureContent).toHaveBeenCalledWith('ct-1', true, expect.any(String))
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已加精', icon: 'none' })

    // 失败：服务端原因原样上屏（不替它编一句话）
    adminApi.adminHideContent.mockRejectedValueOnce(apiError('ADMIN_SCOPE_DENIED', '越权操作', 403))
    await vm.onAdminPostPick('admin-hide')
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '越权操作', icon: 'none' })
    wrapper.unmount()
  })

  it('反向动作：置顶/加精成功后面板给出取消置顶/取消加精（不再是单向操作）', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
      adminPostSheetActions: Array<{ key: string }>
    }
    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-pin')
    await vm.onAdminPostPick('admin-feature')
    expect(vm.adminPostSheetActions.map((action) => action.key)).toContain('admin-unpin')
    expect(vm.adminPostSheetActions.map((action) => action.key)).toContain('admin-unfeature')

    // 取消置顶/取消加精走同一个端点，动作码取反
    await vm.onAdminPostPick('admin-unpin')
    expect(adminApi.adminPinContent).toHaveBeenLastCalledWith('ct-1', false, expect.any(String))
    await vm.onAdminPostPick('admin-unfeature')
    expect(adminApi.adminFeatureContent).toHaveBeenLastCalledWith('ct-1', false, expect.any(String))
    wrapper.unmount()
  })

  it('已折叠的内容：面板把「隐藏帖子」换成「取消折叠」并调 UNFOLD', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content({ state: 'FOLDED' }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
      adminPostSheetActions: Array<{ key: string }>
    }
    vm.onPostLongPress()
    expect(vm.adminPostSheetActions.map((action) => action.key)).toContain('admin-unfold')
    await vm.onAdminPostPick('admin-unfold')
    expect(adminApi.adminUnfoldContent).toHaveBeenCalledWith('ct-1', expect.any(String))
    wrapper.unmount()
  })

  it('已下架的内容：面板只给「恢复帖子」并调 RESTORE（补上此前没有的恢复入口）', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content({ state: 'REMOVED' }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
      adminPostSheetActions: Array<{ key: string }>
    }
    vm.onPostLongPress()
    expect(vm.adminPostSheetActions.map((action) => action.key)).toEqual([
      'admin-restore', 'admin-mute', 'admin-ban', 'admin-view-user',
    ])
    await vm.onAdminPostPick('admin-restore')
    expect(adminApi.adminRestoreContent).toHaveBeenCalledWith('ct-1', expect.any(String))
    wrapper.unmount()
  })

  it('撤销条：置顶后出现撤销，点撤销反向取消置顶并复位本地标记', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      undoState: { text: string } | null
      runUndo: () => Promise<void>
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
      postPatches: { pinned?: boolean }
    }
    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-pin')
    expect(vm.undoState).toEqual(expect.objectContaining({ text: '已置顶' }))
    // 撤销条渲染在页面上（不是只存了个变量）
    expect(wrapper.find('.v2-detail__undo').exists()).toBe(true)
    expect(vm.postPatches.pinned).toBe(true)

    await vm.runUndo()
    expect(adminApi.adminPinContent).toHaveBeenLastCalledWith('ct-1', false, expect.any(String))
    expect(vm.postPatches.pinned).toBe(false)
    expect(vm.undoState).toBeNull()
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已恢复', icon: 'none' })
    wrapper.unmount()
  })

  it('撤销条：处置失败不出撤销（没有成功就没什么可回滚）', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    adminApi.adminFeatureContent.mockRejectedValueOnce(apiError('FORBIDDEN', '无权限', 403))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      undoState: { text: string } | null
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
    }
    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-feature')
    expect(vm.undoState).toBeNull()
    expect(wrapper.find('.v2-detail__undo').exists()).toBe(false)
    wrapper.unmount()
  })

  it('删除帖子：二次确认后删并返回；取消确认不发请求', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    taro.showModal.mockResolvedValue({ confirm: true, content: '搬运内容刷屏' })
    taro.navigateBack.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { onPostLongPress: () => void; onAdminPostPick: (key: string) => Promise<void> }
    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-delete')
    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({ title: '管理员删除', editable: true }))
    // 写的理由进审计；不写就回落默认那句
    expect(adminApi.adminDeleteContent).toHaveBeenCalledWith('ct-1', '搬运内容刷屏')
    expect(taro.vibrateLong).toHaveBeenCalled()
    expect(taro.navigateBack).toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.onAdminPostPick('admin-delete')
    expect(adminApi.adminDeleteContent).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('删除失败：错误原因原样 toast，不返回', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    taro.showModal.mockResolvedValue({ confirm: true })
    adminApi.adminDeleteContent.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '删除被拒', 500))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { onPostLongPress: () => void; onAdminPostPick: (key: string) => Promise<void> }
    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-delete')
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '删除被拒', icon: 'none' })
    expect(taro.navigateBack).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('禁言：主帖菜单与评论菜单共用禁言时长子菜单；档位键驱动 adminMuteUser（带理由）', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-1', '他人评论')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
      muteSheetVisible: boolean
      muteSheetActions: Array<{ key: string }>
      onMuteDurationPick: (key: string) => void
      openCommentMenu: (comment: { id: string; author?: { authorId?: string; handle?: string } }) => void
      onCommentMenuPick: (key: string) => void
    }
    expect(vm.muteSheetActions.map((action) => action.key)).toEqual(['mute-1H', 'mute-24H', 'mute-7D', 'mute-30D', 'mute-PERMANENT'])

    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-mute')
    expect(vm.muteSheetVisible).toBe(true)

    vm.onMuteDurationPick('mute-7D')
    await flushPromises()
    expect(adminApi.adminMuteUser).toHaveBeenCalledWith('a-1', '7D', expect.any(String))
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已禁言 7天', icon: 'none' })

    vm.openCommentMenu({ id: 'cm-1', author: { authorId: 'a-2', handle: '同学B' } })
    vm.onCommentMenuPick('admin-mute-comment')
    expect(vm.muteSheetVisible).toBe(true)
    vm.onMuteDurationPick('mute-PERMANENT')
    await flushPromises()
    expect(adminApi.adminMuteUser).toHaveBeenLastCalledWith('a-2', 'PERMANENT', expect.any(String))

    const calls = (adminApi.adminMuteUser as ReturnType<typeof vi.fn>).mock.calls.length
    vm.onMuteDurationPick('mute-NOPE')
    expect((adminApi.adminMuteUser as ReturnType<typeof vi.fn>).mock.calls.length).toBe(calls)
    wrapper.unmount()
  })

  it('拉黑：确认弹窗确认后 ban；取消/无作者 ID 不发请求', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    taro.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
      confirmBanAuthor: (authorId: string | undefined, label: string) => Promise<void>
    }
    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-ban')
    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({ title: '拉黑用户', editable: true }))
    // 确认框留空 → 默认理由（不把空串送服务端）
    expect(adminApi.adminBanUser).toHaveBeenCalledWith('a-1', true, '严重违规，封禁账号')
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已拉黑用户', icon: 'none' })

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.confirmBanAuthor('a-1', '同学A')
    expect(adminApi.adminBanUser).toHaveBeenCalledTimes(1)

    const modalCalls = taro.showModal.mock.calls.length
    await vm.confirmBanAuthor(undefined, '匿名')
    expect(taro.showModal.mock.calls.length).toBe(modalCalls)
    expect(adminApi.adminBanUser).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('查看主页：admin-view-user 跳作者主页（匿名作者时 openAuthorProfile 自行短路）', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { onPostLongPress: () => void; onAdminPostPick: (key: string) => Promise<void> }
    vm.onPostLongPress()
    await vm.onAdminPostPick('admin-view-user')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=a-1' })
    wrapper.unmount()
  })

  it('评论菜单：匿名评论仍可删（P0-4）；用户级处置对匿名别名不挂；本人评论只给删除', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-1', '他人评论')],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      selfUserId: string
      openCommentMenu: (comment: { id: string; author?: { authorId?: string; handle?: string; anonymous?: boolean } }) => void
      commentMenuActions: Array<{ key: string }>
      onCommentMenuPick: (key: string) => void
      commentMenuVisible: boolean
    }
    // 他人正常作者：回复/复制/举报 + 删除评论/禁言/拉黑
    vm.openCommentMenu({ id: 'cm-1', author: { authorId: 'a-9', handle: '同学C' } })
    expect(vm.commentMenuActions.map((action) => action.key)).toEqual([
      'reply', 'copy', 'report', 'admin-delete-comment', 'admin-mute-comment', 'admin-ban-comment',
    ])
    vm.onCommentMenuPick('admin-delete-comment')
    expect(adminApi.adminDeleteComment).toHaveBeenCalledWith('cm-1', expect.any(String))
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已删除评论', icon: 'none' })

    // 匿名作者：删评论仍可用（只需 commentId）；禁言/拉黑不挂（authorId 是别名）
    vm.openCommentMenu({ id: 'cm-2', author: { authorId: 'alias-9', anonymous: true } })
    expect(vm.commentMenuActions.map((action) => action.key)).toEqual([
      'reply', 'copy', 'report', 'admin-delete-comment',
    ])
    vm.onCommentMenuPick('admin-delete-comment')
    expect(adminApi.adminDeleteComment).toHaveBeenLastCalledWith('cm-2', expect.any(String))

    // 本人评论：只给行内删除语义的「删除」，不叠管理动作
    vm.selfUserId = 'a-2'
    vm.openCommentMenu({ id: 'cm-3', author: { authorId: 'a-2' } })
    expect(vm.commentMenuActions.map((action) => action.key)).toEqual(['reply', 'copy', 'delete'])
    wrapper.unmount()
  })

  it('匿名评论追溯（P2-5）：users.read 才挂入口，命中治理视角的真实作者则打开账号档案', async () => {
    __setAbilitiesForTest(['forum.contents', 'users.read'])
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-5', '匿名评论')],
      nextCursor: null,
      hasMore: false,
    })
    adminApi.adminListContentComments.mockResolvedValue({
      items: [{
        commentId: 'cm-5',
        contentId: 'c-1',
        rootId: 'cm-5',
        body: '匿名评论',
        authorId: 'real-7',
        anonymous: true,
        status: 'VISIBLE',
        replyCount: 0,
        createdAt: '2026-11-07T00:00:00Z',
      }],
      nextCursor: null,
      hasMore: false,
    })
    adminApi.adminGetUserDetail.mockResolvedValue({
      userId: 'real-7',
      tenantId: 't-1',
      displayName: '真实作者',
      banned: false,
      registeredAt: '2026-01-01T00:00:00Z',
      mutedNow: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openCommentMenu: (comment: { id: string; author?: { authorId?: string; handle?: string; anonymous?: boolean } }) => void
      commentMenuActions: Array<{ key: string }>
      onCommentMenuPick: (key: string) => void
      userCardVisible: boolean
      userCardTargetId: string
      userCardDetail: { displayName?: string } | null
    }
    // 匿名作者：公开面只有稳定别名，治理视角才有真实账号 ID，故单独给「追溯」而不是禁用处置
    vm.openCommentMenu({ id: 'cm-5', author: { authorId: 'alias-5', handle: '匿名同学', anonymous: true } })
    expect(vm.commentMenuActions.map((action) => action.key)).toEqual([
      'reply', 'copy', 'report', 'admin-delete-comment', 'admin-reveal-comment-author',
    ])
    vm.onCommentMenuPick('admin-reveal-comment-author')
    await flushPromises()
    expect(adminApi.adminListContentComments).toHaveBeenCalledWith(expect.any(String), { limit: 50 })
    expect(vm.userCardTargetId).toBe('real-7')
    expect(vm.userCardVisible).toBe(true)
    expect(adminApi.adminGetUserDetail).toHaveBeenCalledWith('real-7')
    expect(vm.userCardDetail?.displayName).toBe('真实作者')
    wrapper.unmount()
  })

  it('匿名评论追溯：治理视角这一页里没有该评论时如实提示，不拿别名去猜账号', async () => {
    __setAbilitiesForTest(['forum.contents', 'users.read'])
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-6', '匿名评论')], nextCursor: null, hasMore: false })
    adminApi.adminListContentComments.mockResolvedValue({
      items: [{
        commentId: 'cm-other',
        contentId: 'c-1',
        rootId: 'cm-other',
        body: '别的楼层',
        authorId: 'real-9',
        anonymous: false,
        status: 'VISIBLE',
        replyCount: 0,
        createdAt: '2026-11-07T00:00:00Z',
      }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openCommentMenu: (comment: { id: string; author?: { authorId?: string; anonymous?: boolean } }) => void
      onCommentMenuPick: (key: string) => void
      userCardVisible: boolean
    }
    vm.openCommentMenu({ id: 'cm-6', author: { authorId: 'alias-6', anonymous: true } })
    vm.onCommentMenuPick('admin-reveal-comment-author')
    await flushPromises()
    expect(adminApi.adminGetUserDetail).not.toHaveBeenCalled()
    expect(vm.userCardVisible).toBe(false)
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '这一页里没有该评论，请稍后重试', icon: 'none' })
    wrapper.unmount()
  })

  it('管理菜单关闭事件：遮罩/面板 close 均收起（两个管理 sheet 同口径）', async () => {
    asAdmin()
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      adminPostSheetVisible: boolean
      muteSheetVisible: boolean
      onPostLongPress: () => void
      onAdminPostPick: (key: string) => Promise<void>
    }
    // 模板顺序：⋯菜单(0) / 评论菜单(1) / 主帖管理菜单(2) / 禁言时长(3)
    const sheets = wrapper.findAllComponents(FeigeActionSheet)
    expect(sheets).toHaveLength(4)
    vm.onPostLongPress()
    expect(vm.adminPostSheetVisible).toBe(true)
    sheets[2]!.vm.$emit('close')
    expect(vm.adminPostSheetVisible).toBe(false)
    await vm.onAdminPostPick('admin-mute')
    expect(vm.muteSheetVisible).toBe(true)
    sheets[3]!.vm.$emit('close')
    expect(vm.muteSheetVisible).toBe(false)
    wrapper.unmount()
  })

  it('微信分享卡片：标题优先标题、正文首行兜底、再兜底站点名；落地页即本页路由', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const build = shareCallback.current as unknown as () => { title: string; path: string }
    expect(build().title).toBe('标题')
    expect(build().path).toBe('/v2/pages/content-detail/index?id=ct-1')

    // 无标题：正文首行前 40 字兜底
    contentApi.getContent.mockResolvedValue(content({ title: undefined, body: '第一行内容\n第二行内容' }))
    const noTitle = await mountPage()
    await flushPromises()
    expect((shareCallback.current as unknown as () => { title: string })()!.title).toBe('第一行内容')

    // 标题正文双缺：站点名兜底
    contentApi.getContent.mockResolvedValue(content({ title: undefined, body: undefined }))
    const bare = await mountPage()
    await flushPromises()
    expect((shareCallback.current as unknown as () => { title: string })()!.title).toBe('校园圈子')
    wrapper.unmount()
    noTitle.unmount()
    bare.unmount()
  })

  it('loadSelf 失败：身份置空（不卡在loading），页面其余功能照常', async () => {
    identity.me.mockRejectedValue(new Error('me failed'))
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { state: string; selfUserId: string; selfNickname: string }
    expect(vm.state).toBe('success')
    expect(vm.selfUserId).toBe('')
    expect(vm.selfNickname).toBe('')
    wrapper.unmount()
  })

  it('受限视图：「去完成学生认证」跳认证页', async () => {
    contentApi.getContent.mockResolvedValue(content({ accessGranted: false, body: undefined, excerpt: '认证后可见' }))
    const wrapper = await mountPage()
    await flushPromises()
    const goVerify = wrapper.find('.v2-detail__retry')
    expect(goVerify.exists()).toBe(true)
    await goVerify.trigger('tap')
    // 受限视图的引导仍走旧认证入口（composer 错误条才走 verification 页）。
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    wrapper.unmount()
  })
})

describe('v2 内容详情页 · 评论/楼中楼 DOM 交互与折叠', () => {
  it('评论行 DOM：点头像/昵称进主页；点赞键走 COMMENT 表态；本人评论出行内删除', async () => {
    identity.me.mockResolvedValue({ userId: 'self-1', nickname: '本人' })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '我的评论'), author: { authorId: 'self-1', handle: '本人', verification: 'VERIFIED' } }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.deleteComment.mockResolvedValue(undefined)
    taro.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountPage()
    await flushPromises()

    // 头像列与昵称均可进主页（DOM 两处入口同走 openCommenter）
    await wrapper.find('.v2-detail__comment-avatar-col').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=self-1' })
    await wrapper.find('.v2-detail__comment-author').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledTimes(2)

    // 点赞键（comment-foot 第一格）
    const likeAct = wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[0]!
    await likeAct.trigger('tap')
    await flushPromises()
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'COMMENT', targetId: 'cm-1', kind: 'LIKE' })

    // 本人评论：行内删除入口渲染并经点击完成软删
    const del = wrapper.find('.v2-detail__comment-delete')
    expect(del.exists()).toBe(true)
    await del.trigger('tap')
    await flushPromises()
    expect(contentApi.deleteComment).toHaveBeenCalledWith('cm-1')
    expect(wrapper.text()).toContain('[评论已删除]')
    wrapper.unmount()
  })

  it('楼中楼 DOM：回复行点赞/回复键/删除/长按菜单/收起与更多回复全部经 DOM 触发', async () => {
    identity.me.mockResolvedValue({ userId: 'self-1', nickname: '本人' })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '主楼层'), replyCount: 2, replyAuthors: [{ authorId: 'a-2', handle: '同学B' }] }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockResolvedValue({
      items: [
        { ...comment('cm-r1', '这是回复'), parentId: 'cm-1', reactionCount: 1, author: { authorId: 'self-1', handle: '本人' } },
        { ...comment('cm-r2', '长'.repeat(120)), parentId: 'cm-1', author: { authorId: 'a-9', handle: '同学C' } },
      ],
      nextCursor: 'cur-2',
      hasMore: true,
    })
    contentApi.deleteComment.mockResolvedValue(undefined)
    taro.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      expandedReplies: Record<string, boolean>
      toggleReplies: (comment: { id: string }) => Promise<void>
      commentLikedReactions: Record<string, string>
    }
    await vm.toggleReplies({ id: 'cm-1' })
    await flushPromises()

    // 回复行头像/昵称 → 主页
    await wrapper.find('.v2-detail__reply-avatar').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=self-1' })
    await wrapper.find('.v2-detail__reply-author').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledTimes(2)

    // 回复行点赞键
    await wrapper.find('.v2-detail__reply .v2-detail__comment-act').trigger('tap')
    await flushPromises()
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'COMMENT', targetId: 'cm-r1', kind: 'LIKE' })

    // 长评论回复：折叠 → 展开 → 再收起（正文点击与展开钮两条路都走 DOM）
    const replyBodies = wrapper.findAll('.v2-detail__reply-body')
    const longBody = replyBodies.find((node) => node.text().includes('长长')) ?? replyBodies[replyBodies.length - 1]!
    expect(longBody.classes()).toContain('v2-detail__reply-body--clamped')
    const expand = wrapper.findAll('.v2-detail__comment-expand')[0]!
    expect(expand.text()).toBe('展开')
    await expand.trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-detail__comment-expand')[0]!.text()).toBe('收起')
    await wrapper.findAll('.v2-detail__comment-expand')[0]!.trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-detail__comment-expand')[0]!.text()).toBe('展开')

    // 回复行删除（本人评论）
    await wrapper.find('.v2-detail__reply .v2-detail__comment-delete').trigger('tap')
    await flushPromises()
    expect(contentApi.deleteComment).toHaveBeenCalledWith('cm-r1')

    // 更多回复 → 翻页续传（游标 cur-2）
    contentApi.listCommentReplies.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const more = wrapper.findAll('.v2-detail__replies-toggle').find((node) => node.text().includes('查看更多回复'))
    expect(more).toBeDefined()
    await more!.trigger('tap')
    await flushPromises()
    expect(contentApi.listCommentReplies).toHaveBeenLastCalledWith('cm-1', { limit: 20, cursor: 'cur-2' })

    // 收起回复（hasMore 已尽 → 文案切「收起回复」）
    const collapse = wrapper.findAll('.v2-detail__replies-toggle').find((node) => node.text().includes('收起回复'))
    expect(collapse).toBeDefined()
    await collapse!.trigger('tap')
    expect(vm.expandedReplies['cm-1']).toBe(false)
    wrapper.unmount()
  })

  it('楼中楼 DOM：回复行回复键打开回复抽屉并 @ 被回复人；长按回复出行操作菜单', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '主楼层'), replyCount: 1 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockResolvedValue({
      items: [{ ...comment('cm-r1', '这是回复'), parentId: 'cm-1', replyToAuthor: { authorId: 'a-9', handle: '被回复人' } }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      toggleReplies: (comment: { id: string }) => Promise<void>
      replyTarget: { commentId: string; handle: string } | null
      replySheetVisible: boolean
      openCommentMenu: (comment: { id: string }) => void
      commentMenuVisible: boolean
    }
    await vm.toggleReplies({ id: 'cm-1' })
    await flushPromises()

    // 回复行第二格 = 回复键（第一格是点赞）：打开抽屉并 @ 被回复人
    const replyActs = wrapper.findAll('.v2-detail__reply .v2-detail__comment-act')
    await replyActs[1]!.trigger('tap')
    await flushPromises()
    expect(vm.replyTarget?.commentId).toBe('cm-1')
    expect(vm.replyTarget?.handle).toBe('同学B')
    expect(vm.replySheetVisible).toBe(true)
    // 契约 replyToAuthor 撤销后：抽屉占位回退楼层作者（同学B），不再渲染被回复人快照
    expect(wrapper.text()).toContain('回复 @同学B')

    // 长按回复行 → 操作菜单（举报入口在回复上同样可达）
    await wrapper.find('.v2-detail__reply').trigger('longpress')
    await flushPromises()
    expect(vm.commentMenuVisible).toBe(true)
    wrapper.unmount()
  })

  it('长评论折叠：回复长文同样默认截断并可展开/收起', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '主楼层'), replyCount: 1 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockResolvedValue({
      items: [{ ...comment('cm-r-long', '回'.repeat(150)), parentId: 'cm-1' }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { toggleReplies: (comment: { id: string }) => Promise<void> }
    await vm.toggleReplies({ id: 'cm-1' })
    await flushPromises()
    const body = wrapper.find('.v2-detail__reply-body')
    expect(body.classes()).toContain('v2-detail__reply-body--clamped')
    await wrapper.find('.v2-detail__comment-expand').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-detail__reply-body').classes()).not.toContain('v2-detail__reply-body--clamped')
    wrapper.unmount()
  })

  it('作者徽章：评论作者与主帖作者同 ID 才标「· 作者」；匿名/脱敏作者不标', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [
        { ...comment('cm-op', '楼主本人评论'), author: { authorId: 'a-1', handle: '同学A' } },
        { ...comment('cm-x', '路人评论'), author: { authorId: 'a-9', handle: '同学C' } },
      ],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const opBadges = wrapper.findAll('.v2-detail__comment-op')
    expect(opBadges).toHaveLength(1)
    expect(wrapper.text()).toContain('· 作者')

    // 主帖作者匿名：徽章判定直接短路，任何评论都不标
    contentApi.getContent.mockResolvedValue(content({ author: { authorId: 'a-1', handle: '匿名', anonymous: true } }))
    const anon = await mountPage()
    await flushPromises()
    expect(anon.findAll('.v2-detail__comment-op')).toHaveLength(0)
    wrapper.unmount()
    anon.unmount()
  })

  it('评论作者兜底：无作者渲染「匿」占位与「匿名同学」；脱敏作者不可跳主页', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '匿名评论'), author: null }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.text()).toContain('匿名同学')
    const navCalls = taro.navigateTo.mock.calls.length
    await wrapper.find('.v2-detail__comment-avatar-col').trigger('tap')
    expect(taro.navigateTo.mock.calls.length).toBe(navCalls)
    wrapper.unmount()
  })

  it('匿名主帖（§3.4）：persona 名 + 「匿名」角标 + 卡通头像 + 不出关注/私信；无 handle 时不臆造 URL', async () => {
    contentApi.getContent.mockResolvedValue(content({
      author: { authorId: 'alias-1', handle: '真实姓名', anonymous: true, anonymousName: '秋天的木', anonymousAvatar: 'panda' },
    }))
    contentApi.listComments.mockResolvedValue(emptyComments())
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('.v2-detail__author-handle').text()).toBe('秋天的木')
    expect(wrapper.text()).not.toContain('真实姓名')
    expect(wrapper.find('.v2-detail__anon-tag').exists()).toBe(true)
    // persona 头像：契约 key → 本地 png（打包内 URL，不再是把枚举 key 当 URL 的臆造实现）
    expect(wrapper.find('.v2-detail__author .v2-detail__avatar-img').attributes('src')).toContain('panda')
    // 匿名作者不可互动：关注/私信入口不渲染
    expect(wrapper.find('.v2-detail__follow-btn').exists()).toBe(false)
    expect(wrapper.find('.v2-detail__dm-btn').exists()).toBe(false)
    wrapper.unmount()
  })

  it('本人匿名帖（§3.6 本人视角）：ownedByViewer 识别本人 → 真实昵称 + 「对外展示为」辅助行；评论 ownedByViewer 出「删除」', async () => {
    contentApi.getContent.mockResolvedValue(content({
      ownedByViewer: true,
      author: { authorId: 'alias-1', handle: '真实姓名', anonymous: true, anonymousName: '秋天的木', anonymousAvatar: 'panda' },
    }))
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-me', '我的匿名评论'), ownedByViewer: true, author: { authorId: 'alias-9', anonymous: true, anonymousName: '秋天的柚' } }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    // 本人视角：作者行显示真实昵称（服务端对本人下发 handle），化名只出现在辅助行
    expect(wrapper.find('.v2-detail__author-handle').text()).toBe('真实姓名')
    expect(wrapper.find('.v2-detail__anon-displayed').text()).toBe('对外展示为：秋天的木')
    // 本人匿名评论（契约 ownedByViewer）：出「删除」入口，且「作者」标逻辑保留（此例非楼主）
    const deleteLink = wrapper.findAll('.v2-detail__comment-delete').find((node) => node.text() === '删除')
    expect(deleteLink).toBeDefined()
    wrapper.unmount()
  })

  it('已删评论不长按出菜单、不参与举报；评论举报目标为 DELETED 时向导不开', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '已删评论'), state: 'DELETED' }],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openCommentMenu: (comment: { id: string; state: string }) => void
      commentMenuVisible: boolean
      openCommentReport: (comment: { id: string; state: string }) => void
      reportTarget: { kind: string; id: string } | null
      reportSheetOpen: boolean
    }
    vm.openCommentMenu({ id: 'cm-1', state: 'DELETED' })
    expect(vm.commentMenuVisible).toBe(false)
    vm.openCommentReport({ id: 'cm-1', state: 'DELETED' })
    expect(vm.reportTarget).toBeNull()
    expect(vm.reportSheetOpen).toBe(false)
    wrapper.unmount()
  })

  it('折叠态迷你头像堆叠：服务端预览超过 3 个只取前 3', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      miniStackOf: (comment: { id: string; replyAuthors?: Array<{ authorId: string; handle?: string }> | null }) => Array<{ key: string; initial: string }>
    }
    const stack = vm.miniStackOf({
      id: 'cm-1',
      replyAuthors: [
        { authorId: 'a', handle: '甲' },
        { authorId: 'b', handle: '乙' },
        { authorId: 'c', handle: '丙' },
        { authorId: 'd', handle: '丁' },
      ],
    })
    expect(stack.map((item) => item.initial)).toEqual(['甲', '乙', '丙'])
    wrapper.unmount()
  })
})

describe('v2 内容详情页 · 回复编辑器会话隔离', () => {
  beforeEach(() => {
    restriction.assertWriteAllowed.mockReset().mockResolvedValue(true)
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [
        { ...comment('cm-a', '甲的楼层'), author: { authorId: 'author-a', handle: '甲' } },
        { ...comment('cm-b', '乙的楼层'), author: { authorId: 'author-b', handle: '乙' } },
      ], nextCursor: null, hasMore: false,
    })
    contentApi.listFollows.mockResolvedValue(emptyComments())
    contentApi.createComment.mockReset().mockResolvedValue(comment('cm-new', '独立评论'))
    contentApi.replyToComment.mockReset().mockResolvedValue({ ...comment('rp-new', '纯文字'), parentId: 'cm-b' })
    taro.chooseMedia.mockImplementation(() => undefined)
    mediaApi.uploadMediaFile.mockReset().mockResolvedValue({ id: 'md-a', state: 'AVAILABLE', mimeType: 'image/jpeg' })
  })

  it.each(['主评论', '楼层回复'])('%s附件受限后保留正文、帮助可达，手动重试才再发', async kind => {
    const denied = new V2ApiError({ code: 'SCHOOL_ACTION_DENIED', number: 30007, httpStatus: 403,
      message: '本校暂停论坛附件', traceId: 'upload-test', retryable: false,
      details: { recovery: 'SCHOOL_HELP' }, envelope: true })
    mediaApi.uploadMediaFile.mockRejectedValueOnce(denied).mockResolvedValueOnce({ id: 'retry-ok', state: 'AVAILABLE', mimeType: 'image/png' })
    const wrapper = await mountPage()
    try {
      if (kind === '主评论') await wrapper.find('.v2-detail__replybar').trigger('tap')
      else await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
      await wrapper.find('.v2-detail__sheet-input').setValue('附件测试草稿')
      await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
      taro.chooseMedia.mock.calls.at(-1)![0].success({ tempFiles: [{ tempFilePath: 'tmp://kept.png' }] })
      await flushPromises()
      expect(wrapper.find('.v2-detail__composer-errorbar').text()).toContain('本校暂停论坛附件')
      await wrapper.find('.v2-detail__composer-remedy').trigger('tap')
      expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/help/index' })
      taro.useDidHide.mock.calls.at(-1)![0]()
      taro.useDidShow.mock.calls.at(-1)![0]()
      await flushPromises()
      expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(1)
      expect((wrapper.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('附件测试草稿')
      await wrapper.find('.v2-detail__sheet-media-mask').trigger('tap')
      await flushPromises()
      expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(2)
      expect(wrapper.find('.v2-detail__composer-remedy').exists()).toBe(false)
    } finally { wrapper.unmount() }
  })

  it('旧 H5 无 :has 时回复栏显隐随当前页生命周期恢复', async () => {
    vi.stubEnv('TARO_ENV', 'h5')
    const wrapper = await mountPage()
    try {
      await wrapper.find('.v2-detail__replybar').trigger('tap')
      expect(document.body.hasAttribute('data-forum-composer')).toBe(true)
      taro.useDidHide.mock.calls.at(-1)![0]()
      expect(document.body.hasAttribute('data-forum-composer')).toBe(false)
      taro.useDidShow.mock.calls.at(-1)![0]()
      expect(document.body.hasAttribute('data-forum-composer')).toBe(true)
      await wrapper.find('.v2-detail__sheet-cancel').trigger('tap')
      expect(document.body.hasAttribute('data-forum-composer')).toBe(false)
    } finally {
      wrapper.unmount()
      vi.unstubAllEnvs()
    }
  })

  it.each(['主评论', '楼层回复', '上传图片'])('同一会话在真实 client 处理%s时续期，保留编辑会话与回执', async kind => {
    const makeToken = (nonce: number) => `fixture.${btoa(JSON.stringify({ ...sessionClaims, jti: nonce }))}.fixture`
    const before = makeToken(1)
    const after = makeToken(2)
    const storage = new Map<string, unknown>([['v2_access_token', before], ['v2_refresh_token', 'refresh-fixture'],
      ['v2_token_expires_at', Date.now() + 1000]])
    taro.getStorageSync.mockImplementation(key => storage.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => storage.set(key, value))
    taro.removeStorageSync.mockImplementation(key => storage.delete(key))
    const { onTokensLifecycle } = await import('../../services/api/client')
    const { useSessionStore, syncSessionWithTokensEvent } = await import('../../stores/session')
    useSessionStore().syncFromStorage()
    const stop = onTokensLifecycle(syncSessionWithTokensEvent)
    const real = await vi.importActual<typeof import('../../services/api/content')>('../../services/api/content')
    contentApi.createComment.mockImplementationOnce(real.createComment)
    contentApi.replyToComment.mockImplementationOnce(real.replyToComment)
    if (kind === '上传图片') {
      const media = await vi.importActual<typeof import('../../services/api/media')>('../../services/api/media')
      contentApi.createMedia.mockImplementationOnce(real.createMedia)
      contentApi.completeMediaUpload.mockImplementationOnce(real.completeMediaUpload)
      contentApi.uploadMediaBytes.mockImplementationOnce(real.uploadMediaBytes)
      mediaApi.uploadMediaFile.mockImplementationOnce((input, options) => media.uploadMediaFile({
        ...input, file: { arrayBuffer: async () => new Uint8Array([1, 2, 3]).buffer } as Blob,
      }, options))
    }
    const writes: string[] = []
    taro.request.mockImplementation(async req => {
      if (req.url.endsWith('/refresh')) return { statusCode: 200, data: {
        accessToken: after, refreshToken: 'rotated-fixture', tokenType: 'Bearer', expiresInSeconds: 7200 } }
      if (req.url.endsWith('/media') || req.url.endsWith('/complete')) return { statusCode: 200, data: {
        id: 'renewed-media', state: req.url.endsWith('/complete') ? 'AVAILABLE' : 'PENDING_UPLOAD',
        mimeType: 'image/png', uploadUrl: 'https://storage.example.test/signed' } }
      if (req.method === 'POST' && /\/(comments|replies)$/.test(req.url)) writes.push(req.header.Authorization)
      return { statusCode: 200, data: comment('new', '续期中的输入') }
    })
    const wrapper = await mountPage()
    try {
      if (kind === '楼层回复') await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
      else await wrapper.find('.v2-detail__replybar').trigger('tap')
      if (kind === '上传图片') {
        await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
        taro.chooseMedia.mock.calls[0]![0].success({ tempFiles: [{ tempFilePath: 'tmp://renewed.png' }] })
        await flushPromises()
        expect((wrapper.vm as unknown as { composerMediaIds: string[] }).composerMediaIds).toEqual(['renewed-media'])
      }
      await wrapper.find('.v2-detail__sheet-input').setValue('续期中的输入')
      await wrapper.find('.v2-detail__sheet-post').trigger('tap')
      await flushPromises()
      expect(writes).toEqual([`Bearer ${after}`])
      expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(false)
      expect([...storage.keys()].filter(k => k.startsWith('v2_forum_reply:'))).toEqual([])
    } finally { stop(); wrapper.unmount(); useSessionStore().reset() }
  })

  it('抽屉取消回复目标后，新主评论正文和待审附件在冷启动时回到主评论', async () => {
    const memory = new Map<string, string>()
    taro.getStorageSync.mockImplementation(key => memory.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => memory.set(key, value))
    taro.removeStorageSync.mockImplementation(key => memory.delete(key))
    const first = await mountPage()
    await first.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await first.find('.v2-detail__sheet-input').setValue('将放弃的楼层回复')
    taro.useDidHide.mock.calls.at(-1)![0]()
    taro.useDidShow.mock.calls.at(-1)![0]()
    await first.find('.v2-detail__sheet .v2-detail__replytarget-cancel').trigger('tap')
    await first.find('.v2-detail__sheet-input').setValue('保留在主评论的正文')
    mediaApi.uploadMediaFile.mockResolvedValueOnce({ id: 'held-primary', state: 'SCANNING', mimeType: 'image/png' })
    await first.find('.v2-detail__sheet-media-add').trigger('tap')
    taro.chooseMedia.mock.calls[0]![0].success({ tempFiles: [{ tempFilePath: 'tmp://held' }] })
    await flushPromises()
    taro.useDidHide.mock.calls.at(-1)![0]()
    first.unmount()
    const second = await mountPage()
    contentApi.getMyMediaStatus.mockResolvedValueOnce({ id: 'held-primary', state: 'SCANNING', attachable: false })
    await second.find('.v2-detail__replybar').trigger('tap')
    await flushPromises()
    expect((second.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('保留在主评论的正文')
    expect(second.find('.v2-detail__sheet-media-status').text()).toContain('待审核')
    expect(contentApi.getMyMediaStatus).toHaveBeenCalledWith('held-primary')
    await second.find('.v2-detail__sheet-cancel').trigger('tap')
    await second.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    expect((second.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('')
    second.unmount()
  })

  it('楼中楼待审附件随原目标恢复，移除图片和取消草稿均隔离慢响应', async () => {
    const memory = new Map<string, string>()
    taro.getStorageSync.mockImplementation(key => memory.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => memory.set(key, value))
    taro.removeStorageSync.mockImplementation(key => memory.delete(key))
    const first = await mountPage()
    await first.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await first.find('.v2-detail__sheet-input').setValue('楼层甲的待审草稿')
    mediaApi.uploadMediaFile.mockResolvedValueOnce({ id: 'held-floor', state: 'SCANNING', mimeType: 'image/png' })
    await first.find('.v2-detail__sheet-media-add').trigger('tap')
    taro.chooseMedia.mock.calls[0]![0].success({ tempFiles: [{ tempFilePath: 'tmp://must-not-persist' }] })
    await flushPromises()
    first.unmount()
    expect([...memory.values()].join('')).not.toContain('tmp://')
    const second = await mountPage()
    await second.find('.v2-detail__replybar').trigger('tap')
    expect((second.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('')
    await second.find('.v2-detail__sheet-cancel').trigger('tap')
    let finish!: (status: object) => void
    contentApi.getMyMediaStatus.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    await second.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    expect((second.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('楼层甲的待审草稿')
    await second.find('.v2-detail__sheet-media-remove').trigger('tap')
    await second.find('.v2-detail__sheet-cancel').trigger('tap')
    await second.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    finish({ id: 'held-floor', state: 'AVAILABLE', attachable: true })
    await flushPromises()
    expect(second.findAll('.v2-detail__sheet-media-item')).toHaveLength(0)
    expect((second.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('')
    second.unmount()
  })

  it('回复上传待审时阻止发送，批准后刷新并复用原引用', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    await wrapper.find('.v2-detail__sheet-input').setValue('带图回复')
    mediaApi.uploadMediaFile.mockResolvedValueOnce({ id: 'm-review', state: 'SCANNING', mimeType: 'image/jpeg' })
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    taro.chooseMedia.mock.calls[0]![0].success({ tempFiles: [{ tempFilePath: 'tmp://review.png' }] })
    await flushPromises()
    await wrapper.find('.v2-detail__sheet-post').trigger('tap')
    expect(contentApi.createComment).not.toHaveBeenCalled()
    contentApi.getMyMediaStatus.mockResolvedValue({ id: 'm-review', state: 'AVAILABLE', attachable: true })
    await wrapper.find('.v2-detail__sheet-media-mask').trigger('tap')
    await flushPromises()
    expect((wrapper.vm as unknown as { commentError: string }).commentError).toBe('')
    await wrapper.find('.v2-detail__sheet-post').trigger('tap')
    await flushPromises()
    expect(contentApi.createComment.mock.calls[0][1]).toMatchObject({ mediaIds: ['m-review'] })
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it.each(['回复乙', '独立评论'])('主动取消甲后%s：清空正文、已上传附件与旧目标，纯文字准确发送', async (next) => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-input').setValue('只给甲的草稿')
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    const choice = taro.chooseMedia.mock.calls[0]![0] as { success: (value: object) => void }
    choice.success({ tempFiles: [{ tempFilePath: 'tmp://a.png' }] })
    await flushPromises()
    expect(wrapper.findAll('.v2-detail__sheet-media-item')).toHaveLength(1)

    await wrapper.find('.v2-detail__sheet-cancel').trigger('tap')
    if (next === '回复乙') {
      await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[3]!.trigger('tap')
    } else {
      await wrapper.find('.v2-detail__replybar').trigger('tap')
    }
    expect((wrapper.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('')
    expect(wrapper.findAll('.v2-detail__sheet-media-item')).toHaveLength(0)
    expect(wrapper.find('.v2-detail__anon-row').exists()).toBe(false)
    const vm = wrapper.vm as unknown as { replyTarget: { commentId: string } | null }
    expect(vm.replyTarget?.commentId ?? null).toBe(next === '回复乙' ? 'cm-b' : null)

    await wrapper.find('.v2-detail__sheet-input').setValue('纯文字')
    await wrapper.find('.v2-detail__sheet-post').trigger('tap')
    await flushPromises()
    if (next === '回复乙') {
      expect(contentApi.replyToComment).toHaveBeenCalledWith('cm-b', {
        body: '纯文字', replyToCommentId: 'cm-b',
      }, expect.objectContaining({ idempotencyKey: expect.any(String) }))
      expect(contentApi.createComment).not.toHaveBeenCalled()
    } else {
      expect(contentApi.createComment).toHaveBeenCalledWith('ct-1', {
        body: '纯文字',
      }, expect.objectContaining({ idempotencyKey: expect.any(String) }))
      expect(contentApi.replyToComment).not.toHaveBeenCalled()
    }
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(false)
    wrapper.unmount()
  })

  it.each(['取消目标', '直接换楼'])('%s也隔离甲的草稿和附件', async (action) => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-input').setValue('甲的草稿')
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    const choice = taro.chooseMedia.mock.calls[0]![0] as { success: (value: object) => void }
    choice.success({ tempFiles: [{ tempFilePath: 'tmp://a.png' }] })
    await flushPromises()
    if (action === '取消目标') {
      await wrapper.find('.v2-detail__sheet .v2-detail__replytarget-cancel').trigger('tap')
    } else {
      await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[3]!.trigger('tap')
    }
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(true)
    expect((wrapper.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('')
    expect(wrapper.findAll('.v2-detail__sheet-media-item')).toHaveLength(0)
    expect(wrapper.find('.v2-detail__anon-row').exists()).toBe(false)
    wrapper.unmount()
  })

  it.each(['保持关闭', '关闭重开', '直接换楼'])('延迟选图返回时%s：不启动旧会话上传', async (action) => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    const choice = taro.chooseMedia.mock.calls[0]![0] as { success: (value: object) => void }
    if (action !== '直接换楼') await wrapper.find('.v2-detail__sheet-cancel').trigger('tap')
    if (action !== '保持关闭') {
      await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[3]!.trigger('tap')
    }
    choice.success({ tempFiles: [{ tempFilePath: 'tmp://late-a.png' }] })
    await flushPromises()
    expect(mediaApi.uploadMediaFile).not.toHaveBeenCalled()
    expect((wrapper.vm as unknown as { composerMedia: unknown[] }).composerMedia).toEqual([])
    wrapper.unmount()
  })

  it('取消甲的在途多图上传后，旧结果不能追加后续图片或覆盖乙的附件', async () => {
    let finishOld!: (media: { id: string }) => void
    mediaApi.uploadMediaFile.mockImplementationOnce(() => new Promise((resolve) => { finishOld = resolve }))
      .mockResolvedValue({ id: 'md-b', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    const oldChoice = taro.chooseMedia.mock.calls[0]![0] as { success: (value: object) => void }
    oldChoice.success({ tempFiles: [{ tempFilePath: 'tmp://a1.png' }, { tempFilePath: 'tmp://a2.png' }] })
    await flushPromises()
    await wrapper.find('.v2-detail__sheet-cancel').trigger('tap')
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[3]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    expect(taro.chooseMedia).toHaveBeenCalledTimes(2)
    const newChoice = taro.chooseMedia.mock.calls[1]![0] as { success: (value: object) => void }
    newChoice.success({ tempFiles: [{ tempFilePath: 'tmp://b.png' }] })
    await flushPromises()
    finishOld({ id: 'md-old-a' })
    await flushPromises()
    expect(mediaApi.uploadMediaFile.mock.calls.map(([input]) => input.filePath)).toEqual(['tmp://a1.png', 'tmp://b.png'])
    expect((wrapper.vm as unknown as { composerMediaIds: string[] }).composerMediaIds).toEqual(['md-b'])
    wrapper.unmount()
  })

  it.each(['楼层回复', '独立评论'])('%s发送超时保留完整草稿，原样重试复用同一幂等键', async (kind) => {
    const api = kind === '楼层回复' ? contentApi.replyToComment : contentApi.createComment
    api.mockRejectedValueOnce(new NetworkError('request:fail timeout'))
    const wrapper = await mountPage()
    if (kind === '楼层回复') {
      await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    } else {
      await wrapper.find('.v2-detail__replybar').trigger('tap')
    }
    await wrapper.find('.v2-detail__sheet-input').setValue('保留给甲的内容')
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    const choice = taro.chooseMedia.mock.calls[0]![0] as { success: (value: object) => void }
    choice.success({ tempFiles: [{ tempFilePath: 'tmp://a.png' }] })
    await flushPromises()
    await wrapper.find('.v2-detail__sheet-post').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(true)
    expect((wrapper.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('保留给甲的内容')
    expect(wrapper.find('.v2-detail__anon-row').exists()).toBe(false)
    expect(wrapper.findAll('.v2-detail__sheet-media-item')).toHaveLength(1)
    expect(wrapper.text()).toContain('网络不稳定，请检查网络后重试')
    expect((wrapper.vm as unknown as { replyTarget: { commentId: string } | null }).replyTarget?.commentId ?? null)
      .toBe(kind === '楼层回复' ? 'cm-a' : null)
    await wrapper.find('.v2-detail__sheet-post').trigger('tap')
    await flushPromises()
    expect(api).toHaveBeenCalledTimes(2)
    expect(api.mock.calls[1].slice(0, 2)).toEqual(api.mock.calls[0].slice(0, 2))
    expect(api.mock.calls[1][2].idempotencyKey).toBe(api.mock.calls[0][2].idempotencyKey)
    expect(api.mock.calls[0]![1]).toMatchObject({ body: '保留给甲的内容', mediaIds: ['md-a'] })
    expect(api.mock.calls[0]![1]).not.toHaveProperty('anonymous')
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(false)
    wrapper.unmount()
  })

  it.each([
    ['楼层回复', '成功'], ['楼层回复', '失败'], ['独立评论', '成功'], ['独立评论', '失败'],
  ])('旧%s请求%s晚到时，乙的新编辑器不被关闭、清空或注入错误', async (kind, outcome) => {
    let finishOld!: (value: unknown) => void
    const api = kind === '楼层回复' ? contentApi.replyToComment : contentApi.createComment
    api.mockImplementationOnce(() => new Promise((resolve, reject) => {
      finishOld = outcome === '成功' ? resolve : reject
    }))
    const wrapper = await mountPage()
    if (kind === '楼层回复') {
      await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    } else {
      await wrapper.find('.v2-detail__replybar').trigger('tap')
    }
    await wrapper.find('.v2-detail__sheet-input').setValue('旧请求')
    await wrapper.find('.v2-detail__sheet-post').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-detail__sheet-cancel').trigger('tap')
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[3]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-input').setValue('乙的新草稿')
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    const choice = taro.chooseMedia.mock.calls[0]![0] as { success: (value: object) => void }
    choice.success({ tempFiles: [{ tempFilePath: 'tmp://b.png' }] })
    await flushPromises()
    finishOld(outcome === '成功' ? comment('old-result', '旧请求') : new NetworkError('request:fail timeout'))
    await flushPromises()
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(true)
    expect((wrapper.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('乙的新草稿')
    expect((wrapper.vm as unknown as { replyTarget: { commentId: string } | null }).replyTarget?.commentId).toBe('cm-b')
    expect(wrapper.find('.v2-detail__anon-row').exists()).toBe(false)
    expect(wrapper.findAll('.v2-detail__sheet-media-item')).toHaveLength(1)
    expect(wrapper.find('.v2-detail__composer-error').exists()).toBe(false)
    wrapper.unmount()
  })

  it('写入守卫异步返回前改换目标，旧发送不发请求也不收起新草稿', async () => {
    let allowOld!: (allowed: boolean) => void
    restriction.assertWriteAllowed.mockImplementationOnce(() => new Promise((resolve) => { allowOld = resolve }))
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-input').setValue('甲的内容')
    await wrapper.find('.v2-detail__sheet-post').trigger('tap')
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[3]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-input').setValue('乙的新草稿')
    allowOld(true)
    await flushPromises()
    expect(contentApi.replyToComment).not.toHaveBeenCalled()
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(true)
    expect((wrapper.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value).toBe('乙的新草稿')
    wrapper.unmount()
  })

  it.each(['保持关闭', '回复乙', '独立评论', '页面卸载'])('正常回复成功关闭后的异步楼层定位：%s', async (next) => {
    const callbacks: Array<() => void> = []
    taro.nextTick.mockImplementationOnce((callback: () => void) => { callbacks.push(callback) })
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[1]!.trigger('tap')
    await wrapper.find('.v2-detail__sheet-input').setValue('正常回复甲')
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    const choice = taro.chooseMedia.mock.calls[0]![0] as { success: (value: object) => void }
    await wrapper.find('.v2-detail__sheet-post').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(false)
    expect(callbacks).toHaveLength(1)
    expect(taro.pageScrollTo).not.toHaveBeenCalled()

    // 成功关闭仍使该会话的延迟选图失效，允许定位不应重新允许旧附件。
    choice.success({ tempFiles: [{ tempFilePath: 'tmp://late-after-success.png' }] })
    await flushPromises()
    expect(mediaApi.uploadMediaFile).not.toHaveBeenCalled()

    if (next === '回复乙') {
      await wrapper.findAll('.v2-detail__comment-foot .v2-detail__comment-act')[3]!.trigger('tap')
      await wrapper.find('.v2-detail__sheet-input').setValue('乙的新草稿')
    } else if (next === '独立评论') {
      await wrapper.find('.v2-detail__replybar').trigger('tap')
      await wrapper.find('.v2-detail__sheet-input').setValue('新的独立评论')
    } else if (next === '页面卸载') {
      wrapper.unmount()
    }

    callbacks[0]!()
    if (next === '保持关闭') {
      expect(taro.pageScrollTo).toHaveBeenCalledExactlyOnceWith({ selector: '#c-cm-a', duration: 300 })
    } else {
      expect(taro.pageScrollTo).not.toHaveBeenCalled()
      if (next !== '页面卸载') {
        expect(wrapper.find('.v2-detail__sheet-mask').exists()).toBe(true)
        expect((wrapper.find('.v2-detail__sheet-input').element as HTMLTextAreaElement).value)
          .toBe(next === '回复乙' ? '乙的新草稿' : '新的独立评论')
      }
    }
    if (next !== '页面卸载') wrapper.unmount()
  })
})

describe('v2 内容详情页 · 回复抽屉 / 编辑器 / 媒体 / 分享 / 举报 交互', () => {
  it('回复抽屉：只支持实名评论、字数计数、emoji 退格、@ 联想空格与超长/含空格不联想', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listFollows.mockResolvedValue({ items: [{ userId: 'u-2', handle: 'alice' }], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()

    // 打开抽屉（底部胶囊）
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    await flushPromises()
    const vm = wrapper.vm as unknown as { composerDraft: string }
    expect(wrapper.find('.v2-detail__anon-row').exists()).toBe(false)

    // 字数计数：输入后实时显示 码点/1000
    vm.composerDraft = 'hi👍'
    await flushPromises()
    expect(wrapper.find('.v2-detail__composer-count').text()).toBe('3/1000')

    // emoji 退格键：删掉最后一个码点
    wrapper.findComponent(FeigeEmojiPicker).vm.$emit('backspace')
    await flushPromises()
    expect(vm.composerDraft).toBe('hi')

    // @ 联想：正常匹配 alice
    vm.composerDraft = '@al'
    await flushPromises()
    const rows = wrapper.findAll('.v2-detail__mention-suggest-row')
    expect(rows).toHaveLength(1)
    await rows[0]!.trigger('tap')
    await flushPromises()
    expect(vm.composerDraft).toBe('@alice ')

    // 含空格的查询、超长查询：不弹联想
    vm.composerDraft = '@ab cd'
    await flushPromises()
    expect(wrapper.findAll('.v2-detail__mention-suggest-row')).toHaveLength(0)
    vm.composerDraft = '@' + 'a'.repeat(21)
    await flushPromises()
    expect(wrapper.findAll('.v2-detail__mention-suggest-row')).toHaveLength(0)
    wrapper.unmount()
  })

  it('明确选中的账号随提交上行，手打文本不产生提及', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listFollows.mockResolvedValue({ items: [{ userId: 'u-2', handle: 'alice' }], hasMore: false })
    contentApi.createComment.mockResolvedValue(comment('created', 'hello'))
    const wrapper = await mountPage()
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    const vm = wrapper.vm as unknown as { composerDraft: string; submitComposer: () => Promise<void> }
    vm.composerDraft = '@al'
    await flushPromises()
    await wrapper.find('.v2-detail__mention-suggest-row').trigger('tap')
    vm.composerDraft += 'hello @alice'
    await vm.submitComposer()
    expect(contentApi.createComment).toHaveBeenCalledWith('ct-1', expect.objectContaining({
      mentions: [{ userId: 'u-2', start: 0, end: 6 }],
    }), expect.anything())
    wrapper.unmount()
  })

  it('回复抽屉：@ 选中补全前若草稿不含 @ 直接原样返回', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      composerDraft: string
      pickMentionSuggestion: (user: { userId: string; handle: string }) => void
    }
    vm.composerDraft = '没有at符号'
    vm.pickMentionSuggestion({ userId: 'u-2', handle: 'alice' })
    expect(vm.composerDraft).toBe('没有at符号')
    wrapper.unmount()
  })

  it('评论配图选择：上传中/失败遮罩、失败点重试、移除；9 张上限与上传中不再弹选图', async () => {
    contentApi.getContent.mockResolvedValue(content())
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-done', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      replySheetVisible: boolean
      composerMedia: Array<{ key: string; filePath: string; status: string; mediaId?: string }>
    }
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    await flushPromises()

    // 选 1 张：直传完成 → 渲染带删除钮；无失败遮罩
    taro.chooseMedia.mockImplementation((options: { success: (result: object) => void }) => {
      options.success({ tempFiles: [{ tempFilePath: 'tmp://a.png' }] })
    })
    vm.composerMedia = []
    const choice = wrapper.find('.v2-detail__sheet-media-add')
    await choice.trigger('tap')
    await flushPromises()
    expect(mediaApi.uploadMediaFile).toHaveBeenCalled()
    expect(wrapper.find('.v2-detail__sheet-media-remove').exists()).toBe(true)

    // 9 张已满：选图按钮仍渲染但点击不再触发 chooseMedia
    vm.composerMedia = Array.from({ length: 9 }, (_v, i) => ({ key: `k${i}`, filePath: `t${i}`, status: 'done', mediaId: `m${i}` }))
    await flushPromises()
    const chooseCalls = taro.chooseMedia.mock.calls.length
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    await flushPromises()
    expect(taro.chooseMedia.mock.calls.length).toBe(chooseCalls)

    // 上传中状态：点击 add 同样不再弹选图
    vm.composerMedia = [{ key: 'up', filePath: 't', status: 'uploading' }]
    await flushPromises()
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    await flushPromises()
    expect(taro.chooseMedia.mock.calls.length).toBe(chooseCalls)
    wrapper.unmount()
  })

  it('评论配图：失败格点重试换队列位重传；上传中态不触发重试', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      replySheetVisible: boolean
      composerMedia: Array<{ key: string; filePath: string; status: string; mediaId?: string; errorText?: string }>
      retryComposerMedia: (key: string) => void
    }
    await wrapper.find('.v2-detail__replybar').trigger('tap')
    await flushPromises()
    mediaApi.uploadMediaFile.mockRejectedValueOnce(new Error('boom'))
    taro.chooseMedia.mockImplementation((options: { success: (result: object) => void }) => {
      options.success({ tempFiles: [{ tempFilePath: 'tmp://y.png' }] })
    })
    vm.composerMedia = []
    await wrapper.find('.v2-detail__sheet-media-add').trigger('tap')
    await flushPromises()
    const failed = vm.composerMedia.find((item) => item.status === 'failed')
    expect(failed?.errorText).toContain('上传失败')

    // 失败格点重试 → 重新直传成功
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-retry', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    vm.retryComposerMedia(failed!.key)
    await flushPromises()
    expect(vm.composerMedia.some((item) => item.mediaId === 'md-retry')).toBe(true)

    // 上传中态点重试：直接返回，不发新请求
    vm.composerMedia = [{ key: 'up', filePath: 't', status: 'uploading' }]
    const uploadCalls = mediaApi.uploadMediaFile.mock.calls.length
    vm.retryComposerMedia('up')
    expect(mediaApi.uploadMediaFile.mock.calls.length).toBe(uploadCalls)
    wrapper.unmount()
  })

  it('编辑器：遮罩点击收起、输入框 v-model 双向绑定', async () => {
    identity.me.mockResolvedValue({ userId: 'a-1', nickname: '本人' })
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { editorVisible: boolean; editTitle: string; editBody: string; openEditor: () => void }
    vm.openEditor()
    expect(vm.editorVisible).toBe(true)
    // v-if 渲染走 Vue 调度器：打开后先等一拍，DOM 里才有遮罩节点。
    await flushPromises()

    // 遮罩点击收起
    await wrapper.find('.v2-detail__editor-mask').trigger('tap')
    await flushPromises()
    expect(vm.editorVisible).toBe(false)

    vm.openEditor()
    await flushPromises()
    const titleInput = wrapper.find('.v2-detail__editor-input')
    const bodyArea = wrapper.find('.v2-detail__editor-body')
    ;(titleInput.element as HTMLInputElement).value = '新标题'
    await titleInput.trigger('input')
    ;(bodyArea.element as HTMLTextAreaElement).value = '新正文'
    await bodyArea.trigger('input')
    expect(vm.editTitle).toBe('新标题')
    expect(vm.editBody).toBe('新正文')
    wrapper.unmount()
  })

  it('编辑器：正文空 / 超 20000 码点拦截；非 409 失败原样上屏；提交中二次保存不重发', async () => {
    identity.me.mockResolvedValue({ userId: 'a-1', nickname: '本人' })
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      editorVisible: boolean
      editBody: string
      editError: string
      openEditor: () => void
      saveEdit: () => Promise<void>
      content: { version?: number } | null
    }
    vm.openEditor()

    // 正文为空：不提交
    vm.editBody = '   '
    await vm.saveEdit()
    expect(contentApi.updateContent).not.toHaveBeenCalled()

    // 超 20000 码点：本地拦截
    vm.editBody = '字'.repeat(20_001)
    await vm.saveEdit()
    expect(vm.editError).toContain('20000')
    expect(contentApi.updateContent).not.toHaveBeenCalled()

    // 正常提交后被服务端非 409 错误：原样上屏
    vm.editBody = '正常正文'
    contentApi.updateContent.mockRejectedValue(apiError('INTERNAL_ERROR', '保存炸了', 500))
    await vm.saveEdit()
    expect(vm.editError).toBe('保存炸了')

    // 提交中：第二次保存直接返回（已被第一处占用）。上一段失败保存已发过 1 次，
    // 这里只允许在途的 first 再发 1 次，第二次被提交中守卫挡下、不得重发。
    // first 是永不 resolve 的在途桩：不等它（等它就是等超时），unmount 收场。
    contentApi.updateContent.mockImplementationOnce(() => new Promise<never>(() => undefined))
    const callsBeforeInFlight = contentApi.updateContent.mock.calls.length
    void vm.saveEdit()
    await vm.saveEdit()
    expect(contentApi.updateContent).toHaveBeenCalledTimes(callsBeforeInFlight + 1)
    wrapper.unmount()
  })

  it('媒体：单张图片 error 事件 → 该格标记失败；批量端点置 rejected 同样标记失败', async () => {
    contentApi.getContent.mockResolvedValue(content({ mediaIds: ['m-1', 'm-2'] }))
    contentApi.getMediaDownloadUrls.mockResolvedValue({
      urls: { 'm-1': { mediaId: 'm-1', url: 'https://cdn.example.com/m-1' } },
      rejected: [{ mediaId: 'm-2' }],
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { mediaViews: Array<{ mediaId: string; url: string; failed: boolean }> }
    // 批量：m-1 解析成功、m-2 被服务端拒绝 → 失败格
    expect(vm.mediaViews[0]).toMatchObject({ url: 'https://cdn.example.com/m-1', failed: false })
    expect(vm.mediaViews[1]).toMatchObject({ failed: true })

    // 单张渲染：error 事件落到对应格（onMediaError(0)）
    contentApi.getContent.mockResolvedValue(content({ mediaIds: ['solo'] }))
    contentApi.getMediaDownloadUrls.mockResolvedValue({ urls: { solo: { mediaId: 'solo', url: 'https://cdn.example.com/solo' } }, rejected: [] })
    const single = await mountPage()
    await flushPromises()
    const singleVm = single.vm as unknown as { mediaViews: Array<{ mediaId: string; failed: boolean }> }
    await single.find('.v2-detail__media-image--single').trigger('error')
    await flushPromises()
    expect(singleVm.mediaViews[0]).toMatchObject({ mediaId: 'solo', failed: true })
    wrapper.unmount()
    single.unmount()
  })

  it('媒体配图解析：批量可用一次换全量；逐条退化时已有链接跳过、失败落占位、陈旧代际丢弃', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      resolveCommentMedia: (items: Array<{ id: string; mediaIds?: string[] }>) => Promise<void>
      commentMediaUrls: Record<string, string>
      commentMediaFailed: Record<string, true>
    }
    // 批量解析成功
    contentApi.getMediaDownloadUrls.mockResolvedValueOnce({ urls: { 'md-1': { url: 'u1' } }, rejected: [] })
    await vm.resolveCommentMedia([{ id: 'c', mediaIds: ['md-1', 'md-2', 'md-3'] }])
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledWith(['md-1', 'md-2', 'md-3'], expect.objectContaining({ onImage: expect.any(Function) }))
    expect(vm.commentMediaUrls['md-1']).toBe('u1')

    // 批量端点不可用 → 逐条退化：md-1 已有链接跳过；md-2 失败置占位
    contentApi.getMediaDownloadUrls.mockRejectedValueOnce(apiError('NOT_SUPPORTED', '老后端', 501))
    contentApi.getMediaDownloadUrl.mockRejectedValueOnce(apiError('MEDIA_NOT_FOUND', '无', 404))
    await vm.resolveCommentMedia([{ id: 'c', mediaIds: ['md-1', 'md-2'] }])
    expect(vm.commentMediaUrls['md-1']).toBe('u1') // 跳过，未重取
    expect(vm.commentMediaFailed['md-2']).toBe(true)

    // 陈旧代际：第一批在飞时第二批先回 → 第一批结果被丢弃
    contentApi.getMediaDownloadUrls.mockRejectedValue(apiError('NOT_SUPPORTED', '老后端', 501))
    let releaseA: (value: unknown) => void = () => undefined
    contentApi.getMediaDownloadUrl.mockImplementationOnce(() => new Promise((resolve) => { releaseA = resolve }))
    const slow = vm.resolveCommentMedia([{ id: 'c1', mediaIds: ['md-7'] }])
    await flushPromises()
    contentApi.getMediaDownloadUrl.mockRejectedValueOnce(new Error('x'))
    await vm.resolveCommentMedia([{ id: 'c2', mediaIds: ['md-6'] }])
    releaseA({ url: 'u7' })
    await slow
    expect(vm.commentMediaUrls['md-7']).toBeUndefined() // 陈旧代际被丢弃
    wrapper.unmount()
  })

  it('分享：⋯ 菜单「收藏」开选夹面板、「举报」开举报向导；链接为空时复制提示不可用', async () => {
    contentApi.getContent.mockResolvedValue(content())
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      moreSheetVisible: boolean
      favoriteSheetOpen: boolean
      reportSheetOpen: boolean
      reportTarget: { kind: string; id: string } | null
    }
    await wrapper.find('.v2-detail__author-more').trigger('tap')
    await flushPromises()
    expect(vm.moreSheetVisible).toBe(true)

    // 收藏：只开选夹面板（不落盘）
    const favRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('收藏'))
    await favRow!.trigger('tap')
    await flushPromises()
    expect(vm.favoriteSheetOpen).toBe(true)

    // 举报：打开向导（主帖为目标）
    await wrapper.find('.v2-detail__author-more').trigger('tap')
    await flushPromises()
    const reportRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('举报'))
    await reportRow!.trigger('tap')
    await flushPromises()
    expect(vm.reportSheetOpen).toBe(true)
    expect(vm.reportTarget).toEqual({ kind: 'CONTENT', id: 'ct-1' })

    // 链接为空：复制提示「分享链接暂不可用」
    share.buildShareLink.mockReturnValueOnce('')
    const vm2 = await mountPage()
    const vm2c = vm2.vm as unknown as { copyContentLink: () => Promise<void> }
    await vm2c.copyContentLink()
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '分享链接暂不可用', icon: 'none' })
    expect(share.copyText).not.toHaveBeenCalled()
    wrapper.unmount()
    vm2.unmount()
  })

  it('收藏选夹面板：关闭事件收起面板（不落盘）', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listFavoriteFolders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { favoriteSheetOpen: boolean; favoriteContent: () => Promise<void> }
    await vm.favoriteContent()
    expect(vm.favoriteSheetOpen).toBe(true)
    const sheet = wrapper.findComponent(FavoriteFolderSheet)
    sheet.vm.$emit('close')
    expect(vm.favoriteSheetOpen).toBe(false)
    expect(contentApi.addFavoriteItem).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('举报向导 DOM：选原因 → 确认视图 → 提交；评论目标文案；失败与未受理态', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.reportContent.mockResolvedValue({ reportId: 'rp-1', status: 'RECEIVED', createdAt: '2026-09-20T08:00:00Z' })
    contentApi.reportComment.mockResolvedValue({ reportId: 'rp-2', status: 'PENDING', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openReportSheet: () => void
      reportSheetOpen: boolean
      reportTarget: { kind: string; id: string } | null
      submitReport: () => Promise<void>
    }
    vm.openReportSheet()
    expect(vm.reportSheetOpen).toBe(true)
    // v-if 渲染走 Vue 调度器：打开后先等一拍，向导 DOM 才进场。
    await flushPromises()
    const reason = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('广告'))
    await reason!.trigger('tap')
    await flushPromises()
    // 确认视图：明确区分举报的是「内容」还是「评论」
    expect(wrapper.find('.v2-detail__report-confirm-text').exists()).toBe(true)
    expect(wrapper.text()).toContain('举报这条内容')

    await wrapper.find('.v2-detail__report-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.reportContent).toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '举报已受理', icon: 'none' })

    // 评论目标：文案切换为「举报这条评论」
    const vm2 = await mountPage()
    await flushPromises()
    const vm2c = vm2.vm as unknown as {
      openCommentReport: (comment: { id: string; state?: string }) => void
      reportTarget: { kind: string; id: string } | null
      reportSheetOpen: boolean
      reportPickedReason: string | null
      pickReportReason: (value: string) => void
    }
    vm2c.openCommentReport({ id: 'cm-x', state: 'PUBLISHED' })
    expect(vm2c.reportSheetOpen).toBe(true)
    expect(vm2c.reportTarget).toEqual({ kind: 'COMMENT', id: 'cm-x' })
    vm2c.pickReportReason('HARASSMENT')
    expect(vm2c.reportPickedReason).toBe('HARASSMENT')
    // 选定原因后确认视图才渲染提交键：先等一拍再取节点；COMMENT 目标的确认文案要说"这条评论"。
    await flushPromises()
    expect(vm2.text()).toContain('这条评论')
    await vm2.find('.v2-detail__report-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.reportComment).toHaveBeenCalledWith('cm-x', { reason: 'HARASSMENT' })
    wrapper.unmount()
    vm2.unmount()
  })

  it('举报提交失败：服务端原因原样上屏，向导保持打开', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.reportContent.mockRejectedValue(apiError('RATE_LIMITED', '举报太频繁', 429))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openReportSheet: () => void
      reportSheetOpen: boolean
      pickReportReason: (value: string) => void
      submitReport: () => Promise<void>
    }
    vm.openReportSheet()
    vm.pickReportReason('SPAM')
    await vm.submitReport()
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '举报太频繁', icon: 'none' })
    expect(vm.reportSheetOpen).toBe(true)
    wrapper.unmount()
  })

  it('复制评论失败：剪贴板不可用时给「长按选择」指引', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-1', '要复制')], nextCursor: null, hasMore: false })
    share.copyText.mockResolvedValue({ copied: false, reason: 'rejected' })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openCommentMenu: (comment: { id: string }) => void
      copyCommentText: (comment: { id: string; body?: string }) => Promise<void>
    }
    vm.openCommentMenu({ id: 'cm-1' })
    await vm.openCommentMenu({ id: 'cm-1' }) // 同形占位
    await vm.copyCommentText({ id: 'cm-1', body: '要复制' })
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '复制失败，请长按选择文本', icon: 'none' })
    wrapper.unmount()
  })

  it('取消收藏失败：错误原因原样 toast，已藏态保持', async () => {
    contentApi.getContent.mockResolvedValue(content())
    contentApi.addFavoriteItem.mockResolvedValue({ id: 'fi-2', folderId: 'folder-0', targetType: 'CONTENT', targetId: 'ct-1', createdAt: '2026-09-20T08:00:00Z' })
    contentApi.removeReaction.mockRejectedValue(apiError('INTERNAL_ERROR', '取消失败', 500))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      favoriteContent: () => Promise<void>
      favoritedItemId: string
      favoriteSheetOpen: boolean
      onFavoriteFolderSelected: (folderId: string, folderName: string) => Promise<void>
    }
    await vm.favoriteContent()
    await vm.onFavoriteFolderSelected('folder-0', '默认收藏')
    expect(vm.favoritedItemId).toBe('fi-2')
    await vm.favoriteContent()
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '取消失败', icon: 'none' })
    expect(vm.favoritedItemId).toBe('fi-2')
    wrapper.unmount()
  })
})

/**
 * P1 账号档案抽屉（用户处置卡）：审查发现此前全库只有 `adminBanUser(id,true)`、
 * 没有任何解除路径。本组用例锁住三条事实：
 *  - 档案事实只信服务端（GET /admin/users/{id}），客户端不猜封禁/禁言状态；
 *  - 解除按钮按事实出（banned → 解除封禁，mutedNow → 解除禁言），两者都没有就不给按钮；
 *  - 只读权限（users.read）能看档案但不能处置（users.act 才出按钮）。
 */
describe('v2 内容详情页 · 账号档案（用户处置卡）', () => {
  type CardVm = {
    adminPostSheetVisible: boolean
    onPostLongPress: () => void
    adminPostSheetActions: Array<{ key: string }>
    userCardVisible: boolean
    userCardError: string
    userCardDetail: Record<string, unknown> | null
    userCardFacts: string[]
    userCardActions: Array<{ key: string; label: string }>
    openUserCard: (authorId: string | undefined, label: string) => Promise<void>
    runUserCardAction: (key: 'UNBAN' | 'UNMUTE') => Promise<void>
  }

  function detail(overrides: Record<string, unknown> = {}): Record<string, unknown> {
    return {
      userId: '018f0000-0000-7000-8000-0000000000a1',
      tenantId: '101',
      displayName: '小明',
      banned: false,
      mutedNow: false,
      registeredAt: '2026-09-01T00:00:00Z',
      ...overrides,
    }
  }

  it('已封禁账号：档案抽屉给出「解除封禁」，点后走 unban 并回源重取档案', async () => {
    identity.me.mockResolvedValue({ userId: 'admin-1', role: 'MODERATOR', nickname: '管理员' })
    __setAbilitiesForTest(['users.read', 'users.act'])
    contentApi.getContent.mockResolvedValue(content())
    adminApi.adminGetUserDetail
      .mockResolvedValueOnce(detail({ banned: true, banReason: '多次发布违规内容' }))
      .mockResolvedValueOnce(detail({ banned: false }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as CardVm

    await vm.openUserCard('018f0000-0000-7000-8000-0000000000a1', '小明')
    await flushPromises()
    expect(vm.userCardVisible).toBe(true)
    expect(adminApi.adminGetUserDetail).toHaveBeenCalledWith('018f0000-0000-7000-8000-0000000000a1')
    // 事实行里要出现"已封禁"与封禁理由，不靠客户端推断
    expect(vm.userCardFacts.join(' ')).toContain('已封禁')
    expect(vm.userCardFacts.join(' ')).toContain('多次发布违规内容')
    expect(vm.userCardActions.map((action) => action.key)).toEqual(['UNBAN'])

    await vm.runUserCardAction('UNBAN')
    await flushPromises()
    expect(adminApi.adminBanUser).toHaveBeenCalledWith('018f0000-0000-7000-8000-0000000000a1', false, expect.any(String))
    // 解除成功后重新取档案：不把"刚解除"说成"从未封禁"
    expect(adminApi.adminGetUserDetail).toHaveBeenCalledTimes(2)
    expect(vm.userCardDetail?.banned).toBe(false)
    wrapper.unmount()
  })

  it('禁言生效中：只给「解除禁言」，走 unmute 而不是 ban', async () => {
    identity.me.mockResolvedValue({ userId: 'admin-1', role: 'MODERATOR', nickname: '管理员' })
    __setAbilitiesForTest(['users.read', 'users.act'])
    contentApi.getContent.mockResolvedValue(content())
    adminApi.adminGetUserDetail.mockResolvedValue(detail({
      mutedNow: true, mutedUntil: '2026-11-20T00:00:00Z', muteReason: '刷屏',
    }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as CardVm

    await vm.openUserCard('018f0000-0000-7000-8000-0000000000a1', '小明')
    await flushPromises()
    expect(vm.userCardActions.map((action) => action.key)).toEqual(['UNMUTE'])
    await vm.runUserCardAction('UNMUTE')
    await flushPromises()
    expect(adminApi.adminUnmuteUser).toHaveBeenCalledWith('018f0000-0000-7000-8000-0000000000a1', expect.any(String))
    expect(adminApi.adminBanUser).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('只有 users.read：能看档案但一个处置按钮都不出（读权不等于处置权）', async () => {
    identity.me.mockResolvedValue({ userId: 'admin-2', role: 'MODERATOR', nickname: '审计员' })
    __setAbilitiesForTest(['users.read'])
    contentApi.getContent.mockResolvedValue(content())
    adminApi.adminGetUserDetail.mockResolvedValue(detail({ banned: true }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as CardVm

    // 主帖菜单里出现"账号档案"入口（users.read 就够）
    vm.onPostLongPress()
    expect(vm.adminPostSheetActions.map((action) => action.key)).toContain('admin-user-card')

    await vm.openUserCard('018f0000-0000-7000-8000-0000000000a1', '小明')
    await flushPromises()
    expect(vm.userCardActions).toEqual([])
    expect(adminApi.adminBanUser).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})

/**
 * 第十六轮（2026-11-22 实测）：通知"陈嘉树 评论了你的帖子"点进去必须定位到那一楼。
 * 旧实现只按 contentId 进详情，评论在哪一行全靠用户自己找；找不到时也没有任何交代。
 */
describe('通知评论落点（第十六轮）', () => {
  const reply = (id: string, parentId: string): Record<string, unknown> => ({
    ...comment(id, '这是我那条回复'),
    parentId,
    rootId: parentId,
    state: 'VISIBLE',
    replyCount: 0,
  })

  it('命中顶层楼层：滚到 #c-<id> 并挂上高亮态', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'cm-9' } } })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-1', '第一楼'), comment('cm-9', '陈嘉树这一楼')],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { anchorFocusedDomId: string; anchorMissing: boolean; anchorDeleted: boolean }

    expect(taro.pageScrollTo).toHaveBeenCalledWith({ selector: '#c-cm-9', duration: 320 })
    expect(vm.anchorFocusedDomId).toBe('c-cm-9')
    expect(vm.anchorMissing).toBe(false)
    expect(wrapper.find('.v2-detail__comment--anchored').exists()).toBe(true)
    wrapper.unmount()
  })

  it('滚动动画逐帧定时器：命中滚动容器时走手写缓动，卸载立即清掉 interval 不再改 scrollTop（I-8）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'cm-9' } } })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [comment('cm-9', '陈嘉树这一楼')],
      nextCursor: null,
      hasMore: false,
    })

    // 造一个可滚动的真实容器 + 目标节点：scrollToSelector 只在找到滚动祖先时走 animateScrollTop
    const scroller = document.createElement('div')
    scroller.style.overflowY = 'auto'
    Object.defineProperty(scroller, 'clientHeight', { value: 300, configurable: true })
    Object.defineProperty(scroller, 'scrollHeight', { value: 1200, configurable: true })
    let scrollTop = 0
    Object.defineProperty(scroller, 'scrollTop', {
      get: () => scrollTop,
      set: (value: number) => { scrollTop = value },
      configurable: true,
    })
    const rectOf = (top: number, height: number): DOMRect => ({
      top, height, bottom: top + height, left: 0, right: 0, width: 0, x: 0, y: top,
      toJSON: () => ({}),
    }) as DOMRect
    scroller.getBoundingClientRect = () => rectOf(0, 300)
    const target = document.createElement('div')
    target.id = 'c-cm-9'
    target.getBoundingClientRect = () => rectOf(500, 50)
    scroller.appendChild(target)
    document.body.appendChild(scroller)

    const setSpy = vi.spyOn(window, 'setInterval')
    const clearSpy = vi.spyOn(window, 'clearInterval')
    const wrapper = await mountPage()
    await flushPromises()

    const frameCall = setSpy.mock.calls.findIndex((call) => call[1] === 16)
    expect(frameCall).toBeGreaterThanOrEqual(0)
    const frameTimer = (setSpy.mock.results[frameCall]!.value as ReturnType<typeof setInterval>)
    // 动画已开始写 scrollTop
    expect(clearSpy).not.toHaveBeenCalledWith(frameTimer)

    wrapper.unmount()
    expect(clearSpy).toHaveBeenCalledWith(frameTimer)
    const frozen = scrollTop
    await new Promise((resolve) => setTimeout(resolve, 60))
    // 卸载后不再逐帧改写已失效页面的滚动位置
    expect(scrollTop).toBe(frozen)
    expect(taro.pageScrollTo).not.toHaveBeenCalledWith(expect.objectContaining({ selector: '#c-cm-9' }))

    setSpy.mockRestore()
    clearSpy.mockRestore()
    scroller.remove()
  })

  it('目标在第 2 页评论（首屏没有）：先静默补翻再定位，不误报已删除', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'cm-9' } } })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments
      .mockResolvedValueOnce({ items: [comment('cm-1', '第一楼')], nextCursor: 'cc-2', hasMore: true })
      .mockResolvedValueOnce({ items: [comment('cm-9', '陈嘉树这一楼')], nextCursor: null, hasMore: false })
    contentApi.getCommentContext.mockResolvedValue({ contentId: 'ct-1', rootCommentId: 'cm-9', targetCommentId: 'cm-9',
      targetState: 'PUBLISHED', root: comment('cm-9', '陈嘉树这一楼'), items: [], hasOlder: false, hasNewer: false })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { anchorFocusedDomId: string; anchorMissing: boolean; comments: Array<{ id: string }> }

    expect(contentApi.getCommentContext).toHaveBeenCalledWith('cm-9', {})
    expect(vm.comments.map((item) => item.id)).not.toContain('cm-9')
    expect(vm.anchorFocusedDomId).toBe('c-cm-9')
    expect(vm.anchorMissing).toBe(false)
    wrapper.unmount()
  })

  it('目标不在首屏也不在楼中楼：明确提示已删除/不可见，不滚动也不静默', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'cm-404' } } })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [comment('cm-1', '第一楼')], nextCursor: null, hasMore: false })
    contentApi.getCommentContext.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', 'gone', 404))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { anchorMissing: boolean; anchorFocusedDomId: string }

    expect(vm.anchorMissing).toBe(true)
    expect(vm.anchorFocusedDomId).toBe('')
    expect(taro.pageScrollTo).not.toHaveBeenCalledWith(expect.objectContaining({ selector: '#c-cm-404' }))
    expect(wrapper.find('.v2-detail__anchor-notice').exists()).toBe(true)
    wrapper.unmount()
  })

  it('深链回复及触底保留普通列表第一页和继续游标', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'target' } } })
    contentApi.getContent.mockResolvedValue(content())
    const root = { ...comment('root', 'root'), replyCount: 30 }
    const target = reply('target', 'root')
    contentApi.listComments.mockResolvedValue({ items: [root], nextCursor: 'ordinary', hasMore: true })
    contentApi.getCommentContext.mockResolvedValue({ contentId: 'ct-1', rootCommentId: 'root', targetCommentId: 'target',
      targetState: 'PUBLISHED', root, items: [target], hasOlder: false, hasNewer: false })
    contentApi.replyToComment.mockResolvedValue({ ...reply('posted', 'root'), body: '已发送' })
    contentApi.listCommentReplies.mockResolvedValueOnce({ items: [reply('first', 'root')], nextCursor: 'normal-next', hasMore: true })
      .mockResolvedValueOnce({ items: [reply('second', 'root')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openReplyToReply: (root: unknown, target: unknown) => void; composerDraft: string;
      submitComposer: () => Promise<void>; toggleReplies: (r: unknown) => Promise<void>; loadMoreReplies: (r: unknown) => Promise<void> }
    taro.useReachBottom.mock.lastCall?.[0]()
    expect(contentApi.listComments).toHaveBeenCalledTimes(1)
    vm.openReplyToReply(root, target)
    vm.composerDraft = '已发送'
    await vm.submitComposer()
    await flushPromises()
    expect(wrapper.text()).toContain('已发送')
    await wrapper.findAll('.v2-detail__replies-toggle').find(el => el.text().includes('返回'))!.trigger('tap')
    await vm.toggleReplies(root)
    await vm.loadMoreReplies(root)
    expect(contentApi.listCommentReplies.mock.calls).toEqual([['root', { limit: 20 }], ['root', { limit: 20, cursor: 'normal-next' }]])
    wrapper.unmount()
  })

  it.each(['DELETED', 'FOLDED', '403', '404', 'NETWORK'])('续页得到 %s 后遵从当前可见性', async mode => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'target' } } })
    contentApi.getContent.mockResolvedValue(content())
    const root = comment('root', '根楼旧正文')
    contentApi.listComments.mockResolvedValue({ items: [root], nextCursor: 'ordinary', hasMore: true })
    const first = { contentId: 'ct-1', rootCommentId: 'root', targetCommentId: 'target', targetState: 'PUBLISHED',
      root, items: [{ ...reply('target', 'root'), body: '目标旧正文' }],
      hasOlder: true, olderCursor: 'older', hasNewer: false }
    contentApi.getCommentContext.mockResolvedValueOnce(first)
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('目标旧正文')
    if (mode === 'NETWORK') contentApi.getCommentContext.mockRejectedValueOnce(new Error('offline'))
    else if (mode === '403' || mode === '404') {
      contentApi.getCommentContext.mockRejectedValueOnce(apiError(mode === '403' ? 'ACCESS_DENIED' : 'RESOURCE_NOT_FOUND', '当前状态已变更', Number(mode)))
    } else {
      contentApi.getCommentContext.mockResolvedValueOnce({ ...first, root: { ...root, body: '根楼新正文' },
        items: [], targetState: mode, hasOlder: false })
        .mockResolvedValueOnce({ ...first, root: { ...root, body: '根楼新正文' }, targetState: mode,
          items: [{ ...reply('target', 'root'), state: mode, body: '', author: undefined }] })
    }
    await wrapper.findAll('.v2-detail__replies-toggle').find(el => el.text().includes('较早'))!.trigger('tap')
    await flushPromises()
    if (mode === 'NETWORK') {
      expect(wrapper.text()).toContain('目标旧正文')
      contentApi.getCommentContext.mockResolvedValueOnce({ ...first, items: [], hasOlder: false })
      await wrapper.find('.v2-detail__comments-error').trigger('tap')
      await flushPromises()
      expect(contentApi.getCommentContext).toHaveBeenLastCalledWith('target', { cursor: 'older' })
      expect(wrapper.find('.v2-detail__comments-error').exists()).toBe(false)
    } else {
      if (mode === '403') expect(wrapper.text()).not.toContain('正文内容')
      if (mode === 'DELETED' || mode === 'FOLDED') {
        await wrapper.findAll('.v2-detail__replies-toggle').find(el => el.text().includes('返回'))!.trigger('tap')
        expect(wrapper.text()).toContain('根楼新正文')
      }
      expect(wrapper.text()).not.toContain('目标旧正文')
      expect(wrapper.text()).not.toContain('根楼旧正文')
    }
    wrapper.unmount()
  })

  it('续页 CONTENT_DELETED 410 撤下整帖、全部楼层及其图片链接', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'target' } } })
    contentApi.getContent.mockResolvedValue(content({ body: '已展示原帖', mediaIds: ['main-photo'] }))
    const root = comment('root', '已展示根楼')
    const other = { ...comment('other', '另一楼'), mediaIds: ['other-photo'] }
    contentApi.listComments.mockResolvedValue({ items: [root, other], nextCursor: null, hasMore: false })
    contentApi.getMediaDownloadUrls.mockImplementation(async (ids: string[]) => ({
      urls: Object.fromEntries(ids.map(id => [id, { url: 'https://school.invalid/' + id }])), rejected: [],
    }))
    contentApi.getCommentContext.mockResolvedValueOnce({ contentId: 'ct-1', rootCommentId: 'root', targetCommentId: 'target',
      targetState: 'PUBLISHED', root, items: [reply('target', 'root')], hasOlder: true, olderCursor: 'older', hasNewer: false })
      .mockRejectedValueOnce(apiError('CONTENT_DELETED', '原帖已删除', 410))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; comments: unknown[]; mediaViews: unknown[]; commentMediaUrls: Record<string,string> }
    expect(wrapper.text()).toContain('已展示原帖')
    expect(vm.mediaViews).toHaveLength(1)
    expect(vm.comments).toHaveLength(2)
    expect(vm.commentMediaUrls['other-photo']).toBeTruthy()
    await wrapper.findAll('.v2-detail__replies-toggle').find(el => el.text().includes('较早'))!.trigger('tap')
    await flushPromises()
    expect(vm.state).toBe('empty')
    expect(vm.comments).toEqual([])
    expect(vm.mediaViews).toEqual([])
    expect(vm.commentMediaUrls).toEqual({})
    expect(wrapper.text()).not.toContain('已展示原帖')
    wrapper.unmount()
  })

  it.each(['FOLDED', 'DELETED', 'PUBLISHED→FOLDED', 'PUBLISHED→FOLDED newer'])('目标为 %s 时保留安全占位和双向分页', async mode => {
    const changed = mode.startsWith('PUBLISHED→FOLDED')
    const changeOnNewer = mode.endsWith('newer')
    const targetState = changed ? 'FOLDED' : mode
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'target' } } })
    contentApi.getContent.mockResolvedValue(content())
    const root = comment('root', '当前根楼')
    const target = { ...reply('target', 'root'), state: targetState, body: '', author: undefined }
    const safe = { contentId: 'ct-1', rootCommentId: 'root', targetCommentId: 'target', targetState,
      root, items: [target, { ...reply('near', 'root'), body: '安全邻居' }], newerCursor: 'newer', hasNewer: true, olderCursor: 'older', hasOlder: true }
    const singleSide = { ...safe, items: [], hasOlder: false, hasNewer: false, newerCursor: null, olderCursor: null }
    if (changed) {
      contentApi.getCommentContext.mockResolvedValueOnce({ ...safe, targetState: 'PUBLISHED', items: [{ ...target, state: 'PUBLISHED', body: '过期的目标正文' }] })
        .mockResolvedValueOnce(changeOnNewer ? { ...singleSide, hasNewer: true, newerCursor: 'further-newer' } : singleSide)
    }
    contentApi.getCommentContext.mockResolvedValueOnce(safe)
      .mockResolvedValueOnce({ ...singleSide, items: [{ ...reply('older', 'root'), body: '早侧邻居' }] })
      .mockResolvedValueOnce({ ...singleSide, items: [{ ...reply('newer', 'root'), body: '晚侧邻居' }] })
    const wrapper = await mountPage()
    const page = async (text: string) => {
      const button = wrapper.findAll('.v2-detail__replies-toggle').find(el => el.text().includes(text))
      expect(button).toBeDefined()
      await button!.trigger('tap')
      await flushPromises()
    }
    if (changed) {
      expect(wrapper.text()).toContain('过期的目标正文')
      await page(changeOnNewer ? '较新' : '较早')
      expect(contentApi.getCommentContext).toHaveBeenLastCalledWith('target', {})
      expect(wrapper.text()).not.toContain('过期的目标正文')
    }
    await page('较早')
    expect(wrapper.find('#r-target').exists()).toBe(true)
    expect(wrapper.text()).toContain('安全邻居')
    await page('较新')
    expect(wrapper.find('#r-target').exists()).toBe(true)
    expect(wrapper.text()).toContain('早侧邻居')
    expect(wrapper.text()).toContain('晚侧邻居')
    wrapper.unmount()
  })

  it('切校同步清除已展示的帖子、楼层、草稿和图片链接，并按新学校重读', async () => {
    contentApi.getContent.mockResolvedValueOnce(content({ body: '旧学校正文', mediaIds: ['post-photo'] }))
    const oldRoot = { ...comment('root', '旧校楼层'), mediaIds: ['floor-photo'] }
    contentApi.listComments.mockResolvedValueOnce({ items: [oldRoot], nextCursor: 'ordinary', hasMore: true })
    contentApi.getMediaDownloadUrls.mockImplementation(async (ids: string[]) => ({
      urls: Object.fromEntries(ids.map(id => [id, { url: 'https://school.invalid/' + id }])), rejected: [],
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { commentMediaUrls: Record<string,string>; mediaViews: {url:string}[];
      comments: unknown[]; hasMoreComments: boolean; composerDraft: string }
    expect(wrapper.text()).toContain('旧学校正文')
    expect(vm.commentMediaUrls['floor-photo']).toContain('/floor-photo')
    expect(vm.mediaViews[0].url).toContain('/post-photo')
    vm.composerDraft = '旧校草稿'
    const store = (await import('../../stores/session')).useSessionStore()
    contentApi.getContent.mockResolvedValue(content({ body: '新校可读' }))
    contentApi.listComments.mockResolvedValue(emptyComments())
    store.markViewer({ id: 'new-viewer', tenantId: 'new-school' })
    expect(vm.mediaViews).toEqual([])
    expect(vm.commentMediaUrls).toEqual({})
    expect(vm.comments).toEqual([])
    expect(vm.hasMoreComments).toBe(false)
    expect(vm.composerDraft).toBe('')
    await flushPromises()
    expect(wrapper.text()).toContain('新校可读')
    expect(wrapper.text()).not.toContain('旧校楼层')
    wrapper.unmount()
    store.reset()
  })

  it.each([
    ['getContent', '切校'], ['listComments', '切校'],
    ['getContent', '卸载'], ['listComments', '卸载'],
  ])('%s 首屏在 %s 后返回时不得回填或滚动', async (phase, action) => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'old-root' } } })
    const oldContent = content({ body: '旧学校帖子' })
    const oldComments = { items: [comment('old-root', '旧学校楼层')], nextCursor: null, hasMore: false }
    let finish!: (value: unknown) => void
    const pending = new Promise(resolve => { finish = resolve })
    if (phase === 'getContent') contentApi.getContent.mockResolvedValueOnce(pending)
    else contentApi.getContent.mockResolvedValueOnce(oldContent)
    contentApi.getContent.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '新学校不可见', 404))
    if (phase === 'listComments') contentApi.listComments.mockResolvedValueOnce(pending)
    else contentApi.listComments.mockResolvedValue(oldComments)
    const wrapper = await mountPage()
    const store = (await import('../../stores/session')).useSessionStore()
    if (action === '卸载') wrapper.unmount()
    else store.markViewer({ id: 'new-viewer', tenantId: 'another-school' })
    finish(phase === 'getContent' ? oldContent : oldComments)
    await flushPromises()
    expect(taro.pageScrollTo).not.toHaveBeenCalledWith(expect.objectContaining({ selector: '#c-old-root' }))
    if (action === '切校') {
      expect(wrapper.text()).not.toContain('旧学校')
      wrapper.unmount()
      store.reset()
    }
  })

  it.each(['切校', '卸载'])('%s期间返回的旧上下文不会滚动或显示旧楼层', async mode => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'late' } } })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    let resolve!: (value: unknown) => void
    contentApi.getCommentContext.mockImplementationOnce(() => new Promise(done => { resolve = done }))
    const wrapper = await mountPage()
    const store = (await import('../../stores/session')).useSessionStore()
    if (mode === '卸载') wrapper.unmount()
    else store.markViewer({ id: 'other', tenantId: 'other-school' })
    resolve({ contentId: 'ct-1', rootCommentId: 'root', targetCommentId: 'late', root: comment('root', '旧学校'),
      items: [reply('late', 'root')], targetState: 'PUBLISHED', hasOlder: false, hasNewer: false })
    await flushPromises()
    expect(taro.pageScrollTo).not.toHaveBeenCalledWith(expect.objectContaining({ selector: '#r-late' }))
    if (mode === '切校') {
      expect(wrapper.text()).not.toContain('旧学校')
      wrapper.unmount()
      store.reset()
    }
  })

  it('目标是一条楼中楼回复：拉回该楼回复、展开并滚到 #r-<id>', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ct-1', commentId: 'cm-10' } } })
    contentApi.getContent.mockResolvedValue(content())
    contentApi.listComments.mockResolvedValue({
      items: [{ ...comment('cm-1', '第一楼'), replyCount: 1 }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.listCommentReplies.mockResolvedValue({ items: [reply('cm-10', 'cm-1')], nextCursor: null, hasMore: false })
    contentApi.getCommentContext.mockResolvedValue({ contentId: 'ct-1', rootCommentId: 'cm-7', targetCommentId: 'cm-10',
      targetState: 'PUBLISHED', root: comment('cm-7', '第七楼'), items: [reply('cm-10', 'cm-7')], hasOlder: true,
      olderCursor: 'older-21', hasNewer: false })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { anchorFocusedDomId: string; expandedReplies: Record<string, boolean>; anchorMissing: boolean }

    expect(contentApi.getCommentContext).toHaveBeenCalledWith('cm-10', {})
    expect(contentApi.listCommentReplies).not.toHaveBeenCalled()
    expect(taro.pageScrollTo).toHaveBeenCalledWith({ selector: '#r-cm-10', duration: 320 })
    expect(vm.anchorFocusedDomId).toBe('r-cm-10')
    expect(vm.anchorMissing).toBe(false)
    wrapper.unmount()
  })
})
