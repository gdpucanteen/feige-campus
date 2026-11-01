import type { components } from '@api-schema'
import { apiClient, type RequestOptions } from './client'

/**
 * 平台客服联系方式（V137）：帮助页「微信客服」入口读这份 GLOBAL 单行配置。
 *
 * 匿名可达（V2GatewayProperties 公开集），但端上不依赖匿名性——帮助页本身在登录前后
 * 都可达。serviceQrMediaId/announcement 均可空：**任一失败或字段缺席都视为未配置**，
 * 入口 fail-closed 隐藏，绝不渲染空弹层。媒体以 UUID 引用，展示前经
 * getMediaDownloadUrls（POST /api/v2/media/download-urls）换短时效签名 URL。
 */
const CONTACT_SUPPORT_PATH = '/api/v2/contact-support'

export type ContactSupportView = components['schemas']['ContactSupportView']

export function getContactSupport(options?: RequestOptions): Promise<ContactSupportView> {
  return apiClient.get<ContactSupportView>(CONTACT_SUPPORT_PATH, undefined, options)
}
