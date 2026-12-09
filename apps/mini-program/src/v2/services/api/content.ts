/**
 * V2 内容与社交接口（小程序端）。
 * 类型全部来自生成的 OpenAPI schema；列表一律通过 `pager/page/nextPage` 游标封装，
 * 页面不得自己拼 cursor/limit，也不得下发任何租户字段。
 */
import { apiClient, V2ApiError, type CursorPage, type CursorPager, type QueryParams, type RequestOptions } from './client'
import type { components } from '@api-schema'
import { mediaRequestScope, resolveMediaImage, releaseMediaImage } from './protected-media'
import { mapWithConcurrency } from '../../shared/concurrency'

type Schemas = components['schemas']

/** 路径段编码：UUID/ID 中的保留字符不得改变请求的目标端点。 */
function seg(value: string): string {
  return encodeURIComponent(value)
}
export type Content = Schemas['Content']
export type MyContent = Schemas['MyContent']
export type MyContentDetail = Schemas['MyContentDetail']
export type MyContentSubmitReceipt = Schemas['MyContentSubmitReceipt']
export type ContentFilterKind = Schemas['ContentFilterKind']
export type Comment = Schemas['Comment']
export type LegacyAnonymousComment = Schemas['LegacyAnonymousComment']
export type DmMessage = Schemas['DmMessage']
export type DmConversation = Schemas['DmConversation']
export type Notification = Schemas['Notification']
export type NotificationPreferenceKind = Schemas['NotificationPreferenceKind']

export const CONTENT_PATHS = {
  collection: '/api/v2/contents',
  // 路径段一律编码：id 可能来自分享卡片/扫码构造的路由参数，裸拼 `..` 或分隔符
  // 会让请求漂到同前缀下的别的端点（仍带合法 token）。encode 一次在客户端兜死。
  item: (id: string) => `/api/v2/contents/${seg(id)}`,
  mine: '/api/v2/contents/mine',
  myItem: (id: string) => `/api/v2/contents/mine/${seg(id)}`,
  submit: (id: string) => `/api/v2/contents/${seg(id)}/submit`,
  repost: (id: string) => `/api/v2/contents/${seg(id)}/repost`,
  reports: (id: string) => `/api/v2/contents/${seg(id)}/reports`,
  comments: (id: string) => `/api/v2/contents/${seg(id)}/comments`,
  comment: (id: string) => `/api/v2/comments/${seg(id)}`,
  legacyRepublishComment: (id: string) => `/api/v2/comments/${seg(id)}/legacy-republish`,
  myLegacyAnonymousComments: '/api/v2/comments/me/legacy-anonymous',
  commentReports: (id: string) => `/api/v2/comments/${seg(id)}/reports`,
  commentContext: (id: string) => `/api/v2/comments/${seg(id)}/context`,
  commentPin: (contentId: string, commentId: string) =>
    `/api/v2/contents/${seg(contentId)}/comments/${seg(commentId)}/pin`,
  commentUnpin: (contentId: string, commentId: string) =>
    `/api/v2/contents/${seg(contentId)}/comments/${seg(commentId)}/unpin`,
  replies: (id: string) => `/api/v2/comments/${seg(id)}/replies`,
  feed: '/api/v2/feed',
  topics: '/api/v2/topics',
  topicContents: (id: string) => `/api/v2/topics/${seg(id)}/contents`,
  userContents: (id: string) => `/api/v2/users/${seg(id)}/contents`,
  userProfile: (id: string) => `/api/v2/users/${seg(id)}/profile`,
  searchContents: '/api/v2/search/contents',
  searchAggregate: '/api/v2/search',
  myReports: '/api/v2/reports/mine',
  reportFeedback: (id: string) => `/api/v2/reports/${seg(id)}/feedback`,
  searchHot: '/api/v2/search/hot',
  reactions: '/api/v2/reactions',
  reaction: (id: string) => `/api/v2/reactions/${seg(id)}`,
  reactionActors: (targetType: string, targetId: string) => `/api/v2/reactions/${targetType}/${seg(targetId)}/actors`,
  favoriteFolders: '/api/v2/favorites/folders',
  favoriteFolder: (id: string) => `/api/v2/favorites/folders/${seg(id)}`,
  favoriteItems: (id: string) => `/api/v2/favorites/folders/${seg(id)}/items`,
  follows: '/api/v2/follows',
  userRelationship: (id: string) => `/api/v2/users/${seg(id)}/relationship`,
  usersSearch: '/api/v2/users',
  dmConversations: '/api/v2/dm/conversations',
  dmUnreadSummary: '/api/v2/dm/unread-summary',
  dmRequestAccept: (id: string) => `/api/v2/dm/conversations/${seg(id)}/request-accept`,
  dmRequestHide: (id: string) => `/api/v2/dm/conversations/${seg(id)}/request-hide`,
  dmRequestUnhide: (id: string) => `/api/v2/dm/conversations/${seg(id)}/request-unhide`,
  dmMessages: (id: string) => `/api/v2/dm/conversations/${seg(id)}/messages`,
  dmMessagesSearch: (id: string) => `/api/v2/dm/conversations/${seg(id)}/search`,
  dmPin: (id: string) => `/api/v2/dm/conversations/${seg(id)}/pin`,
  dmUnpin: (id: string) => `/api/v2/dm/conversations/${seg(id)}/unpin`,
  dmMute: (id: string) => `/api/v2/dm/conversations/${seg(id)}/mute`,
  dmUnmute: (id: string) => `/api/v2/dm/conversations/${seg(id)}/unmute`,
  dmDetail: (id: string) => `/api/v2/dm/conversations/${seg(id)}`,
  dmContext: (id: string, messageId: string) => `/api/v2/dm/conversations/${seg(id)}/messages/${seg(messageId)}/context`,
  dmReadState: (id: string) => `/api/v2/dm/conversations/${seg(id)}/read-state`,
  dmRecall: (id: string) => `/api/v2/dm/messages/${seg(id)}/recall`,
  dmRead: (id: string) => `/api/v2/dm/messages/${seg(id)}/read`,
  dmForward: '/api/v2/dm/messages/forward',
  notifications: '/api/v2/notifications',
  notificationUnreadCounts: '/api/v2/notifications/unread-counts',
  notificationRead: (id: string) => `/api/v2/notifications/${seg(id)}/read`,
  notificationReadBatch: '/api/v2/notifications/read-batch',
  notificationReadAll: '/api/v2/notifications/read-all',
  platformNotifications: '/api/v2/notifications/platform',
  notificationSubscriptions: '/api/v2/notification-subscriptions',
  platformNotificationRead: (id: string) => `/api/v2/notifications/platform/${seg(id)}/read`,
  platformNotificationReadAll: '/api/v2/notifications/platform/read-all',
  notificationPreferences: '/api/v2/notification-preferences',
  userNotificationSettings: '/api/v2/users/notification-settings',
  forumSettingsClient: '/api/v2/forum-settings/client',
  media: '/api/v2/media',
  mediaStatus: (id: string) => `/api/v2/media/${seg(id)}/status`,
  mediaComplete: (id: string) => `/api/v2/media/${seg(id)}/complete`,
  mediaBytes: (id: string) => `/api/v2/media/${seg(id)}/bytes`,
  mediaDownloadUrl: (id: string) => `/api/v2/media/${seg(id)}/download-url`,
  mediaDownloadUrls: () => '/api/v2/media/download-urls',
} as const

