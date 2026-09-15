/** Collect Folder API (CollectFolderController - 7端点) */
import { request, type PageResult } from './core'

export interface CollectFolderRow {
  id: string
  name: string
  count: number
  createTime?: string
}

export const collectFolderApi = {
  list: () => request<CollectFolderRow[]>({ url: '/v1/collect-folder/list' }),
  create: (name: string) =>
    request<CollectFolderRow>({ url: '/v1/collect-folder/create', method: 'POST', params: { name } }),
  rename: (folderId: string, name: string) =>
    request<void>({ url: `/v1/collect-folder/${folderId}/name`, method: 'PUT', params: { name } }),
  delete: (folderId: string) =>
    request<void>({ url: `/v1/collect-folder/${folderId}`, method: 'DELETE' }),
  addItem: (folderId: string, contentId: string) =>
    request<void>({ url: `/v1/collect-folder/${folderId}/add`, method: 'POST', params: { contentId } }),
  removeItem: (folderId: string, contentId: string) =>
    request<void>({ url: `/v1/collect-folder/${folderId}/remove`, method: 'POST', params: { contentId } }),
  contents: (folderId: string, page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: `/v1/collect-folder/${folderId}/contents`, params: { page, pageSize } }),
}
