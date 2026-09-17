/** Page Builder API (PageBuilderController - 6端点) */
import { request } from './core'

export const pageBuilderApi = {
  getPublished: (pageKey: string) =>
    request<{ schema: string; pageName: string }>({ url: `/v1/page-builder/published/${pageKey}` }),
}
