/**
 * 展示层纯函数的钉子：金额/学分/评分的整数口径、RFC3339 校验、状态文案兜底。
 *
 * 这些都是"错一位就误导管理员"的地方：浮点参与金额、把 undefined 翻成"未认证"、
 * 把未知状态翻译成一个看起来合理的词，都属于伪造事实。
 */
import { describe, expect, it } from 'vitest'
import {
  accountStatusTag,
  accountStatusText,
  actorRoleText,
  auditStateTag,
  auditStateText,
  bizTypeText,
  contentKindText,
  contentStateText,
  exportStateText,
  feedbackStateText,
  formatBps,
  formatMoneyMinor,
  formatRfc3339,
  isRfc3339,
  isUuidV7,
  maskedOrDash,
  orderStateText,
  ratingAppealStateText,
  releaseReceiptStateText,
  releaseStateText,
  verificationStatusText,
} from './format'

describe('金额与基点口径', () => {
  it('*Minor 按分做整数换算，负数保留符号（冲正分录）', () => {
    expect(formatMoneyMinor(0)).toBe('¥0.00')
    expect(formatMoneyMinor(5000)).toBe('¥50.00')
    expect(formatMoneyMinor(5)).toBe('¥0.05')
    expect(formatMoneyMinor(-1250)).toBe('-¥12.50')
    expect(formatMoneyMinor(1500, 'USD')).toBe('USD 15.00')
  })

  it('creditBps=学分×100、scoreBps=评分×1000，位数给足不裁尾零', () => {
    expect(formatBps(300, 100)).toBe('3.00')
    expect(formatBps(250, 100)).toBe('2.50')
    expect(formatBps(4500, 1000)).toBe('4.500')
    expect(formatBps(4550, 1000)).toBe('4.550')
    expect(formatBps(-4500, 1000)).toBe('-4.500')
    expect(formatBps(undefined, 100)).toBe('—')
    expect(formatBps(Number.NaN, 1000)).toBe('—')
  })
})

describe('时刻与掩码', () => {
  it('RFC3339 只截断展示，不做时区换算承诺', () => {
    expect(formatRfc3339('2026-09-18T02:30:00Z')).toBe('2026-09-18 02:30')
    expect(formatRfc3339(undefined)).toBe('')
  })

  it('缺时区偏移的时刻判非法（宁可让管理员显式写清）', () => {
    expect(isRfc3339('2026-10-01T16:00:00Z')).toBe(true)
    expect(isRfc3339('2026-10-01T16:00:00+08:00')).toBe(true)
    expect(isRfc3339('2026-10-01T16:00:00.123456Z')).toBe(true)
    expect(isRfc3339('2026-10-01T16:00:00')).toBe(false)
    expect(isRfc3339('2026-10-01 16:00:00Z')).toBe(false)
    expect(isRfc3339('2026-10-01')).toBe(false)
  })

  // 真进程复现：审计接口对形状不对的 actorId 回的是 500 INTERNAL_ERROR，不是可读的 400
  it('UUIDv7 形状：版本位与变体位都必须对，v4 与乱码都判非法', () => {
    expect(isUuidV7('0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1')).toBe(true)
    expect(isUuidV7('01A0C05F-8CE2-719A-A3F7-A592C5CF7AD1')).toBe(true)
    expect(isUuidV7('0197dddd-7bbb-4ccc-8ddd-eeeeffff00b1')).toBe(false)
    expect(isUuidV7('0197dddd-7bbb-7ccc-cddd-eeeeffff00b1')).toBe(false)
    expect(isUuidV7('00000000-0000-0000-0000-000000000007')).toBe(false)
    expect(isUuidV7('not-a-uuid')).toBe(false)
    expect(isUuidV7('')).toBe(false)
  })

  it('掩码值原样显示，空串按缺省处理', () => {
    expect(maskedOrDash('138****1111')).toBe('138****1111')
    expect(maskedOrDash('')).toBe('—')
    expect(maskedOrDash(undefined)).toBe('—')
  })
})

describe('状态文案', () => {
  it('已登记的状态给中文', () => {
    expect(accountStatusText('DISABLED')).toBe('已封禁')
    expect(accountStatusTag('ACTIVE')).toBe('success')
    expect(actorRoleText('FINANCE_OPERATOR')).toBe('资金操作员')
    expect(contentKindText('SECONDHAND')).toBe('二手')
    expect(contentStateText('FOLDED')).toBe('已折叠')
    expect(verificationStatusText('REVOKED')).toBe('已撤销')
    expect(releaseStateText('ROLLED_BACK')).toBe('已回滚')
    expect(releaseReceiptStateText('RENDERING')).toBe('渲染中')
    expect(feedbackStateText('IN_PROGRESS')).toBe('处理中')
    expect(auditStateText('DENIED')).toBe('被拒绝')
    // UNKNOWN 是"有值但不可考"（V28 之前的审计行），必须与"已执行"肉眼分得开；
    // 直出原文会把它读成一种普通结论，所以它得有自己的文案与中性色。
    expect(auditStateText('UNKNOWN')).toBe('结论不可考（早于 V28）')
    expect(auditStateTag('UNKNOWN')).toBe('info')
    expect(auditStateTag('APPLIED')).toBe('success')
    expect(exportStateText('EXPIRED')).toBe('链接已过期')
    expect(bizTypeText('ERRAND')).toBe('跑腿')
    expect(ratingAppealStateText('UPHeld')).toBe('申诉成立')
  })

  it('未知/缺失状态直出原文或破折号，绝不猜一个合理的词', () => {
    expect(orderStateText('SOMETHING_NEW')).toBe('SOMETHING_NEW')
    expect(orderStateText(undefined)).toBe('—')
    expect(accountStatusText(undefined)).toBe('—')
    expect(verificationStatusText(undefined)).toBe('—')
    expect(releaseStateText(undefined)).toBe('—')
    expect(contentKindText(undefined)).toBe('—')
    expect(actorRoleText('FUTURE_ROLE')).toBe('FUTURE_ROLE')
  })
})
