/**
 * V109 协议/政策文档管理（Admin 端）。
 *
 * 契约事实（packages/api-contract/openapi.yaml，2026-10）：
 *  - GET    /api/v2/admin/agreements                 → AgreementListResponse（瘦身行，不含正文）
 *  - GET    /api/v2/admin/agreements/{docKey}         → AgreementDocument（含富文本正文）
 *  - PUT    /api/v2/admin/agreements/{docKey}       → AgreementDocument（线上版改写生成独立草稿）
 *  - POST   /api/v2/admin/agreements/{docKey}/publish → AgreementDocument（发布草稿或下线版）
 *  - POST   /api/v2/admin/agreements/{docKey}/offline→ AgreementDocument（PUBLISHED → OFFLINE）
 *
 * 所有写动作落 operation_audit（AGREEMENT_UPDATE/PUBLISH/OFFLINE），reason 必填。
 * 系统内置键由契约登记；新规则文章的稳定 docKey 由服务端生成。
 */
import { apiClient, generateIdempotencyKey, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']

export type AgreementDocKey = Schemas['AgreementDocKey']
export type AgreementStatus = Schemas['AgreementStatus']
export type AgreementSummary = Schemas['AgreementDocumentSummary']
export type AgreementDocument = Schemas['AgreementDocument']
export type AgreementUpdateRequest = Schemas['AgreementUpdateRequest']
export type AgreementCreateRequest = Schemas['AgreementCreateRequest']
export type AgreementStateChangeRequest = Schemas['AgreementStateChangeRequest']
export type AgreementOfflineRequest = Schemas['AgreementOfflineRequest']
export type AgreementPageReference = Schemas['AgreementPageReference']
export type AgreementRevisionSummary = Schemas['AgreementRevisionSummary']
export type AgreementRevision = Schemas['AgreementRevision']
export type AgreementPublicationSchedule = Schemas['AgreementPublicationSchedule']
export type AgreementScheduleResponse = Schemas['AgreementScheduleResponse']
export type AgreementScheduleRequest = Schemas['AgreementScheduleRequest']
export type AgreementActionKey = Schemas['AgreementActionKey']
export type AgreementActionPolicy = Schemas['AgreementActionPolicy']
export type AgreementActionPolicyUpdateRequest = Schemas['AgreementActionPolicyUpdateRequest']

export const AGREEMENT_PATHS = {
  list: '/api/v2/admin/agreements',
  create: '/api/v2/admin/agreements',
  publicList: '/api/v2/agreements',
  detail: (docKey: AgreementDocKey) => `/api/v2/admin/agreements/${docKey}`,
  publish: (docKey: AgreementDocKey) => `/api/v2/admin/agreements/${docKey}/publish`,
  offline: (docKey: AgreementDocKey) => `/api/v2/admin/agreements/${docKey}/offline`,
  pageReferences: '/api/v2/admin/pages/agreement-references',
  schedule: (docKey: AgreementDocKey) => `/api/v2/admin/agreements/${docKey}/schedule`,
  cancelSchedule: (docKey: AgreementDocKey, scheduleId: string) =>
    `/api/v2/admin/agreements/${docKey}/schedule/${encodeURIComponent(scheduleId)}/cancel`,
  revisions: (docKey: AgreementDocKey) => `/api/v2/admin/agreements/${docKey}/revisions`,
  revision: (docKey: AgreementDocKey, revisionId: string) =>
    `/api/v2/admin/agreements/${docKey}/revisions/${encodeURIComponent(revisionId)}`,
  actionPolicy: (actionKey: AgreementActionKey) =>
    `/api/v2/admin/agreements/actions/${encodeURIComponent(actionKey)}`,
} as const

export function listAgreementPageReferences(docKey: AgreementDocKey, cursor?: string): Promise<Schemas['AgreementPageReferenceList']> {
  return apiClient.get<Schemas['AgreementPageReferenceList']>(AGREEMENT_PATHS.pageReferences,
    { docKey, ...(cursor ? { cursor } : {}) }, { skipCache: true })
}

export function getAgreementActionPolicy(actionKey: AgreementActionKey,
  options?: RequestOptions): Promise<AgreementActionPolicy> {
  return apiClient.get<AgreementActionPolicy>(AGREEMENT_PATHS.actionPolicy(actionKey), undefined, options)
}

export function updateAgreementActionPolicy(actionKey: AgreementActionKey,
  body: AgreementActionPolicyUpdateRequest, options?: RequestOptions): Promise<AgreementActionPolicy> {
  return apiClient.put<AgreementActionPolicy>(AGREEMENT_PATHS.actionPolicy(actionKey), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 创建规则文章草稿；稳定 docKey 由服务端生成，客户端不能自选。 */
export function createAgreement(body: AgreementCreateRequest, options?: RequestOptions): Promise<AgreementDocument> {
  return apiClient.post<AgreementDocument>(
    AGREEMENT_PATHS.create,
    body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options },
  )
}

/** 已发布协议目录，供装修入口选择公开可读的文档。 */
export function listPublishedAgreements(cursor?: string, options?: RequestOptions): Promise<Schemas['PublicAgreementListResponse']> {
  return apiClient.get<Schemas['PublicAgreementListResponse']>(AGREEMENT_PATHS.publicList,
    cursor ? { cursor, limit: 100 } : { limit: 100 }, options)
}

/** 低代码选择器需要完整文档选项；按服务端游标逐页拉取，不依赖一次性无界响应。 */

/** 协议文档列表（瘦身行，不含正文）。 */
export function listAgreements(cursor?: string, options?: RequestOptions): Promise<Schemas['AgreementListResponse']> {
  return apiClient.get<Schemas['AgreementListResponse']>(AGREEMENT_PATHS.list,
    cursor ? { cursor, limit: 50 } : { limit: 50 }, options)
}

/** 协议文档详情（含富文本正文）。 */
export function getAgreement(docKey: AgreementDocKey, options?: RequestOptions): Promise<AgreementDocument> {
  return apiClient.get<AgreementDocument>(AGREEMENT_PATHS.detail(docKey), undefined, options)
}

export function listAgreementRevisions(docKey: AgreementDocKey, cursor?: string, options?: RequestOptions): Promise<Schemas['AgreementRevisionListResponse']> {
  return apiClient.get<Schemas['AgreementRevisionListResponse']>(AGREEMENT_PATHS.revisions(docKey),
    cursor ? { cursor } : undefined, options)
}

export function getAgreementRevision(docKey: AgreementDocKey, revisionId: string, options?: RequestOptions): Promise<AgreementRevision> {
  return apiClient.get<AgreementRevision>(AGREEMENT_PATHS.revision(docKey, revisionId), undefined, options)
}

/**
 * 改写协议文档（title/content/version/reason）。
 * 编辑 PUBLISHED 行时保存为下一版草稿，公开阅读继续返回线上版本。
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
  body: AgreementOfflineRequest,
  options?: RequestOptions,
): Promise<AgreementDocument> {
  return apiClient.post<AgreementDocument>(
    AGREEMENT_PATHS.offline(docKey),
    body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options },
  )
}

export function getAgreementSchedule(docKey: AgreementDocKey, options?: RequestOptions): Promise<AgreementScheduleResponse> {
  return apiClient.get<AgreementScheduleResponse>(AGREEMENT_PATHS.schedule(docKey), undefined, options)
}

export function scheduleAgreement(docKey: AgreementDocKey, body: AgreementScheduleRequest,
  options?: RequestOptions): Promise<AgreementScheduleResponse> {
  return apiClient.post<AgreementScheduleResponse>(AGREEMENT_PATHS.schedule(docKey), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function cancelAgreementSchedule(docKey: AgreementDocKey, scheduleId: string,
  body: Schemas['AgreementScheduleCancelRequest'], options?: RequestOptions): Promise<AgreementScheduleResponse> {
  return apiClient.post<AgreementScheduleResponse>(AGREEMENT_PATHS.cancelSchedule(docKey, scheduleId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}