// ---------- 内容 ----------

/** feed 分栏：RECOMMEND/SCHOOL 同一条时间线查询；FOLLOWING 关注过滤；HOT 近 14 天热度分倒序。 */
export type FeedTab = 'RECOMMEND' | 'FOLLOWING' | 'SCHOOL' | 'HOT'

export function feedPager(query: { cursor?: string; limit?: number; tab?: FeedTab } = {}, options?: RequestOptions): CursorPager<Content> {
  return apiClient.pager<Content>(CONTENT_PATHS.feed, query as QueryParams, options)
}

export type TopicSummary = Schemas['TopicSummary']
export type ContentPollState = Schemas['ContentPollState']

/** 投票/改票（一人一票，重复投同一选项幂等）：响应即投票后的完整投票态。 */
export function votePoll(contentId: string, optionId: string, options?: RequestOptions): Promise<ContentPollState> {
  return apiClient.post<ContentPollState>(`/api/v2/contents/${seg(contentId)}/poll/vote`, { optionId }, options)
}

export type PartyActionReceipt = Schemas['PartyActionReceipt']

/**
 * 组局报名（组局 v1）：作者不可报名自己的局（403）、截止 400、满员 409；
 * 重复报名幂等返回当前报名数，退出后再报名重新激活。响应即报名后的当前有效报名数。
 */
export function joinParty(contentId: string, options?: RequestOptions): Promise<PartyActionReceipt> {
  return apiClient.post<PartyActionReceipt>(`/api/v2/contents/${seg(contentId)}/party/join`, {}, options)
}

/** 退出组局报名：从未报名 400，重复退出幂等；响应即退出后的当前有效报名数。 */
export function quitParty(contentId: string, options?: RequestOptions): Promise<PartyActionReceipt> {
  return apiClient.post<PartyActionReceipt>(`/api/v2/contents/${seg(contentId)}/party/quit`, {}, options)
}

/** 关闭组局报名（P0-4/8）：仅组织者；幂等空操作。 */
export function closeParty(contentId: string, options?: RequestOptions): Promise<PartyActionReceipt> {
  return apiClient.post<PartyActionReceipt>(`/api/v2/contents/${seg(contentId)}/party/close`, {}, options)
}

/** 组局报名名册（P0-8）：仅组织者与同校管理员。 */
export type PartyMembersView = Schemas['PartyMembersView']
export function listPartyMembers(contentId: string, _options?: RequestOptions): Promise<PartyMembersView> {
  return apiClient.get<PartyMembersView>(`/api/v2/contents/${seg(contentId)}/party/members`)
}

/** 串文后续帖（串文 v1）：任意一环传入枚举追加帖（叙事正序）；根帖由详情自携。 */
/** 作者中心「我的帖子」：归属只取签名账号，列表含标题/摘要/驳回原因。 */
export function myContentsPager(query: { cursor?: string; limit?: number } = {}): CursorPager<MyContent> {
  return apiClient.pager<MyContent>(CONTENT_PATHS.mine, query as QueryParams)
}

/** 本人完整正文：租户/归属只由服务端可信身份裁决，公共详情仍使用getContent。 */
export function getMyContent(contentId: string, options?: RequestOptions): Promise<MyContentDetail> {
  // 本人编辑/冲突核对必须回源：失败的PATCH不会清GET缓存，调用方也不能重新开启缓存。
  return apiClient.get<MyContentDetail>(CONTENT_PATHS.myItem(contentId), undefined, { ...options, skipCache: true })
}

/** 重新提交审核：仅 DRAFT 可提交；写操作不静默重试。 */
export function submitMyContent(contentId: string, options?: RequestOptions): Promise<MyContentSubmitReceipt> {
  return apiClient.post<MyContentSubmitReceipt>(CONTENT_PATHS.submit(contentId), undefined,
    { skipRetry: true, ...options })
}

