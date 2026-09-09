/** AI API (AIController - 5端点) + RAG API (RagController - 7端点) */
import { request, BASE_URL } from './core'

export const aiApi = {
  getToken: () => request<{ balance: number; expiresAt?: string }>({ url: '/v1/ai/token' }),
  search: (params: { text: string; schoolId: number; searchWay?: number }) =>
    request<{ list: unknown[]; total: number }>({ url: '/v1/ai/search', params: params as Record<string, string | number | boolean | undefined> }),
  chatStreamUrl: (message: string) =>
    `${BASE_URL}/v1/ai/chat/stream?message=${encodeURIComponent(message)}`,
}

export const ragApi = {
  chatStreamUrl: (message: string, schoolId?: number) =>
    `${BASE_URL}/v1/rag/chat/stream?message=${encodeURIComponent(message)}${schoolId ? '&schoolId=' + schoolId : ''}`,
}
