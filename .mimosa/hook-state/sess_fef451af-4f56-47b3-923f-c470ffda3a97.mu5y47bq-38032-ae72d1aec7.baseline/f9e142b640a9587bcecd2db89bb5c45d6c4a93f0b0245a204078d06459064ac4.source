import { describe, expect, it } from 'vitest'
import { canSeeEvidence, canUploadEvidence, resolveEvidenceRole } from './evidence'

/** V40: 取送凭证 — 身份推断/可见性/上传资格（与后端 uploadEvidence 校验链对齐） */
describe('errand evidence permission', () => {
  const order = { publisherId: 'pub-1', applicantId: 'rider-1' }

  it('resolveEvidenceRole-按双方ID推断发布者/骑手/陌生人', () => {
    expect(resolveEvidenceRole('pub-1', order)).toBe('publisher')
    expect(resolveEvidenceRole('rider-1', order)).toBe('rider')
    expect(resolveEvidenceRole('stranger', order)).toBe('guest')
  })

  it('resolveEvidenceRole-未登录或订单缺失时为 guest', () => {
    expect(resolveEvidenceRole(undefined, order)).toBe('guest')
    expect(resolveEvidenceRole(null, order)).toBe('guest')
    expect(resolveEvidenceRole('pub-1', null)).toBe('guest')
    expect(resolveEvidenceRole('pub-1', {})).toBe('guest')
  })

  it('canSeeEvidence-仅订单双方可见凭证，陌生人不可见', () => {
    expect(canSeeEvidence('publisher')).toBe(true)
    expect(canSeeEvidence('rider')).toBe(true)
    expect(canSeeEvidence('guest')).toBe(false)
  })

  it('canUploadEvidence-非骑手一律不可上传（发布者/陌生人拒绝）', () => {
    expect(canUploadEvidence('publisher', 2)).toBe(false)
    expect(canUploadEvidence('publisher', 5)).toBe(false)
    expect(canUploadEvidence('guest', 2)).toBe(false)
  })

  it('canUploadEvidence-骑手仅 ACCEPTED(2)/FINISHED(5) 可上传', () => {
    expect(canUploadEvidence('rider', 2)).toBe(true)
    expect(canUploadEvidence('rider', 5)).toBe(true)
    // 状态白名单外: 待接单(0)/已支付(1)/申诉中(7)/已取消(10)/未知
    expect(canUploadEvidence('rider', 0)).toBe(false)
    expect(canUploadEvidence('rider', 1)).toBe(false)
    expect(canUploadEvidence('rider', 7)).toBe(false)
    expect(canUploadEvidence('rider', 10)).toBe(false)
    expect(canUploadEvidence('rider', undefined)).toBe(false)
    expect(canUploadEvidence('rider', null)).toBe(false)
  })
})