export function contentThreadPager(contentId: string, query: { cursor?: string; limit?: number } = {}): CursorPager<Content> {  return apiClient.pager<Content>(`/api/v2/contents/${seg(contentId)}/thread`, query as QueryParams)
}

/** 话题广场：ACTIVE 话题，新创建在前；计数仅展示。 */
export function topicsPager(query: { cursor?: string; limit?: number } = {}, options?: RequestOptions): CursorPager<TopicSummary> {
  return apiClient.pager<TopicSummary>(CONTENT_PATHS.topics, query as QueryParams, options)
}

/** 话题内容流：与 feed 同一套 Content 视图与策略口径。 */
export function topicContentsPager(topicId: string, query: { cursor?: string; limit?: number } = {}, options?: RequestOptions): CursorPager<Content> {
  return apiClient.pager<Content>(CONTENT_PATHS.topicContents(topicId), query as QueryParams, options)
}

export function listFeed(query: { cursor?: string; limit?: number; tab?: FeedTab } = {}): Promise<CursorPage<Content>> {
  return apiClient.page<Content>(CONTENT_PATHS.feed, query as QueryParams)
}

export function listContents(query: { cursor?: string; limit?: number; boardId?: string; authorId?: string; kind?: ContentFilterKind } = {}): Promise<CursorPage<Content>> {
  return apiClient.page<Content>(CONTENT_PATHS.collection, query as QueryParams)
}

export function getContent(contentId: string, options?: RequestOptions): Promise<Content> {
  return apiClient.get<Content>(CONTENT_PATHS.item(contentId), undefined, options)
}

export function createContent(body: Schemas['ContentCreateRequest'], options?: RequestOptions): Promise<Content> {
  return apiClient.post<Content>(CONTENT_PATHS.collection, body, options)
}

export function updateContent(contentId: string, body: Schemas['ContentUpdateRequest'], options?: RequestOptions): Promise<Content> {
  return apiClient.patch<Content>(CONTENT_PATHS.item(contentId), body, options)
}

export function deleteContent(contentId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(CONTENT_PATHS.item(contentId), options)
}

export function repostContent(contentId: string, body: Schemas['ContentRepostRequest'], options?: RequestOptions): Promise<Content> {
  return apiClient.post<Content>(CONTENT_PATHS.repost(contentId), body, options)
}

export function reportContent(contentId: string, body: Schemas['ReportCreateRequest'], options?: RequestOptions): Promise<Schemas['ReportReceipt']> {
  return apiClient.post<Schemas['ReportReceipt']>(CONTENT_PATHS.reports(contentId), body, options)
}

/** 举报评论/楼中楼回复（契约 POST /comments/{id}/reports：回复即评论，同一端点）。 */
export function reportComment(commentId: string, body: Schemas['ReportCreateRequest'], options?: RequestOptions): Promise<Schemas['ReportReceipt']> {
  return apiClient.post<Schemas['ReportReceipt']>(CONTENT_PATHS.commentReports(commentId), body, options)
}

export function userContentsPager(userId: string, query: { cursor?: string; limit?: number } = {}): CursorPager<Content> {
  return apiClient.pager<Content>(CONTENT_PATHS.userContents(userId), query)
}

/** 公开用户资料（GET /users/{id}/profile）：昵称 + 认证态 + 可用状态；头像/简介不在契约内。 */
export function getPublicUserProfile(userId: string, options?: RequestOptions): Promise<Schemas['PublicUserProfile']> {
  return apiClient.get<Schemas['PublicUserProfile']>(CONTENT_PATHS.userProfile(userId), undefined, options)
}

export function searchContents(query: { q: string; cursor?: string; limit?: number }): Promise<CursorPage<Content>> {
  return apiClient.page<Content>(CONTENT_PATHS.searchContents, query as QueryParams)
}

/** 近 7 天热搜词（GET /search/hot）：服务端按 search_log 倒序 TOP，不下发搜索者身份。 */
export type HotWordItem = Schemas['HotWordItem']
export function searchHotWords(query: { limit?: number } = {}, options?: RequestOptions): Promise<HotWordItem[]> {
  return apiClient.get<Schemas['HotWordsResponse']>(CONTENT_PATHS.searchHot, query as QueryParams, options)
    .then((res) => res.items ?? [])
}

/** 聚合搜索（GET /search）：内容/用户/商品三域同词一次返回，各域独立游标。 */
export type AggregateSearchResult = Schemas['AggregateSearchResponse']
export function aggregateSearch(
  query: { q: string; cursor?: string; usersCursor?: string; goodsCursor?: string; limit?: number },
  options?: RequestOptions,
): Promise<AggregateSearchResult> {
  return apiClient.get<AggregateSearchResult>(CONTENT_PATHS.searchAggregate, query as QueryParams, options)
}

/** 我的举报结果（GET /reports/mine，M2）：只返回签名账号自己的举报与裁决理由。 */
export function listMyReports(query: { cursor?: string; limit?: number } = {},
                              options?: RequestOptions): Promise<CursorPage<Schemas['MyReport']>> {
  return apiClient.page<Schemas['MyReport']>(CONTENT_PATHS.myReports, query as QueryParams, options)
}

/** 将本人针对私信的举报转为客服工单，服务端按举报 ID 幂等并自动绑定案件证据。 */
export function createReportFeedbackTicket(reportId: string,
                                           options?: RequestOptions): Promise<Schemas['ReportSupportTicketReceipt']> {
  return apiClient.post<Schemas['ReportSupportTicketReceipt']>(
    CONTENT_PATHS.reportFeedback(reportId), undefined, options,
  )
}

