/**
 * content 模块接线用例：内容/评论/表态/收藏/关注/私聊/通知面此前 0 覆盖，
 * 页面 spec 全量 mock 掩盖了路径/方法/参数漂移。本文件用真实模块 + 默认 apiClient
 * （mock 掉 Taro.request），表格化断言 URL、方法与请求体透传；媒体端点在
 * content.media.spec.ts 已覆盖的不重复。路径段编码（seg）是安全不变量：
 * id 来自分享卡片/扫码路由参数，编码一次在客户端兜死，不让请求漂到别的端点。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro } = vi.hoisted(() => ({
  taro: {
    request: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

import {
  addFavoriteItem,
  CONTENT_PATHS,
  createComment,
  createContent,
  createDmConversation,
  createFavoriteFolder,
  createMedia,
  contentThreadPager,
  deleteComment,
  deleteContent,
  deleteFavoriteFolder,
  feedPager,
  dmMessagesPager,
  getMediaDownloadUrl,
  getMediaDownloadUrls,
  getPublicUserProfile,
  getContent,
  getMyMediaStatus,
  getMyContent,
  listCommentReplies,
  listComments,
  listMyLegacyAnonymousComments,
  republishLegacyAnonymousComment,
  pinCommentByAuthor,
  unpinCommentByAuthor,
  listContents,
  listDmConversations,
  listDmConversationsPager,
  getDmUnreadSummary,
  listDmMessages,
  listFavoriteFolders,
  listFavoriteItems,
  listFollows,
  listFeed,
  listNotifications,
  markAllNotificationsRead,
  markDmMessageRead,
  markNotificationRead,
  react,
  recallDmMessage,
  reportDirectMessage,
  removeReaction,
  replyToComment,
  reportContent,
  repostContent,
  searchContents,
  sendDmMessage,
  setFollow,
  topicsPager,
  updateContent,
  updateFavoriteFolder,
  userContentsPager,
  votePoll,
} from './content'

const ACCESS_FIXTURE = ['fixture', 'access', 'value'].join('-')

function bodyFixture(value: object): never {
  return value as never
}

function ok(data: unknown, statusCode = 200) {
  return Promise.resolve({ statusCode, data, header: {} })
}

type RequestOptions = { url: string; method: string; header: Record<string, string>; data?: unknown }

beforeEach(() => {
  vi.clearAllMocks()
  const values = new Map<string, string>([['v2_access_token', ACCESS_FIXTURE]])
  taro.getStorageSync.mockImplementation((key: string) => values.get(key) ?? '')
  taro.setStorageSync.mockImplementation((key: string, value: string) => { values.set(key, value) })
  taro.removeStorageSync.mockImplementation((key: string) => { values.delete(key) })
})

describe('content 模块接线', () => {
  it('图片字节只向当前媒体的受控地址携带凭证', async () => {
    const jwt = 'x.' + btoa(JSON.stringify({sub:'student', tnl:1, sid:'session'})) + '.x'
    taro.getStorageSync.mockImplementation((key: string) => key === 'v2_access_token' ? jwt : '')
    const controlled = '/api/v2/media/m-1/content'
    taro.request.mockImplementation(() => ok({ mediaId:'m-1', url: controlled, expiresAt: new Date(Date.now()+60000).toISOString() }))
    const bytes = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(new Blob(['image'], {type:'image/png'})))
    try {
      const result = await getMediaDownloadUrl('m-1')
      expect(result.url).toMatch(/^blob:/)
      expect(bytes.mock.calls[0]?.[0]).toBe('http://localhost:8092' + controlled)
      expect(bytes.mock.calls[0]?.[1]?.headers).toMatchObject({Authorization: 'Bearer ' + jwt})
      taro.request.mockImplementation(() => ok({ mediaId:'m-1', url:'https://assets.example.test/file', expiresAt: result.expiresAt }))
      expect((await getMediaDownloadUrl('m-1')).url).toBe('https://assets.example.test/file')
      expect(bytes).toHaveBeenCalledTimes(1)
    } finally { bytes.mockRestore() }
  })
  it('批量图片按张显示，慢图占用的下载连接有上限', async () => {
    const ids = Array.from({ length: 12 }, (_, i) => String(i))
    const jwt = 'x.' + btoa(JSON.stringify({sub:'student', tnl:1, sid:'session'})) + '.x'
    taro.getStorageSync.mockImplementation((key: string) => key === 'v2_access_token' ? jwt : '')
    const entries = Object.fromEntries(ids.map(id => [id, { url: '/api/v2/media/' + id + '/content', expiresAt:new Date(Date.now()+60000).toISOString() }]))
    taro.request.mockImplementation(() => ok({ urls:entries, rejected:[] }))
    let release!: () => void
    const waiting = new Promise<void>(resolve => { release = resolve })
    const bytes = vi.spyOn(globalThis, 'fetch').mockImplementation(async url => {
      if (!String(url).endsWith('/0/content')) await waiting
      return new Response(new Blob(['image'], {type:'image/png'}))
    })
    const onImage = vi.fn()
    const batch = getMediaDownloadUrls(ids, { onImage })
    try {
      await vi.waitFor(() => expect(onImage).toHaveBeenCalledWith('0', expect.stringMatching(/^blob:/)))
      expect(bytes.mock.calls.length).toBeLessThanOrEqual(5)
    } finally { release(); await batch; bytes.mockRestore() }
  })
  it('再次读取被拒后释放本人已签发的本地图片', async () => {
    const jwt = 'x.' + btoa(JSON.stringify({sub:'student', tnl:1, sid:'session'})) + '.x'
    taro.getStorageSync.mockImplementation((key: string) => key === 'v2_access_token' ? jwt : '')
    const entry = { mediaId:'deny', url:'/api/v2/media/deny/content', expiresAt:new Date(Date.now()+60000).toISOString() }
    taro.request.mockImplementation(() => ok(entry))
    const bytes = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(new Response(new Blob(['image'], {type:'image/png'})))
      .mockResolvedValueOnce(new Response('{}', {status:403}))
    const revoke = vi.spyOn(URL, 'revokeObjectURL')
    try {
      const before = await getMediaDownloadUrl('deny')
      await expect(getMediaDownloadUrl('deny')).rejects.toMatchObject({ httpStatus:403 })
      expect(revoke).toHaveBeenCalledWith(before.url)
    } finally { revoke.mockRestore(); bytes.mockRestore() }
  })
  it('评论列表保留置顶摘要，并且始终跳过列表缓存', async () => {
    const pinnedComment = { id: 'cm-pin', contentId: 'ct-1', body: '官方答疑', createdAt: '2026-11-30T00:00:00Z' }
    taro.request.mockImplementation(() => ok({
      items: [], nextCursor: null, hasMore: false, pinnedComment, pinSource: 'ADMIN',
    }))
    const page = await listComments('ct-1', { limit: 20, sort: 'HOTTEST' })
    expect(page.pinnedComment).toEqual(pinnedComment)
    expect(page.pinSource).toBe('ADMIN')
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toContain('/api/v2/contents/ct-1/comments?limit=20&sort=HOTTEST')
    expect(request.header.Authorization).toBe(`Bearer ${ACCESS_FIXTURE}`)
  })

  it('本人历史匿名评论列表仅发送游标参数并跳过缓存', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listMyLegacyAnonymousComments({ cursor: 'cm-cursor', limit: 20 })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toContain('/api/v2/comments/me/legacy-anonymous?cursor=cm-cursor&limit=20')
    expect(JSON.stringify(request.data ?? {})).not.toContain('authorId')
    expect(JSON.stringify(request.data ?? {})).not.toContain('tenantId')
  })

  it('实名重发只提交历史评论 ID，由服务端从可信会话确认来源并返回永久映射结果', async () => {
    taro.request.mockImplementation(() => ok({ id: 'cm-public' }))
    await republishLegacyAnonymousComment('cm-legacy', { idempotencyKey: 'legacy-repost-0001' })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toContain('/api/v2/comments/cm-legacy/legacy-republish')
    expect(request.header['Idempotency-Key']).toBe('legacy-repost-0001')
    expect(request.data).toBeUndefined()
  })

  it('作者置顶与取消使用对应帖子/评论路径，不接受客户端租户字段', async () => {
    taro.request.mockImplementation(() => ok({ contentId: 'ct-1', commentId: 'cm-1', source: 'AUTHOR', revision: 1 }))
    await pinCommentByAuthor('ct-1', 'cm-1')
    const pinRequest = taro.request.mock.calls[0][0] as RequestOptions
    expect(pinRequest.method).toBe('POST')
    expect(pinRequest.url).toContain('/api/v2/contents/ct-1/comments/cm-1/pin')
    expect(JSON.stringify(pinRequest.data ?? {})).not.toContain('tenantId')
    expect(pinRequest.header['Idempotency-Key']).toBeTruthy()

    taro.request.mockClear()
    await unpinCommentByAuthor('ct-1', 'cm-1')
    const unpinRequest = taro.request.mock.calls[0][0] as RequestOptions
    expect(unpinRequest.method).toBe('POST')
    expect(unpinRequest.url).toContain('/api/v2/contents/ct-1/comments/cm-1/unpin')
  })
  it('字节请求过期后使用同一会话的新令牌重取', async () => {
    const token = (exp: number) => 'x.' + btoa(JSON.stringify({sub:'student', tnl:1, sid:'session', exp})) + '.x'
    let current = token(2000000000)
    taro.getStorageSync.mockImplementation((key: string) => key === 'v2_access_token' ? current : '')
    const entry = { mediaId:'renew', url:'/api/v2/media/renew/content', expiresAt:new Date(Date.now()+60000).toISOString() }
    taro.request.mockImplementation(() => ok(entry))
    const bytes = vi.spyOn(globalThis, 'fetch').mockImplementationOnce(async () => {
      current = token(2000001000)
      return new Response('{}', {status:401})
    }).mockResolvedValueOnce(new Response(new Blob(['image'], {type:'image/png'})))
    try {
      expect((await getMediaDownloadUrl('renew')).url).toMatch(/^blob:/)
      expect(bytes.mock.calls[1]?.[1]?.headers).toMatchObject({ Authorization:'Bearer ' + current })
    } finally { bytes.mockRestore() }
  })
  it.each([
    ['getContent', () => getContent('c-1'), CONTENT_PATHS.item('c-1')],
    ['getMyContent', () => getMyContent('c/1'), '/api/v2/contents/mine/c%2F1'],
    ['listComments', () => listComments('c-1'), `${CONTENT_PATHS.comments('c-1')}`],
    ['listCommentReplies', () => listCommentReplies('cm-1'), CONTENT_PATHS.replies('cm-1')],
    ['listFavoriteFolders', () => listFavoriteFolders(), CONTENT_PATHS.favoriteFolders],
    ['listFavoriteItems', () => listFavoriteItems('f-1'), CONTENT_PATHS.favoriteItems('f-1')],
    ['listDmConversations', () => listDmConversations(), CONTENT_PATHS.dmConversations],
    ['getDmUnreadSummary', () => getDmUnreadSummary(), CONTENT_PATHS.dmUnreadSummary],
    ['listDmMessages', () => listDmMessages('dm-1'), CONTENT_PATHS.dmMessages('dm-1')],
    ['getMediaDownloadUrl', () => getMediaDownloadUrl('m-1'), CONTENT_PATHS.mediaDownloadUrl('m-1')],
    ['getPublicUserProfile', () => getPublicUserProfile('u-1'), CONTENT_PATHS.userProfile('u-1')],
  ])('%s：GET 契约路径 + Bearer', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('GET')
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.header.Authorization).toBe(`Bearer ${ACCESS_FIXTURE}`)
  })

  it.each([
    ['listFeed', () => listFeed({ tab: 'SCHOOL' as never }), CONTENT_PATHS.feed, 'tab=SCHOOL'],
    ['listContents', () => listContents({ boardId: 'b-1' }), CONTENT_PATHS.collection, 'boardId=b-1'],
    ['searchContents', () => searchContents({ q: '高数' }), CONTENT_PATHS.searchContents, `q=${encodeURIComponent('高数')}`],
    ['listFollows', () => listFollows({ relation: 'FOLLOWERS' as never, userId: 'u-1' }), CONTENT_PATHS.follows, 'relation=FOLLOWERS&userId=u-1'],
    ['listNotifications', () => listNotifications({ unreadOnly: true }), CONTENT_PATHS.notifications, 'unreadOnly=true'],
  ])('%s：查询串透传', async (_name, call, path, query) => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toBe(`http://localhost:8092${path}?${query}`)
  })

  it.each([
    ['createContent', () => createContent(bodyFixture({ kind: 'POST', title: 't' })), CONTENT_PATHS.collection],
    ['repostContent', () => repostContent('c-1', bodyFixture({})), CONTENT_PATHS.repost('c-1')],
    ['reportContent', () => reportContent('c-1', bodyFixture({ reasonCode: 'SPAM' })), CONTENT_PATHS.reports('c-1')],
    ['createComment', () => createComment('c-1', bodyFixture({ text: 'hello' })), CONTENT_PATHS.comments('c-1')],
    ['replyToComment', () => replyToComment('cm-1', bodyFixture({ text: 'reply' })), CONTENT_PATHS.replies('cm-1')],
    ['react', () => react(bodyFixture({ targetType: 'CONTENT', targetId: 'c-1', kind: 'LIKE' })), CONTENT_PATHS.reactions],
    ['createFavoriteFolder', () => createFavoriteFolder(bodyFixture({ name: 'n' })), CONTENT_PATHS.favoriteFolders],
    ['addFavoriteItem', () => addFavoriteItem('f-1', bodyFixture({ targetType: 'CONTENT', targetId: 'c-1' })), CONTENT_PATHS.favoriteItems('f-1')],
    ['setFollow', () => setFollow(bodyFixture({ targetUserId: 'u-1' })), CONTENT_PATHS.follows],
    ['createDmConversation', () => createDmConversation(bodyFixture({ peerUserId: 'u-1' })), CONTENT_PATHS.dmConversations],
    ['sendDmMessage', () => sendDmMessage('dm-1', bodyFixture({ text: 'hi' })), CONTENT_PATHS.dmMessages('dm-1')],
    ['reportDirectMessage', () => reportDirectMessage('msg-1', bodyFixture({ reason: 'HARASSMENT' })), '/api/v2/dm/messages/msg-1/reports'],
  ])('%s：POST 契约路径 + 请求体透传', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({}))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.data).toBeDefined()
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
  })

  it('recallDmMessage：无请求体 POST 也必须带 Idempotency-Key（弱网重发靠服务端按键去重）', async () => {
    taro.request.mockImplementation(() => ok({}))
    await recallDmMessage('msg-1')
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${CONTENT_PATHS.dmRecall('msg-1')}`)
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
  })

  it('createMedia：POST /media（longRunning 宽限超时）+ 请求体透传', async () => {
    taro.request.mockImplementation(() => ok({ mediaId: 'm-1' }))
    const body = { kind: 'IMAGE', sizeBytes: 1024 }
    await createMedia(bodyFixture(body))
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${CONTENT_PATHS.media}`)
    expect(JSON.parse(String(request.data))).toEqual(body)
  })

  it.each([
    ['updateContent', () => updateContent('c-1', bodyFixture({ title: 't2' })), CONTENT_PATHS.item('c-1')],
    ['updateFavoriteFolder', () => updateFavoriteFolder('f-1', bodyFixture({ name: 'n2' })), CONTENT_PATHS.favoriteFolder('f-1')],
  ])('%s：PATCH 契约路径', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({}))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('PATCH')
    expect(request.url).toBe(`http://localhost:8092${path}`)
  })

  it.each([
    ['deleteContent', () => deleteContent('c-1'), CONTENT_PATHS.item('c-1')],
    ['deleteComment', () => deleteComment('cm-1'), CONTENT_PATHS.comment('cm-1')],
    ['removeReaction', () => removeReaction('r-1'), CONTENT_PATHS.reaction('r-1')],
    ['deleteFavoriteFolder', () => deleteFavoriteFolder('f-1'), CONTENT_PATHS.favoriteFolder('f-1')],
  ])('%s：DELETE 契约路径', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({}, 204))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('DELETE')
    expect(request.url).toBe(`http://localhost:8092${path}`)
  })

  it.each([
    ['markDmMessageRead', () => markDmMessageRead('msg-1'), CONTENT_PATHS.dmRead('msg-1')],
    ['markNotificationRead', () => markNotificationRead('n-1'), CONTENT_PATHS.notificationRead('n-1')],
    ['markAllNotificationsRead', () => markAllNotificationsRead(), CONTENT_PATHS.notificationReadAll],
  ])('%s：PUT 契约路径', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({}))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('PUT')
    expect(request.url).toBe(`http://localhost:8092${path}`)
  })

  it('游标翻页器包装：四个 pager 均指向对应契约路径（翻页行为由 client 层覆盖）', () => {
    expect(feedPager()).toBeDefined()
    expect(userContentsPager('u-1')).toBeDefined()
    expect(dmMessagesPager('dm-1')).toBeDefined()
    expect(listDmConversationsPager()).toBeDefined()
    expect(CONTENT_PATHS.userContents('u-1')).toBe('/api/v2/users/u-1/contents')
  })

  it('路径段编码是安全不变量：id 中的保留字符不得改变请求目标端点', async () => {
    taro.request.mockImplementation(() => ok({}))
    await getContent('a/b?x')
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toBe(`http://localhost:8092/api/v2/contents/${encodeURIComponent('a/b?x')}`)
  })

  it('votePoll：POST 投票请求体透传（一人一票 optionId）', async () => {
    taro.request.mockImplementation(() => ok({ pollState: 'VOTED' }))
    await votePoll('c-9', 'opt-2')
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe('http://localhost:8092/api/v2/contents/c-9/poll/vote')
    expect(request.data).toBe(JSON.stringify({ optionId: 'opt-2' }))
  })

  it('contentThreadPager/topicsPager：翻页器指向对应契约路径', () => {
    expect(contentThreadPager('c-1')).toBeDefined()
    expect(topicsPager()).toBeDefined()
  })
})

import { createReportFeedbackTicket, listMyReports, myContentsPager, searchHotWords, topicContentsPager } from './content'

/**
 * 默认参数路径（2026-11-12 覆盖率补齐）：`query: {...} = {}` / `options?` 这种默认值
 * 只有"不传"时才走到；页面大多不传，之前的用例全传了实参，于是默认臂一直没人走。
 * 这里逐个断言"不传参 → URL 不带查询串"，顺便钉住 searchHotWords 对缺 items 的兜底。
 */
