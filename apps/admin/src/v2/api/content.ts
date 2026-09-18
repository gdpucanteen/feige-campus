/**
 * V2 内容与社交接口（Admin 端读取/治理入口）。
 * 类型全部来自生成的 OpenAPI schema；列表统一走 `apiClient.page/collectPages` 游标封装。
 */
import { apiClient, type CursorPage, type QueryParams, type RequestOptions } from './client'
import type { components } from '../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
export type Content = Schemas['Content']
export type Comment = Schemas['Comment']
export type ContentListResponse = Schemas['ContentListResponse']
export type CommentListResponse = Schemas['CommentListResponse']

export const CONTENT_PATHS = {
  collection: '/api/v2/contents',
  item: (id: string) => `/api/v2/contents/${id}`,
  repost: (id: string) => `/api/v2/contents/${id}/repost`,
  reports: (id: string) => `/api/v2/contents/${id}/reports`,
  comments: (id: string) => `/api/v2/contents/${id}/comments`,
  replies: (id: string) => `/api/v2/comments/${id}/replies`,
  feed: '/api/v2/feed',
  userContents: (id: string) => `/api/v2/users/${id}/contents`,
  searchContents: '/api/v2/search/contents',
  reactions: '/api/v2/reactions',
  reaction: (id: string) => `/api/v2/reactions/${id}`,
  favoriteFolders: '/api/v2/favorites/folders',
  favoriteItems: (id: string) => `/api/v2/favorites/folders/${id}/items`,
  follows: '/api/v2/follows',
  dmConversations: '/api/v2/dm/conversations',
  dmMessages: (id: string) => `/api/v2/dm/conversations/${id}/messages`,
  dmRecall: (id: string) => `/api/v2/dm/messages/${id}/recall`,
  dmRead: (id: string) => `/api/v2/dm/messages/${id}/read`,
  notifications: '/api/v2/notifications',
  notificationRead: (id: string) => `/api/v2/notifications/${id}/read`,
  profilePrivacy: '/api/v2/profile-privacy',
} as const

// ---------- 内容 ----------

export function listContents(query: { cursor?: string; limit?: number; boardId?: string; authorId?: string; kind?: string } = {}): Promise<CursorPage<Content>> {
  return apiClient.page<Content>(CONTENT_PATHS.collection, query as QueryParams)
}

export function getContent(id: string, options?: RequestOptions): Promise<Content> {
  return apiClient.get<Content>(CONTENT_PATHS.item(id), undefined, options)
}

export function createContent(body: Schemas['ContentCreateRequest'], options?: RequestOptions): Promise<Content> {
  return apiClient.post<Content>(CONTENT_PATHS.collection, body, options)
}

export function updateContent(id: string, body: Schemas['ContentUpdateRequest'], options?: RequestOptions): Promise<Content> {
  return apiClient.patch<Content>(CONTENT_PATHS.item(id), body, options)
}

export function deleteContent(id: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(CONTENT_PATHS.item(id), options)
}

export function repostContent(id: string, body: Schemas['ContentRepostRequest'], options?: RequestOptions): Promise<Content> {
  return apiClient.post<Content>(CONTENT_PATHS.repost(id), body, options)
}

export function reportContent(id: string, body: Schemas['ReportCreateRequest'], options?: RequestOptions): Promise<Schemas['ReportReceipt']> {
  return apiClient.post<Schemas['ReportReceipt']>(CONTENT_PATHS.reports(id), body, options)
}

export function listFeed(query: { cursor?: string; limit?: number; tab?: 'RECOMMEND' | 'FOLLOWING' | 'SCHOOL' } = {}): Promise<CursorPage<Content>> {
  return apiClient.page<Content>(CONTENT_PATHS.feed, query as QueryParams)
}

