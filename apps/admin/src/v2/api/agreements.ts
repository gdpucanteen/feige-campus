/**
 * V109 协议/政策文档管理（Admin 端）。
 *
 * 契约事实（packages/api-contract/openapi.yaml，2026-10）：
 *  - GET    /api/v2/admin/agreements                 → AgreementListResponse（瘦身行，不含正文）
 *  - GET    /api/v2/admin/agreements/{docKey}         → AgreementDocument（含富文本正文）
 *  - PUT    /api/v2/admin/agreements/{docKey}       → AgreementDocument（仅 DRAFT/OFFLINE；PUBLISHED 409）
 *  - POST   /api/v2/admin/agreements/{docKey}/publish → AgreementDocument（DRAFT/OFFLINE → PUBLISHED）
 *  - POST   /api/v2/admin/agreements/{docKey}/offline→ AgreementDocument（PUBLISHED → OFFLINE）
 *
 * 所有写动作落 operation_audit（AGREEMENT_UPDATE/PUBLISH/OFFLINE），reason 必填。
 * docKey 取值域来自契约 AgreementDocKey 枚举，页面不许自编。
 */
import { apiClient, generateIdempotencyKey, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']

export type AgreementDocKey = Schemas['AgreementDocKey']
export type AgreementStatus = Schemas['AgreementStatus']
export type AgreementSummary = Schemas['AgreementDocumentSummary']
export type AgreementDocument = Schemas['AgreementDocument']
export type AgreementUpdateRequest = Schemas['AgreementUpdateRequest']
export type AgreementStateChangeRequest = Schemas['AgreementStateChangeRequest']

export const AGREEMENT_PATHS = {
  list: '/api/v2/admin/agreements',
  detail: (docKey: AgreementDocKey) => `/api/v2/admin/agreements/${docKey}`,
  publish: (docKey: AgreementDocKey) => `/api/v2/admin/agreements/${docKey}/publish`,
  offline: (docKey: AgreementDocKey) => `/api/v2/admin/agreements/${docKey}/offline`,
} as const

/** 协议文档列表（瘦身行，不含正文）。 */
export function listAgreements(options?: RequestOptions): Promise<Schemas['AgreementListResponse']> {
  return apiClient.get<Schemas['AgreementListResponse']>(AGREEMENT_PATHS.list, undefined, options)
}

/** 协议文档详情（含富文本正文）。 */
export function getAgreement(docKey: AgreementDocKey, options?: RequestOptions): Promise<AgreementDocument> {
  return apiClient.get<AgreementDocument>(AGREEMENT_PATHS.detail(docKey), undefined, options)
}

/**
 * 改写协议文档（title/content/version/reason）。
 * 仅 DRAFT/OFFLINE 态允许；PUBLISHED 行 409（先 offline 再 update）。
 */
export function updateAgreement(
  docKey: AgreementDocKey,
  body: AgreementUpdateRequest,
  options?: RequestOptions,
): Promise<AgreementDocument> {
  return apiClient.put<AgreementDocument>(
    AGREEMENT_PATHS.detail(docKey),
    body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options },
  )
}

/** 发布（DRAFT/OFFLINE → PUBLISHED）；C 端公开读接口立即可见。 */
export function publishAgreement(
  docKey: AgreementDocKey,
  body: AgreementStateChangeRequest,
  options?: RequestOptions,
): Promise<AgreementDocument> {
  return apiClient.post<AgreementDocument>(
    AGREEMENT_PATHS.publish(docKey),
    body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options },
  )
}

/** 下线（PUBLISHED → OFFLINE）；C 端立即 404。OFFLINE 后可再次 publish 回线上。 */
export function offlineAgreement(
  docKey: AgreementDocKey,
  body: AgreementStateChangeRequest,
  options?: RequestOptions,
): Promise<AgreementDocument> {
  return apiClient.post<AgreementDocument>(
    AGREEMENT_PATHS.offline(docKey),
    body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options },
  )
}