// ---------- 评论 ----------

export function listComments(contentId: string, query: { cursor?: string; limit?: number; sort?: 'HOTTEST' | 'NEWEST' } = {})
  : Promise<Schemas['CommentListResponse']> {
  // 用完整契约响应保留置顶摘要；普通 `page()` 会把游标三元组之外的字段丢掉。
  return apiClient.get<Schemas['CommentListResponse']>(CONTENT_PATHS.comments(contentId),
    query as QueryParams, { skipCache: true })
}

/** 作者置顶本人在本人帖子下发布的可见评论；权限与双重归属校验由服务端执行。 */
export function pinCommentByAuthor(contentId: string, commentId: string,
                                    options?: RequestOptions): Promise<Schemas['CommentPinReceipt']> {
  return apiClient.post<Schemas['CommentPinReceipt']>(CONTENT_PATHS.commentPin(contentId, commentId), undefined,
    { skipRetry: true, ...options })
}

export function unpinCommentByAuthor(contentId: string, commentId: string,
                                      options?: RequestOptions): Promise<Schemas['CommentPinReceipt']> {
  return apiClient.post<Schemas['CommentPinReceipt']>(CONTENT_PATHS.commentUnpin(contentId, commentId), undefined,
    { skipRetry: true, ...options })
}

export function createComment(contentId: string, body: Schemas['CommentCreateRequest'], options?: RequestOptions): Promise<Comment> {
  return apiClient.post<Comment>(CONTENT_PATHS.comments(contentId), body, options)
}

/** 作者主动把历史匿名评论/回复作为新的实名一级评论发布；服务端永久记录来源映射。 */
export function republishLegacyAnonymousComment(commentId: string, options?: RequestOptions): Promise<Comment> {
  return apiClient.post<Comment>(CONTENT_PATHS.legacyRepublishComment(commentId), undefined,
    { skipRetry: true, ...options })
}

export function replyToComment(commentId: string, body: Schemas['CommentReplyRequest'], options?: RequestOptions): Promise<Comment> {
  return apiClient.post<Comment>(CONTENT_PATHS.replies(commentId), body, options)
}

/**
 * 删除自己的评论（DELETE /comments/{id}）：软删事实，服务端 204。
 * 作者重复删除幂等收口，弱网重试安全。
 */
export function deleteComment(commentId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(CONTENT_PATHS.comment(commentId), options)
}

/** 作者私有的历史匿名评论/回复清单；作者与学校范围由服务端会话确定。 */
export function listMyLegacyAnonymousComments(query: { cursor?: string; limit?: number } = {})
  : Promise<CursorPage<Schemas['LegacyAnonymousComment']>> {
  return apiClient.page<Schemas['LegacyAnonymousComment']>(CONTENT_PATHS.myLegacyAnonymousComments,
    query as QueryParams, { skipCache: true })
}

/**
 * 楼中楼回复列表（GET /comments/{id}/replies）：路径 id 为父评论，游标分页，时间倒序。
 * 内容对读者不可见时服务端与一级评论同口径返回空页（不带游标）。
 */
export function getCommentContext(commentId: string, query: { cursor?: string } = {}): Promise<Schemas['CommentContext']> {
  return apiClient.get<Schemas['CommentContext']>(CONTENT_PATHS.commentContext(commentId), query, { skipCache: true })
}

