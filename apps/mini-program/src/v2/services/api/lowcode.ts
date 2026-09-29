/**
 * 低代码运行时 API（V2）——页面渲染运行时按 pageKey 拉取当前 PUBLISHED 版本。
 *
 * 契约：GET /api/v2/lowcode/pages/{pageKey}/runtime（lowcodeRuntimePage）。
 * 缓存与降级语义在 ../lowcode/runtime/runtime-page-store（§7.4：最近一次已验证
 * 有效版本 → 安全兜底）；本文件只做传输。
 */
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { apiClient, type RequestOptions } from './client'

type LowcodeRuntimePage = components['schemas']['LowcodeRuntimePage']

/** 拉取低代码页面当前线上发布版本（404 = 没有已发布版本，调用方走兜底）。 */
export function fetchLowcodeRuntimePage(pageKey: string, options?: RequestOptions): Promise<LowcodeRuntimePage> {
  return apiClient.get<LowcodeRuntimePage>(
    `/api/v2/lowcode/pages/${encodeURIComponent(pageKey)}/runtime`,
    undefined,
    options,
  )
}