export function listUserContents(userId: string, query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Content>> {
  return apiClient.page<Content>(CONTENT_PATHS.userContents(userId), query)
}

export function searchContents(query: { q: string; cursor?: string; limit?: number; kind?: string }): Promise<CursorPage<Content>> {
  return apiClient.page<Content>(CONTENT_PATHS.searchContents, query as QueryParams)
}

// ---------- 评论 ----------

export function listComments(contentId: string, query: { cursor?: string; limit?: number; sort?: 'HOTTEST' | 'NEWEST' } = {}): Promise<CursorPage<Comment>> {
  return apiClient.page<Comment>(CONTENT_PATHS.comments(contentId), query as QueryParams)
}

export function createComment(contentId: string, body: Schemas['CommentCreateRequest'], options?: RequestOptions): Promise<Comment> {
  return apiClient.post<Comment>(CONTENT_PATHS.comments(contentId), body, options)
}

export function replyToComment(commentId: string, body: Schemas['CommentReplyRequest'], options?: RequestOptions): Promise<Comment> {
  return apiClient.post<Comment>(CONTENT_PATHS.replies(commentId), body, options)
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

export function addFavoriteItem(folderId: string, body: Schemas['FavoriteItemCreateRequest'], options?: RequestOptions): Promise<Schemas['FavoriteItem']> {
  return apiClient.post<Schemas['FavoriteItem']>(CONTENT_PATHS.favoriteItems(folderId), body, options)
}

export function listFollows(query: { cursor?: string; limit?: number; relation?: 'FOLLOWING' | 'FOLLOWERS'; userId?: string } = {}): Promise<CursorPage<Schemas['Follow']>> {
  return apiClient.page<Schemas['Follow']>(CONTENT_PATHS.follows, query as QueryParams)
}

export function setFollow(body: Schemas['FollowRequest'], options?: RequestOptions): Promise<Schemas['FollowState']> {
  return apiClient.post<Schemas['FollowState']>(CONTENT_PATHS.follows, body, options)
}

// ---------- 私聊 / 通知 / 隐私 ----------

export function listDmConversations(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Schemas['DmConversation']>> {
  return apiClient.page<Schemas['DmConversation']>(CONTENT_PATHS.dmConversations, query)
}

export function createDmConversation(body: Schemas['DmConversationCreateRequest'], options?: RequestOptions): Promise<Schemas['DmConversation']> {
  return apiClient.post<Schemas['DmConversation']>(CONTENT_PATHS.dmConversations, body, options)
}

export function listDmMessages(conversationId: string, query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Schemas['DmMessage']>> {
  return apiClient.page<Schemas['DmMessage']>(CONTENT_PATHS.dmMessages(conversationId), query)
}

export function sendDmMessage(conversationId: string, body: Schemas['DmMessageSendRequest'], options?: RequestOptions): Promise<Schemas['DmMessage']> {
  // 弱网重发必须复用同一幂等键，否则会出现第二条消息事实
  return apiClient.post<Schemas['DmMessage']>(CONTENT_PATHS.dmMessages(conversationId), body, options)
}

export function recallDmMessage(messageId: string, options?: RequestOptions): Promise<Schemas['DmMessage']> {
  return apiClient.post<Schemas['DmMessage']>(CONTENT_PATHS.dmRecall(messageId), undefined, options)
}

export function markDmMessageRead(messageId: string, options?: RequestOptions): Promise<Schemas['DmReadReceipt']> {
  return apiClient.put<Schemas['DmReadReceipt']>(CONTENT_PATHS.dmRead(messageId), undefined, options)
}

export function listNotifications(query: { cursor?: string; limit?: number; unreadOnly?: boolean; category?: string } = {}): Promise<CursorPage<Schemas['Notification']>> {
  return apiClient.page<Schemas['Notification']>(CONTENT_PATHS.notifications, query as QueryParams)
}

export function markNotificationRead(notificationId: string, options?: RequestOptions): Promise<Schemas['Notification']> {
  return apiClient.put<Schemas['Notification']>(CONTENT_PATHS.notificationRead(notificationId), undefined, options)
}

export function getProfilePrivacy(options?: RequestOptions): Promise<Schemas['ProfilePrivacy']> {
  return apiClient.get<Schemas['ProfilePrivacy']>(CONTENT_PATHS.profilePrivacy, undefined, options)
}

export function updateProfilePrivacy(body: Schemas['ProfilePrivacyUpdateRequest'], options?: RequestOptions): Promise<Schemas['ProfilePrivacy']> {
  return apiClient.put<Schemas['ProfilePrivacy']>(CONTENT_PATHS.profilePrivacy, body, options)
}