export function listCommentReplies(commentId: string, query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Comment>> {
  return apiClient.page<Comment>(CONTENT_PATHS.replies(commentId), query as QueryParams, { skipCache: true })
}

// ---------- 表态 / 收藏 / 关注 ----------

export function react(body: Schemas['ReactionCreateRequest'], options?: RequestOptions): Promise<Schemas['Reaction']> {
  return apiClient.post<Schemas['Reaction']>(CONTENT_PATHS.reactions, body, options)
}

export function removeReaction(reactionId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(CONTENT_PATHS.reaction(reactionId), options)
}

export function listFavoriteFolders(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Schemas['FavoriteFolder']>> {
  return apiClient.page<Schemas['FavoriteFolder']>(CONTENT_PATHS.favoriteFolders, query)
}

export function createFavoriteFolder(body: Schemas['FavoriteFolderCreateRequest'], options?: RequestOptions): Promise<Schemas['FavoriteFolder']> {
  return apiClient.post<Schemas['FavoriteFolder']>(CONTENT_PATHS.favoriteFolders, body, options)
}

/** 收藏夹改名/改可见性（PATCH 语义：null 不改）。 */
export function updateFavoriteFolder(folderId: string, body: Schemas['FavoriteFolderUpdateRequest'], options?: RequestOptions): Promise<Schemas['FavoriteFolder']> {
  return apiClient.patch<Schemas['FavoriteFolder']>(CONTENT_PATHS.favoriteFolder(folderId), body, options)
}

/** 删除收藏夹（软删，仅本人）。 */
export function deleteFavoriteFolder(folderId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(CONTENT_PATHS.favoriteFolder(folderId), options)
}

/**
 * 收藏夹内条目列表（GET /favorites/folders/{folderId}/items，仅自己的夹）：
 * 游标分页，item 形状 = FavoriteItem（targetType/targetId/createdAt，无目标摘要字段）。
 */
export function listFavoriteItems(folderId: string, query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Schemas['FavoriteItem']>> {
  return apiClient.page<Schemas['FavoriteItem']>(CONTENT_PATHS.favoriteItems(folderId), query)
}

export function addFavoriteItem(folderId: string, body: Schemas['FavoriteItemCreateRequest'], options?: RequestOptions): Promise<Schemas['FavoriteItem']> {
  return apiClient.post<Schemas['FavoriteItem']>(CONTENT_PATHS.favoriteItems(folderId), body, options)
}

export function listFollows(query: { cursor?: string; limit?: number; relation?: 'FOLLOWING' | 'FOLLOWERS'; userId?: string } = {}): Promise<CursorPage<Schemas['Follow']>> {
  return apiClient.page<Schemas['Follow']>(CONTENT_PATHS.follows, query as QueryParams)
}

export function setFollow(body: Schemas['FollowRequest'], options?: RequestOptions): Promise<Schemas['FollowState']> {
  return apiClient.post<Schemas['FollowState']>(CONTENT_PATHS.follows, body, options)
}

// ---------- 关系聚合（Threads 会话名片卡/通知行关注按钮） ----------

/** 读者 → 目标的关注聚合：关注按钮初始态、互关文案与真实粉丝数，一次读齐。 */
export function getUserRelationship(userId: string, options?: RequestOptions): Promise<Schemas['UserRelationship']> {
  return apiClient.get<Schemas['UserRelationship']>(CONTENT_PATHS.userRelationship(userId), undefined, options)
}

export type UserSummary = Schemas['UserSummary']

/** 按昵称前缀搜同校用户（新消息选人）：本校 ACTIVE、排除本人。 */
export function searchUsers(query: { query: string; cursor?: string; limit?: number } = { query: '' }): Promise<CursorPage<UserSummary>> {
  return apiClient.page<UserSummary>(CONTENT_PATHS.usersSearch, query as QueryParams)
}

// ---------- 用户限制（V68，DM 作用域 v1；Threads restrict 同型） ----------

/** 我限制的人（ID 倒序游标分页）：被限制方私信不进收件箱、不通知、对方无感知。 */
export function listUserRestricts(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Schemas['UserRestrict']>> {
  return apiClient.page<Schemas['UserRestrict']>('/api/v2/users/restricts', query as QueryParams)
}

/**
 * 限制 / 取消限制（状态设置范式，与拉黑同型幂等）。
 * 只宣称 DM 收件方向效果；评论审批等站内全域效果不在本批契约。
 */
export function setUserRestricted(body: Schemas['UserRestrictRequest'], options?: RequestOptions): Promise<Schemas['UserRestrictState']> {
  return apiClient.post<Schemas['UserRestrictState']>('/api/v2/users/restricts', body, { skipRetry: true, ...options })
}

// ---------- 用户举报 ----------

/** 举报用户（会话/主页入口）：受理与去重由举报域完成，回执只带受理状态。 */
export function reportUser(userId: string, body: Schemas['ReportCreateRequest'], options?: RequestOptions): Promise<Schemas['ReportReceipt']> {
  return apiClient.post<Schemas['ReportReceipt']>(`/api/v2/users/${seg(userId)}/reports`, body, { skipRetry: true, ...options })
}

/** 举报一条私信；服务端将其绑定到当前用户可访问的入站消息。 */
export function reportDirectMessage(messageId: string, body: Schemas['ReportCreateRequest'], options?: RequestOptions): Promise<Schemas['ReportReceipt']> {
  return apiClient.post<Schemas['ReportReceipt']>(`/api/v2/dm/messages/${seg(messageId)}/reports`, body,
    { skipRetry: true, ...options })
}

// ---------- 用户拉黑（V55，DM 作用域 v1） ----------

/**
 * 我拉黑的人（GET /users/blocks，ID 倒序游标分页）。
 * 拉黑的可见性效果当前只有 DM 禁发（双向静默）；内容 feed 互不可见不在本批建模。
 */
export function listBlockedUsers(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Schemas['UserBlock']>> {
  return apiClient.page<Schemas['UserBlock']>('/api/v2/users/blocks', query as QueryParams)
}

/**
 * 拉黑 / 解除拉黑（POST /users/blocks，状态设置范式，与 followUser 同型幂等）。
 * blocked=true 后双向 DM 禁发（65_006 USER_BLOCKED，发送守卫在任何写之前拒绝）；
 * 不能拉黑自己（400）。Idempotency-Key 必填。
 */
export function setUserBlocked(body: Schemas['UserBlockRequest'], options?: RequestOptions): Promise<Schemas['UserBlockState']> {
  return apiClient.post<Schemas['UserBlockState']>('/api/v2/users/blocks', body, { skipRetry: true, ...options })
}

// ---------- 私聊 ----------

/**
 * 会话列表（scope=INBOX 收件箱 / REQUESTS 陌生消息请求 / HIDDEN 已隐藏请求）。
 * DmConversation 自 2026-10-08 批次携带 lastMessagePreview/blocked/pendingRequest 真实取值。
 */
export function listDmConversations(query: { cursor?: string; limit?: number; scope?: 'INBOX' | 'REQUESTS' | 'HIDDEN'; query?: string } = {}): Promise<CursorPage<Schemas['DmConversation']>> {
  return apiClient.page<Schemas['DmConversation']>(CONTENT_PATHS.dmConversations, query)
}

export function listDmConversationsPager(query: { cursor?: string; limit?: number; scope?: 'INBOX' | 'REQUESTS' | 'HIDDEN'; query?: string } = {}): CursorPager<Schemas['DmConversation']> {
  return apiClient.pager<Schemas['DmConversation']>(CONTENT_PATHS.dmConversations, query)
}

/** 接受陌生消息请求（仅接收方语义生效；幂等）。 */
export function acceptDmRequest(conversationId: string, options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmRequestAccept(conversationId), undefined, options)
}

/** 隐藏陌生消息请求（仅接收方；幂等；scope=HIDDEN 可见）。 */
export function hideDmRequest(conversationId: string, options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmRequestHide(conversationId), undefined, options)
}

/** 取消隐藏（仅接收方；幂等；回到 REQUESTS）。 */
export function unhideDmRequest(conversationId: string, options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmRequestUnhide(conversationId), undefined, options)
}

export function createDmConversation(body: Schemas['DmConversationCreateRequest'], options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmConversations, body, options)
}

/**
 * 跨会话未读总览（R-3，2026-10-24）：tabBar 红点与请求角标的事实源——
 * totalUnread 排除我隐藏的请求与我限制的对端；pendingRequests 是等待我处理的请求数。
 */
export function getDmUnreadSummary(options?: RequestOptions): Promise<Schemas['DmUnreadSummary']> {
  return apiClient.get<Schemas['DmUnreadSummary']>(CONTENT_PATHS.dmUnreadSummary, undefined, options)
}

/** V125：置顶会话（按参与者维度，幂等；重复置顶刷新置顶时刻）。 */
export function pinDmConversation(conversationId: string, options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmPin(conversationId), undefined, options)
}