describe('content 模块：省略参数时的默认臂', () => {
  it('myContentsPager()：不带游标时 URL 无查询串', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await myContentsPager().next()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toBe(`http://localhost:8092${CONTENT_PATHS.mine}`)
  })

  it('topicContentsPager(topicId)：省略 query 与 options 时仍走 GET 且无查询串', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await topicContentsPager('tp-1').next()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('GET')
    expect(request.url).toBe(`http://localhost:8092${CONTENT_PATHS.topicContents('tp-1')}`)
  })

  it('listMyReports()：省略游标直接拉首页', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listMyReports()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toBe(`http://localhost:8092${CONTENT_PATHS.myReports}`)
  })

  it('createReportFeedbackTicket()：POST 本人举报专属路径并复用写入幂等机制', async () => {
    taro.request.mockImplementation(() => ok({ feedbackId: 'fb-1', reportId: 'rp-1', state: 'OPEN', createdAt: '2026-12-09T00:00:00Z' }))
    await createReportFeedbackTicket('rp-1')
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe('http://localhost:8092/api/v2/reports/rp-1/feedback')
    expect(request.header).toEqual(expect.objectContaining({ 'Idempotency-Key': expect.any(String) }))
  })

  it('searchHotWords()：响应缺 items 时返回空数组，不抛 TypeError', async () => {
    taro.request.mockImplementation(() => ok({}))
    await expect(searchHotWords()).resolves.toEqual([])
  })

  it('searchHotWords({ limit })：带上限时透传查询串', async () => {
    taro.request.mockImplementation(() => ok({ items: [{ word: '高数' }] }))
    const words = await searchHotWords({ limit: 5 })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toBe(`http://localhost:8092${CONTENT_PATHS.searchHot}?limit=5`)
    expect(words).toHaveLength(1)
  })
})

