import type { components } from '@api-schema'
import { apiClient, type RequestOptions } from './client'

/**
 * 原生页皮肤目录（V160）：pageKey → 页面级 CSS 令牌覆盖。
 * 与底栏配置同属"保存即生效"的运营配置，不经过页面发布单。
 */
const PAGE_SKINS_PATH = '/api/v2/page-skins'

export function getPageSkins(
  options?: RequestOptions,
): Promise<components['schemas']['PageSkinCatalog']> {
  return apiClient.get<components['schemas']['PageSkinCatalog']>(PAGE_SKINS_PATH, undefined, options)
}
