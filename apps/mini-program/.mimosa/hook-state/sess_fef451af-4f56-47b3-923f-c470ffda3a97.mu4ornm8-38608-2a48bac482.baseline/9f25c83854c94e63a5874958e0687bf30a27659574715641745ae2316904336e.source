/**
 * V40: 跑腿取送凭证 — 身份与可操作性纯函数
 *
 * 与后端 ErrandOrderServiceImpl.uploadEvidence 的校验链保持一致：
 * - 凭证可见性: 仅订单双方（发布者/骑手）；后端对其他查看者已脱敏置空 URL
 * - 上传资格: 仅本单骑手 + 状态 ACCEPTED(2)/FINISHED(5)（送达凭证 confirmFinish 前后均可补传）
 * 纯函数抽出便于单测（对齐本页 timeline.ts / errand-list filters.ts 模式）。
 */

/** 查看者在订单中的角色 */
export type ErrandEvidenceRole = 'publisher' | 'rider' | 'guest'

interface ErrandEvidenceOrderLike {
  publisherId?: string | null
  applicantId?: string | null
}

/** 按用户ID与订单双方ID推断角色（后端身份校验仍是权威，此处仅收敛 UI 入口） */
export const resolveEvidenceRole = (
  userId?: string | null,
  order?: ErrandEvidenceOrderLike | null,
): ErrandEvidenceRole => {
  if (!userId || !order) return 'guest'
  if (order.publisherId && userId === order.publisherId) return 'publisher'
  if (order.applicantId && userId === order.applicantId) return 'rider'
  return 'guest'
}

/** 凭证可见性 — 仅订单双方（对齐后端 maskSensitiveFields 脱敏策略） */
export const canSeeEvidence = (role: ErrandEvidenceRole): boolean =>
  role === 'publisher' || role === 'rider'

/**
 * 上传资格 — 仅本单骑手 + 状态白名单 ACCEPTED(2)/FINISHED(5)。
 * 对齐后端 uploadEvidence: PAID(1)/PENDING(0)/APPEALING(7)/CANCELLED(10) 均不可传。
 */
export const canUploadEvidence = (role: ErrandEvidenceRole, orderState?: number | null): boolean =>
  role === 'rider' && (orderState === 2 || orderState === 5)