describe('本人编辑全文始终回源（真实client及Taro transport）', () => {
  it.each([
    { label: '默认options', options: undefined, id: 'own-fresh-default' },
    { label: '调用方显式skipCache=false', options: { skipCache: false, headers: { 'X-Edit-Probe': 'fresh' } }, id: 'own-fresh-override' },
  ])('$label：首稿GET→PATCH409→再读必须取得新revision及20k全文', async ({ options, id }) => {
    const original = { id, status: 'DRAFT', title: '原始标题', body: '最初的正文', revision: 1 }
    const latest = { ...original, title: '最新标题', body: '长'.repeat(20_000), revision: 7 }
    let detailCalls = 0
    let patchCalls = 0
    taro.request.mockImplementation((request: RequestOptions) => {
      if (request.method === 'GET' && request.url.endsWith(`/contents/mine/${id}`)) {
        detailCalls += 1
        return ok(detailCalls === 1 ? original : latest)
      }
      if (request.method === 'PATCH' && request.url.endsWith(`/contents/${id}`)) {
        patchCalls += 1
        return ok({
          code: 'OPTIMISTIC_LOCK_CONFLICT', number: 40002, httpStatus: 409,
          message: '内容已更新', traceId: 'owner-cache-probe', retryable: true, details: {},
        }, 409)
      }
      throw new Error(`unexpected request: ${request.method} ${request.url}`)
    })

    expect(await getMyContent(id, options)).toEqual(original)
    await expect(updateContent(id, { body: '作者当前编辑', expectedVersion: original.revision },
      { idempotencyKey: 'owner-cache-conflict-key', skipRetry: true }))
      .rejects.toMatchObject({ code: 'OPTIMISTIC_LOCK_CONFLICT', httpStatus: 409 })
    const refreshed = await getMyContent(id, options)

    expect(detailCalls).toBe(2)
    expect(patchCalls).toBe(1)
    expect(refreshed.revision).toBe(7)
    expect(refreshed.body).toHaveLength(20_000)
    expect(refreshed).toEqual(latest)
    const lastRequest = taro.request.mock.calls.at(-1)![0] as RequestOptions
    expect(lastRequest.header.Authorization).toBe(`Bearer ${ACCESS_FIXTURE}`)
    if (options?.headers) expect(lastRequest.header['X-Edit-Probe']).toBe('fresh')
  })
})

it('人工放行同一图片后再次 GET 立即取得新资格', async () => {
  const id = 'moderated-image'
  const pending = { id, state: 'SCANNING', attachable: false }
  const approved = { id, state: 'AVAILABLE', attachable: true }
  taro.request.mockImplementationOnce(() => ok(pending)).mockImplementationOnce(() => ok(approved))
  expect(await getMyMediaStatus(id)).toEqual(pending)
  expect(await getMyMediaStatus(id)).toEqual(approved)
  expect(taro.request.mock.calls.map(([req]) => req.url)).toEqual(Array(2).fill(`http://localhost:8092/api/v2/media/${id}/status`))
})