/** V125：取消置顶（幂等）。 */
export function unpinDmConversation(conversationId: string, options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmUnpin(conversationId), undefined, options)
}

/** V125：开启免打扰（新消息不弹红点/不发通知，列表仍可见；幂等）。 */
export function muteDmConversation(conversationId: string, options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmMute(conversationId), undefined, options)
}

/** V125：取消免打扰（幂等）。 */
export function unmuteDmConversation(conversationId: string, options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmUnmute(conversationId), undefined, options)
}

/** V125：已读回执详情（1:1 会话"对方读没读我发的消息、读到哪了"）。 */
export function getDmConversation(conversationId: string, options?: RequestOptions): Promise<DmConversation> {
  return apiClient.get<DmConversation>(CONTENT_PATHS.dmDetail(conversationId), undefined, options)
}

export function getDmMessageContext(conversationId: string, messageId: string, query: { before?: number; after?: number; olderCursor?: string; newerCursor?: string } = {}, options?: RequestOptions): Promise<Schemas['DmMessageContext']> {
  return apiClient.get<Schemas['DmMessageContext']>(CONTENT_PATHS.dmContext(conversationId, messageId), query, options)
}

export function getDmReadState(conversationId: string, options?: RequestOptions): Promise<Schemas['DmReadState']> {
  return apiClient.get<Schemas['DmReadState']>(CONTENT_PATHS.dmReadState(conversationId), undefined, options)
}

export function dmMessagesPager(conversationId: string, query: { cursor?: string; limit?: number } = {}): CursorPager<DmMessage> {
  return apiClient.pager<DmMessage>(CONTENT_PATHS.dmMessages(conversationId), query)
}

