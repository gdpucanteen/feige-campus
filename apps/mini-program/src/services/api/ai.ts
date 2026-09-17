/** AI API (AIController - 5端点) + RAG API (RagController - 7端点) */
import { request, BASE_URL, type PageResult } from './core'

export const aiApi = {
  getToken: () => request<{ balance: number; expiresAt?: string }>({ url: '/v1/ai/token' }),
  search: (params: { text: string; schoolId: number; searchWay?: number }) =>
    request<{ list: unknown[]; total: number }>({ url: '/v1/ai/search', params: params as Record<string, string | number | boolean | undefined> }),
  chatStreamUrl: (message: string) =>
    `${BASE_URL}/v1/ai/chat/stream?message=${encodeURIComponent(message)}`,
  /** P2-6: 帖子AI摘要（消耗1积分；available=false 表示AI不可用） */
  summary: (contentId: string) =>
    request<{ summary: string; available: boolean }>({ url: '/v1/ai/summary', params: { contentId } }),
  /** P2-9.8: 二手闲置出售文案生成（消耗1积分） */
  secondhandCopy: (itemName: string, condition?: string, notes?: string) =>
    request<{ copy: string; available: boolean }>({ url: '/v1/ai/secondhand-copy', params: { itemName, condition, notes } }),
}

export const ragApi = {
  chatStreamUrl: (message: string, schoolId?: number) =>
    `${BASE_URL}/v1/rag/chat/stream?message=${encodeURIComponent(message)}${schoolId ? '&schoolId=' + schoolId : ''}`,
}

// ==================== AI 会话持久化 + 多轮上下文（P0-1/P0-2） ====================
// 后端契约: AIController 会话接口（V35: bbs_ai_chat_session / bbs_ai_chat_message）
// - 归属控制: 所有接口按 JWT userId 过滤，越权访问他人会话返回 403
// - chatStreamUrl 携带 sessionId 时: 服务端读最近 10 条历史组装上下文，
//   流式完成后异步落库 user/assistant 两条消息

/** AI 会话（列表项） */
export interface AIChatSessionItem {
  id: string
  userId: string
  title: string
  schoolId?: number
  createTime?: string
  updateTime?: string
}

/** AI 会话消息（服务端持久化形态, role: user/assistant） */
export interface AIChatMessageItem {
  id: string
  sessionId: string
  role: 'user' | 'assistant' | string
  content: string
  tokens?: number
  createTime?: string
}

export const aiChatApi = {
  /** 分页会话列表（按最近活跃倒序，仅本人） */
  listSessions: (page = 1, pageSize = 20) =>
    request<PageResult<AIChatSessionItem> & { records?: AIChatSessionItem[] }>({
      url: '/v1/ai/chat/sessions',
      params: { page, pageSize },
    }),
  /** 新建会话（title 可选，默认"新对话"） */
  createSession: (title?: string) =>
    request<AIChatSessionItem>({
      url: '/v1/ai/chat/sessions',
      method: 'POST',
      data: title ? { title } : {},
    }),
  /** 会话消息列表（时间正序） */
  listMessages: (sessionId: string) =>
    request<AIChatMessageItem[]>({ url: `/v1/ai/chat/sessions/${sessionId}/messages` }),
  /** 删除会话（软删，仅本人） */
  deleteSession: (sessionId: string) =>
    request<{ deleted: boolean }>({ url: `/v1/ai/chat/sessions/${sessionId}`, method: 'DELETE' }),
  /**
   * SSE 流式聊天 URL（与旧 chatStreamUrl 兼容；带 sessionId 时启用多轮上下文+持久化）
   */
  chatStreamUrl: (message: string, sessionId?: string) =>
    `${BASE_URL}/v1/ai/chat/stream?message=${encodeURIComponent(message)}${sessionId ? `&sessionId=${encodeURIComponent(sessionId)}` : ''}`,
}
