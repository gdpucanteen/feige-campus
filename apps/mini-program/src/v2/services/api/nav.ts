import type { components } from '@api-schema'
import { apiClient, type RequestOptions } from './client'

/**
 * 底部导航配置的 client 端（V107）：启动拉取全局底栏（items≤5 + 全局样式），
 * 由 shared/nav-config 解析、换签（media:<uuid> → 短时效 URL）后写 storage 供两端渲染。
 */
const NAV_CONFIG_PATH = '/api/v2/nav-config'

export function getNavConfig(options?: RequestOptions): Promise<components['schemas']['NavConfigClient']> {
  return apiClient.get<components['schemas']['NavConfigClient']>(NAV_CONFIG_PATH, undefined, options)
}