export function listDmMessages(conversationId: string, query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<DmMessage>> {
  return apiClient.page<DmMessage>(CONTENT_PATHS.dmMessages(conversationId), query)
}

/**
 * 发送消息：弱网重发必须复用同一 Idempotency-Key（页面把 key 存在草稿里，
 * 失败后原样重试即可，服务端按 key 返回首次结果，不会出现第二条消息事实）。
 */
export function sendDmMessage(conversationId: string, body: Schemas['DmMessageSendRequest'], options?: RequestOptions): Promise<DmMessage> {
  return apiClient.post<DmMessage>(CONTENT_PATHS.dmMessages(conversationId), body, options)
}

export function recallDmMessage(messageId: string, options?: RequestOptions): Promise<DmMessage> {
  return apiClient.post<DmMessage>(CONTENT_PATHS.dmRecall(messageId), undefined, options)
}

export function markDmMessageRead(messageId: string, options?: RequestOptions): Promise<Schemas['DmReadReceipt']> {
  return apiClient.put<Schemas['DmReadReceipt']>(CONTENT_PATHS.dmRead(messageId), undefined, options)
}

/**
 * 会话内消息搜索（V113）：按正文关键词在指定会话内 LIKE 子串匹配，最新优先。
 * 用于聊天页右上角搜索入口；返回游标分页，前端点击结果定位到对应消息。
 */
export function searchDmMessages(conversationId: string, query: { keyword: string; cursor?: string; limit?: number }): Promise<CursorPage<DmMessage>> {
  return apiClient.page<DmMessage>(CONTENT_PATHS.dmMessagesSearch(conversationId), query as QueryParams)
}

/**
 * 转发消息到多个会话（V113）：在每个目标会话新建一条文本消息，正文与原消息一致。
 * 原消息必须是当前用户参与的会话里的消息；目标会话必须已存在且当前用户参与其中。
 */
export function forwardDmMessage(body: Schemas['DmMessageForwardRequest'], options?: RequestOptions): Promise<Schemas['DmMessageForwardResponse']> {
  return apiClient.post<Schemas['DmMessageForwardResponse']>(CONTENT_PATHS.dmForward, body, options)
}

// ---------- 通知 / 媒体 ----------

export function listNotifications(query: { cursor?: string; limit?: number; unreadOnly?: boolean; category?: string } = {}): Promise<CursorPage<Notification>> {
  return apiClient.page<Notification>(CONTENT_PATHS.notifications, query as QueryParams)
}

export type NotificationUnreadCounts = Schemas['NotificationUnreadCounts']

/** 未读数按类目（P2-10）：社交 + 平台两源在服务端合并，九个类目恒在、无未读为 0。 */
export function getNotificationUnreadCounts(options?: RequestOptions): Promise<NotificationUnreadCounts> {
  return apiClient.get<NotificationUnreadCounts>(CONTENT_PATHS.notificationUnreadCounts, undefined, options)
}

export function markNotificationRead(notificationId: string, options?: RequestOptions): Promise<Notification> {
  return apiClient.put<Notification>(CONTENT_PATHS.notificationRead(notificationId), undefined, options)
}

/** 全部通知标记已读：返回本次实际置读条数（幂等，无未读为 0）。 */
export function markNotificationBatchRead(notificationIds: string[]): Promise<Schemas['NotificationReadAllReceipt']> {
  return apiClient.put(CONTENT_PATHS.notificationReadBatch, { notificationIds })
}

export function markAllNotificationsRead(options?: RequestOptions, category?: string): Promise<Schemas['NotificationReadAllReceipt']> {
  return apiClient.put<Schemas['NotificationReadAllReceipt']>(CONTENT_PATHS.notificationReadAll, undefined, options, category ? { category } : undefined)
}

/**
 * 平台通知收件箱（交易/跑腿/审核/运营）：与社交通知分开，返回平台事实的标题/正文/route。
 * category 只接受 TRADE/SYSTEM/VERIFICATION/REMINDER。
 */
export function listPlatformNotifications(query: {
  cursor?: string
  limit?: number
  unreadOnly?: boolean
  category?: string
} = {}): Promise<CursorPage<Notification>> {
  return apiClient.page<Notification>(CONTENT_PATHS.platformNotifications, query as QueryParams)
}

/**
 * 用户可读的微信订阅消息模板（GET /notification-subscriptions，M2-2）。
 * 只返回"订阅渠道已启用且有模板 ID"的 kind；未配置的不出现，客户端据此静默跳过授权窗。
 */
export function listNotificationSubscriptions(options?: RequestOptions): Promise<Schemas['NotificationSubscribeConfigResponse']> {
  return apiClient.get<Schemas['NotificationSubscribeConfigResponse']>(
    CONTENT_PATHS.notificationSubscriptions, undefined, options)
}

export function markPlatformNotificationRead(notificationId: string, options?: RequestOptions): Promise<Notification> {
  return apiClient.put<Notification>(CONTENT_PATHS.platformNotificationRead(notificationId), undefined, options)
}

export function markAllPlatformNotificationsRead(options?: RequestOptions, category?: string): Promise<Schemas['NotificationReadAllReceipt']> {
  return apiClient.put<Schemas['NotificationReadAllReceipt']>(
    CONTENT_PATHS.platformNotificationReadAll, undefined, options, category ? { category } : undefined)
}

// ---------- 互动明细（作者可见"谁表态过"） ----------

export type ReactionActor = Schemas['ReactionActor']

/**
 * 目标的表态人游标分页：仅作者可读（非作者 403），撤回即刻出流。
 * kind 缺省 = 不分档全量；handle 为注销/缺失时的 null，页面按"已注销"渲染。
 */
export function listReactionActors(
  targetType: 'CONTENT' | 'COMMENT',
  targetId: string,
  query: { kind?: string; cursor?: string; limit?: number } = {},
  options?: RequestOptions,
): Promise<Schemas['ReactionActorPage']> {
  return apiClient.page<ReactionActor>(
    CONTENT_PATHS.reactionActors(targetType, targetId),
    query as QueryParams,
    options,
  )
}

/**
 * 论坛设置 client 键（B7-2）：表态档位等展示参数。
 * values 键值混合类型（integer/string），消费方按键自行解释；拉取失败由调用方降级。
 */
export function getForumSettingsClient(options?: RequestOptions): Promise<Schemas['ForumSettingsClient']> {
  return apiClient.get<Schemas['ForumSettingsClient']>(CONTENT_PATHS.forumSettingsClient, undefined, options)
}

// ---------- 通知退订偏好（论坛 B9） ----------

/** 读当前账号退订集合：空数组 = 全部接收；REPORT/DIRECT_MESSAGE/SYSTEM 不在值域（服务端判定）。 */
export function getNotificationPreferences(options?: RequestOptions): Promise<Schemas['NotificationPreference']> {
  return apiClient.get<Schemas['NotificationPreference']>(CONTENT_PATHS.notificationPreferences, undefined, options)
}

/** 全量替换退订集合：客户端提交完整集合（服务端不做单字段合并），返回保存后的固定顺序投影。 */
export function updateNotificationPreferences(
  body: Schemas['NotificationPreferenceUpdateRequest'],
  options?: RequestOptions,
): Promise<Schemas['NotificationPreference']> {
  return apiClient.put<Schemas['NotificationPreference']>(CONTENT_PATHS.notificationPreferences, body, options)
}

// ---------- 用户侧通知设置页（总开关 + 免打扰时段） ----------

/** 读当前账号通知设置：未配置返回全开 + "00:00"。 */
export function getUserNotificationSettings(
  options?: RequestOptions,
): Promise<Schemas['UserNotificationSettings']> {
  return apiClient.get<Schemas['UserNotificationSettings']>(
    CONTENT_PATHS.userNotificationSettings, undefined, options)
}

/** 全量保存通知设置；quietStart/quietEnd 为 "HH:mm"，二者相同表示关闭，单边 "00:00" 为午夜。 */
export function updateUserNotificationSettings(
  body: Schemas['UserNotificationSettingsUpdateRequest'],
  options?: RequestOptions,
): Promise<Schemas['UserNotificationSettings']> {
  return apiClient.put<Schemas['UserNotificationSettings']>(
    CONTENT_PATHS.userNotificationSettings, body, options)
}

export function createMedia(body: Schemas['MediaCreateRequest'], options?: RequestOptions): Promise<Schemas['Media']> {
  return apiClient.post<Schemas['Media']>(CONTENT_PATHS.media, body, { longRunning: true, ...options })
}

export function getMyMediaStatus(mediaId: string): Promise<Schemas['MediaStatus']> {
  return apiClient.get(CONTENT_PATHS.mediaStatus(mediaId), undefined, { skipCache: true })
}

export function completeMediaUpload(mediaId: string, options?: RequestOptions): Promise<Schemas['Media']> {
  return apiClient.post<Schemas['Media']>(CONTENT_PATHS.mediaComplete(mediaId), undefined, { longRunning: true, ...options })
}

/**
 * H5 同源代理上传：把字节 POST 到 /api/v2/media/{id}/bytes，由服务端代写对象存储。
 * 用于浏览器直传被页面 CSP（connect-src 'self'）拦截的场景；写入后仍须 completeMediaUpload 复核。
 */
export function uploadMediaBytes(
  mediaId: string,
  bytes: ArrayBuffer,
  mimeType: string,
  options?: RequestOptions,
): Promise<Schemas['Media']> {
  return apiClient.postBytes<Schemas['Media']>(CONTENT_PATHS.mediaBytes(mediaId), bytes, {
    longRunning: true,
    headers: { 'Content-Type': mimeType },
    ...options,
  })
}

function mediaMetadata(mediaId: string, options: RequestOptions) {
  return apiClient.get<Schemas['MediaDownloadUrl']>(CONTENT_PATHS.mediaDownloadUrl(mediaId), undefined, options)
}

export async function getMediaDownloadUrl(mediaId: string, options?: RequestOptions): Promise<Schemas['MediaDownloadUrl']> {
  const scope = mediaRequestScope(options)
  try {
    const entry = await mediaMetadata(mediaId, { ...options, assertCurrent: scope.assertCurrent })
    return { ...entry, ...await resolveMediaImage(mediaId, entry, scope, mediaMetadata) }
  } catch (error) {
    if (error instanceof V2ApiError && [403, 404].includes(error.httpStatus)) releaseMediaImage(mediaId, scope.session)
    throw error
  }
}

/**
 * 批量换取短时效签名下载地址（契约 POST /api/v2/media/download-urls，论坛审查 2026-10-12 P2-7）。
 *
 * 信息流首屏原来逐个调 {@link getMediaDownloadUrl}，会打出与媒体数相等的请求数（首图取链风暴）。
 * 本函数一次换多个，把首屏请求数压到 1（加内容本身那次）。
 *
 * **部分失败不拖垮整批**：单条校验不通过的媒体出现在 `rejected`（带 errorCode），
 * 调用方对缺失项显示占位即可，不要因为一张坏图让整批作废重试。
 *
 * 单条端点保留不废弃——只需要一个媒体时仍然走它。
 */
export async function getMediaDownloadUrls(
  mediaIds: readonly string[],
  options?: RequestOptions & { onImage?: (id: string, url: string) => void },
): Promise<Schemas['MediaDownloadUrlBatch']> {
  const scope = mediaRequestScope(options)
  const batch = await apiClient.post<Schemas['MediaDownloadUrlBatch']>(
    CONTENT_PATHS.mediaDownloadUrls(),
    { mediaIds: [...mediaIds] },
    { ...options, assertCurrent: scope.assertCurrent },
  )
  const urls: typeof batch.urls = {}
  const rejected = [...batch.rejected]
  for (const item of rejected) releaseMediaImage(item.mediaId, scope.session)
  const results = await mapWithConcurrency([...new Set(mediaIds)], 4, async id => {
    if (!batch.urls[id]) return
    try {
      urls[id] = await resolveMediaImage(id, batch.urls[id], scope, mediaMetadata)
      scope.assertCurrent()
      options?.onImage?.(id, urls[id].url)
    }
    catch (error) {
      if (!(error instanceof V2ApiError) || error.httpStatus >= 500 || error.httpStatus === 401) throw error
      releaseMediaImage(id, scope.session)
      rejected.push({ mediaId: id, errorCode: error.code as Schemas['ErrorCode'] })
    }
  })
  for (const result of results) if (result.status === 'rejected') throw result.reason
  scope.assertCurrent()
  return { urls, rejected }
}

// ---------- 内容治理申诉（W2-I-P1-002 收口） ----------

export type Appeal = Schemas['Appeal']

/**
 * 提交内容/评论治理申诉（POST /api/v2/appeals）：作者对被治理目标（内容 HIDDEN/折叠、
 * 评论举报折叠）提交申诉。同目标已有 OPEN 申诉时幂等返回既有行（created=false）。
 * 写操作不静默重试；弱网失败由用户显式重试（同键重放返回首次结果）。
 */
export function createAppeal(body: Schemas['AppealCreateRequest'], options?: RequestOptions): Promise<Appeal> {
  return apiClient.post<Appeal>('/api/v2/appeals', body, { skipRetry: true, ...options })
}

/** 我的申诉列表（GET /api/v2/appeals/mine）：含状态与裁决结论，游标分页。 */
export function listMyAppeals(query: { cursor?: string; limit?: number } = {},
                              options?: RequestOptions): Promise<CursorPage<Appeal>> {
  return apiClient.page<Appeal>('/api/v2/appeals/mine', query as QueryParams, options)
}
