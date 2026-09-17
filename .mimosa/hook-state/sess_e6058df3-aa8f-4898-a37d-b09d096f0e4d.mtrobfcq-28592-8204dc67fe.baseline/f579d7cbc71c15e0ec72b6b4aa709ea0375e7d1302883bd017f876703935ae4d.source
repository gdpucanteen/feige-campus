/** AI API (AIController - 5端点) + RAG API (RagController - 7端点) */
import { request, BASE_URL } from './core'

export const aiApi = {
  getToken: () => request<{ balance: number; expiresAt?: string }>({ url: '/v1/ai/token' }),
  rechargeToken: (amount: number, orderNum: string) =>
    request<void>({ url: '/v1/ai/token/recharge', method: 'POST', params: { amount, orderNum } }),
  search: (params: { text: string; schoolId: number; searchWay?: number }) =>
    request<{ list: unknown[]; total: number }>({ url: '/v1/ai/search', params: params as Record<string, string | number | boolean | undefined> }),
  agentInfo: () => request<{ enabled: boolean; name?: string; description?: string }>({ url: '/v1/ai/agent/info' }),
  chatStreamUrl: (message: string) =>
    `${BASE_URL}/v1/ai/chat/stream?message=${encodeURIComponent(message)}`,
}

export const ragApi = {
  uploadKnowledge: (schoolId?: number, startTime?: string, endTime?: string) =>
    request<void>({ url: '/v1/rag/knowledge/upload', method: 'POST', params: { schoolId, startTime, endTime } }),
  cleanupDataset: (schoolId?: number) =>
    request<void>({ url: '/v1/rag/dataset/cleanup', method: 'POST', params: { schoolId } }),
  datasets: (params?: { name?: string; type?: number; schoolId?: number; page?: number; pageSize?: number }) =>
    request<unknown[]>({ url: '/v1/rag/datasets', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  chatStreamUrl: (message: string, schoolId?: number) =>
    `${BASE_URL}/v1/rag/chat/stream?message=${encodeURIComponent(message)}${schoolId ? '&schoolId=' + schoolId : ''}`,
  schoolConfig: (schoolId: number) =>
    request<{ schoolId: number; enabled: boolean; botId?: string }>({ url: '/v1/rag/school-config', params: { schoolId } }),
  uploadDocument: (datasetId: string, documentName: string, content: string) =>
    request<void>({ url: '/v1/rag/document/upload', method: 'POST', params: { datasetId, documentName }, data: content }),
}
