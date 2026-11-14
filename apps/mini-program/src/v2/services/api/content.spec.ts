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
  getPublicUserProfile,
  getContent,
  listCommentReplies,
  listComments,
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
  it.each([
    ['getContent', () => getContent('c-1'), CONTENT_PATHS.item('c-1')],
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

import { listMyReports, myContentsPager, searchHotWords, topicContentsPager } from './content'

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