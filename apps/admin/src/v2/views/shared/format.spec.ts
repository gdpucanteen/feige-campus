/**
 * 展示层纯函数的钉子：金额/学分/评分的整数口径、RFC3339 校验、状态文案兜底。
 *
 * 这些都是"错一位就误导管理员"的地方：浮点参与金额、把 undefined 翻成"未认证"、
 * 把未知状态翻译成一个看起来合理的词，都属于伪造事实。
 */
import { describe, expect, it } from 'vitest'
import { localWallClock } from '@/test/time-fixture'
import {
  ADMIN_CONTENT_KIND_DOMAIN,
  ERRAND_BLOCK_REASON_DOMAIN,
  ERRAND_COMPLETION_METHOD_DOMAIN,
  ERRAND_RISK_LEVEL_DOMAIN,
  ERRAND_STATE_DOMAIN,
  accountStatusTag,
  accountStatusText,
  actorRoleText,
  auditStateTag,
  auditStateText,
  bizTypeText,
  blockReasonTag,
  blockReasonText,
  closeKindText,
  completionMethodTag,
  completionMethodText,
  contentKindText,
  contentStateText,
  disputeStatusText,
  elapsedText,
  evidenceStageText,
  evidenceStatusText,
  exportStateText,
  feedbackStateText,
  formatBps,
  formatMoneyMinor,
  formatRfc3339,
  isRfc3339,
  isUuidV7,
  ledgerSourceTypeText,
  listJoin,
  locationStatusTag,
  locationStatusText,
  maskedOrDash,
  orderStateText,
  ratingAppealStateText,
  releaseReceiptStateText,
  releaseStateText,
  remainingText,
  riderStateTag,
  riderStateText,
  riskLevelText,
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

  it('缺字段 / NaN / 非有限数不渲染 NaN，回退占位（AC-12）', () => {
    expect(formatMoneyMinor(undefined)).toBe('—')
    expect(formatMoneyMinor(null)).toBe('—')
    expect(formatMoneyMinor(Number.NaN)).toBe('—')
    expect(formatMoneyMinor(Number.POSITIVE_INFINITY)).toBe('—')
    expect(formatMoneyMinor(0)).toBe('¥0.00')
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
  it('RFC3339 按本地时区换算展示（偏移必须被尊重，不得截断冒充本地时间）', () => {
    // 同一 UTC 墙上时刻、不同偏移 ⇒ 绝对时刻不同 ⇒ 必须渲染出不同文本。
    // 旧实现 `value.slice(0, 16)` 会把两者都渲染成 `2026-09-18 02:30`——正是 FE-1「东八区慢 8 小时」。
    expect(formatRfc3339('2026-09-18T02:30:00Z'))
      .not.toBe(formatRfc3339('2026-09-18T02:30:00+08:00'))
    // 形状恒为 `YYYY-MM-DD HH:mm`，且等于该绝对时刻在本机时区的墙上时间。
    // 期望值走 localWallClock 由同一瞬时构造（§三十五 待办 5），不再内联 new Date + padStart。
    expect(formatRfc3339('2026-09-18T02:30:00Z')).toBe(localWallClock('2026-09-18T02:30:00Z'))
    // 非法串原样回退（不吞错），缺席仍回空串。
    expect(formatRfc3339('not-a-time')).toBe('not-a-time')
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
    expect(contentKindText('ANNOUNCEMENT')).toBe('校方公告')
    expect(contentStateText('FOLDED')).toBe('已折叠')
    expect(verificationStatusText('REVOKED')).toBe('已撤销')
    expect(releaseStateText('ROLLED_BACK')).toBe('已回滚')
    expect(releaseReceiptStateText('RENDERING')).toBe('渲染中')
    expect(feedbackStateText('IN_PROGRESS')).toBe('处理中')
    expect(auditStateText('DENIED')).toBe('被拒绝')
    // UNKNOWN 是"有值但不可考"（V28 之前的审计行），必须与"已执行"肉眼分得开；
    // 直出原文会把它读成一种普通结论，所以它得有自己的文案与中性色。
    // 2026-10-24：文案里的内部版本号尾注（早于 V28）已从用户界面移除，语义不变。
    expect(auditStateText('UNKNOWN')).toBe('结论不可考')
    expect(auditStateTag('UNKNOWN')).toBe('info')
    expect(auditStateTag('APPLIED')).toBe('success')
    expect(exportStateText('QUEUED')).toBe('排队中')
    expect(exportStateText('RUNNING')).toBe('生成中')
    expect(exportStateText('SUCCEEDED')).toBe('可下载')
    expect(exportStateText('FAILED')).toBe('失败')
    expect(exportStateText('EXPIRED')).toBe('链接已过期')
    expect(ledgerSourceTypeText('REFUND')).toBe('退款')
    expect(ledgerSourceTypeText('PAYMENT_CAPTURE')).toBe('支付入账')
    expect(ledgerSourceTypeText('REVERSAL')).toBe('红冲')
    expect(ledgerSourceTypeText('FUTURE_SOURCE')).toBe('FUTURE_SOURCE')
    expect(bizTypeText('ERRAND')).toBe('跑腿')
    expect(ratingAppealStateText('UPHeld')).toBe('申诉成立')
    // 骑手生命周期派生态（#134 抽共享：列表状态列/筛选下拉/收益页选项共用）
    expect(riderStateText('PENDING')).toBe('待审')
    expect(riderStateText('ACTIVE')).toBe('可接单')
    expect(riderStateText('SUSPENDED')).toBe('停用')
    expect(riderStateText('DENIED')).toBe('已驳回')
    expect(riderStateTag('ACTIVE')).toBe('success')
    expect(riderStateTag('PENDING')).toBe('warning')
    expect(riderStateTag('SUSPENDED')).toBe('danger')
    expect(riderStateTag('DENIED')).toBe('danger')
  })

  it('未知/缺失状态直出原文或破折号，绝不猜一个合理的词', () => {
    // AdminOrderState 里 UNPAID 是合法真值域，曾只有下拉项没有文案，列表会直出英文/告警；
    // 这里钉住「契约状态必须有中文」，避免再漏一格。
    expect(orderStateText('UNPAID')).toBe('未支付')
    expect(orderStateText('RESERVED')).toBe('已预留')
    expect(orderStateText('SOMETHING_NEW')).toBe('SOMETHING_NEW')
    expect(orderStateText(undefined)).toBe('—')
    expect(accountStatusText(undefined)).toBe('—')
    expect(verificationStatusText(undefined)).toBe('—')
    expect(releaseStateText(undefined)).toBe('—')
    expect(contentKindText(undefined)).toBe('—')
    expect(actorRoleText('FUTURE_ROLE')).toBe('FUTURE_ROLE')
  })
})

/**
 * 管理端内容类型那一格（台账 §74）。
 *
 * 这里的清单是**照 openapi.yaml 的 AdminContentKind 手抄的第二份**，不 import 被测数组：
 * 拿同一枚数组去断言自己，删掉一格两边一起变短，判据当场空转（§69 那轮就栽过一次）。
 * 值域改名的两种后果各有判据：少一枚 ⇒ 这里红（页面会看到英文原文），
 * 多一枚 ⇒ `CONTENT_KIND_TEXT` 的 Record 键型编译不过（页面会留一格永远不命中的翻译）。
 */
describe('管理端内容类型：契约值域 ⇄ 标签表', () => {
  const CONTRACT_KINDS = ['POST', 'QUESTION', 'VENT', 'PHOTO', 'LOST_AND_FOUND', 'REPOST', 'POLL', 'PARTY', 'ANNOUNCEMENT', 'DRAFT']

  it('ADMIN_CONTENT_KIND_DOMAIN 与契约抄本逐字逐序相等', () => {
    expect([...ADMIN_CONTENT_KIND_DOMAIN]).toEqual(CONTRACT_KINDS)
  })

  it.each(CONTRACT_KINDS)('%s 有中文标签（不是把英文原文摆在审核台上）', (kind) => {
    const text = contentKindText(kind)
    expect(text, `${kind} 没有标签：陌生值直出，页面会看到英文原文`).not.toBe(kind)
    expect(text).not.toBe('—')
  })
})

/**
 * 跑腿工作台（V4 第二批）的值域与倒计时口径。
 *
 * 与上面 AdminContentKind 同一条纪律：契约清单手抄第二份，不拿被测数组自证。
 * 跑腿状态下拉是 AdminOrderState 的真子集（照契约 ErrandOrderState 抄）——
 * 二手机器的状态不进这张下拉，选了它只会得到一个诚实的空页。
 */
describe('跑腿工作台：契约值域 ⇄ 文案/标签', () => {
  // 照 openapi.yaml 的 ErrandOrderState 逐字逐序手抄（V3 的 CREATED/DELIVERED/EXPIRED 等派生词已废止）
  const CONTRACT_ERRAND_STATES = [
    'UNPAID', 'PAID', 'ACCEPTED', 'PICKED_UP', 'DELIVERED_AWAITING_CONFIRMATION',
    'COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN', 'CANCELLED', 'DISPUTED',
    'POST_COMPLETION_DISPUTE',
  ]
  const CONTRACT_COMPLETION_METHODS = ['RIDER_RECEIPT_CODE', 'SYSTEM_AUTO_CONFIRM', 'ADMIN_MANUAL']
  const CONTRACT_BLOCK_REASONS = [
    'NONE', 'HIGH_RISK', 'EVIDENCE_INCOMPLETE', 'LOCATION_ANOMALY', 'USER_DISPUTE', 'REFUND_PENDING',
    'ARBITRATION_PENDING', 'LOST_OR_DAMAGED', 'RESPONSIBILITY_UNRESOLVED', 'CONTACT_FAILURE', 'MANUAL_HOLD',
  ]
  const CONTRACT_RISK_LEVELS = ['LOW', 'MEDIUM', 'HIGH', 'CRITICAL']

  it('四张值域数组与契约抄本逐字逐序相等', () => {
    expect([...ERRAND_STATE_DOMAIN]).toEqual(CONTRACT_ERRAND_STATES)
    expect([...ERRAND_COMPLETION_METHOD_DOMAIN]).toEqual(CONTRACT_COMPLETION_METHODS)
    expect([...ERRAND_BLOCK_REASON_DOMAIN]).toEqual(CONTRACT_BLOCK_REASONS)
    expect([...ERRAND_RISK_LEVEL_DOMAIN]).toEqual(CONTRACT_RISK_LEVELS)
  })

  it('跑腿子集必须是 AdminOrderState 的真子集（新状态进契约时这里先红）', () => {
    const FULL_ORDER_STATES = [
      'CREATED', 'RESERVED', 'PAID', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'CLOSED',
      'UNPAID', 'ACCEPTED', 'PICKED_UP', 'DELIVERED_AWAITING_CONFIRMATION',
      'COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN', 'DISPUTED', 'POST_COMPLETION_DISPUTE',
    ]
    for (const state of CONTRACT_ERRAND_STATES) {
      expect(FULL_ORDER_STATES, `${state} 应在 AdminOrderState 并集里`).toContain(state)
    }
  })

  it('三种完成方式可区分（标签色 + 中文都不同）', () => {
    expect(completionMethodText('RIDER_RECEIPT_CODE')).toBe('骑手收货码完成')
    expect(completionMethodText('SYSTEM_AUTO_CONFIRM')).toBe('系统自动完结')
    expect(completionMethodText('ADMIN_MANUAL')).toBe('管理员人工完结')
    expect(new Set([
      completionMethodTag('RIDER_RECEIPT_CODE'),
      completionMethodTag('SYSTEM_AUTO_CONFIRM'),
      completionMethodTag('ADMIN_MANUAL'),
    ]).size).toBe(3)
    expect(completionMethodText(undefined)).toBe('—')
    expect(completionMethodTag(undefined)).toBe('info')
  })

  it('阻断原因 NONE 之外一律标红；十一格全有中文', () => {
    expect(blockReasonTag('NONE')).toBe('info')
    for (const reason of CONTRACT_BLOCK_REASONS.filter((value) => value !== 'NONE')) {
      expect(blockReasonTag(reason), `${reason} 应标红`).toBe('danger')
      expect(blockReasonText(reason)).not.toBe(reason)
    }
    expect(blockReasonText('NONE')).toBe('无阻断')
  })

  it('风险等级、争议、关单方式、证据与轨迹的文案映射', () => {
    expect(riskLevelText('CRITICAL')).toBe('严重风险')
    expect(disputeStatusText('OPEN')).toBe('争议中')
    expect(disputeStatusText('REJECTED')).toBe('异议已驳回')
    expect(closeKindText('EXPIRED_NO_RIDER')).toBe('超时无人接单')
    expect(evidenceStageText('PICKUP')).toBe('取货阶段')
    expect(evidenceStatusText('MISSING')).toBe('未提交')
    expect(locationStatusText('JUMP_DETECTED')).toBe('跳点异常')
    expect(locationStatusTag('ACTIVE')).toBe('success')
    expect(locationStatusTag('CONSENT_REQUIRED')).toBe('info')
    expect(locationStatusTag('STALE')).toBe('danger')
  })

  it('未知值直出原文、缺失值给破折号，不替服务端编词', () => {
    expect(blockReasonText('FUTURE_REASON')).toBe('FUTURE_REASON')
    expect(riskLevelText(undefined)).toBe('—')
    expect(disputeStatusText(undefined)).toBe('—')
    expect(closeKindText(undefined)).toBe('—')
    expect(evidenceStatusText(undefined)).toBe('—')
    expect(locationStatusText(undefined)).toBe('—')
  })
})

describe('跑腿倒计时/队列年龄（浏览器时钟，纯函数口径）', () => {
  const NOW = Date.parse('2026-09-20T02:30:00Z')

  it('剩余时间：按天/小时/分钟折算，过期如实说已到期', () => {
    expect(remainingText('2026-09-20T02:30:59Z', NOW)).toBe('不足1分钟')
    expect(remainingText('2026-09-20T02:31:00Z', NOW)).toBe('1分钟')
    expect(remainingText('2026-09-20T03:29:00Z', NOW)).toBe('59分钟')
    expect(remainingText('2026-09-20T05:30:00Z', NOW)).toBe('3小时0分')
    expect(remainingText('2026-09-21T08:45:00Z', NOW)).toBe('1天6小时')
    expect(remainingText('2026-09-20T02:30:00Z', NOW)).toBe('已到期')
    expect(remainingText('2026-09-19T02:30:00Z', NOW)).toBe('已到期')
  })

  it('已等待：负差（未来时刻的脏数据）不给负数文案', () => {
    expect(elapsedText('2026-09-20T02:00:00Z', NOW)).toBe('30分钟')
    expect(elapsedText('2026-09-23T02:30:00Z', NOW)).toBe('—')
    expect(elapsedText('not-a-time', NOW)).toBe('—')
  })

  it('缺省入参一律「—」，不把缺事实渲染成 0', () => {
    expect(remainingText(undefined, NOW)).toBe('—')
    expect(elapsedText(undefined, NOW)).toBe('—')
  })
})

describe('列表拼接：分隔符随语言，空项先剔除', () => {
  it('多项按当前语言分隔符拼接；空串/null/undefined 剔除', () => {
    expect(listJoin(['a', 'b', 'c'])).toBe('a、b、c')
    expect(listJoin(['', null, 'x', undefined, '  '])).toBe('x')
    expect(listJoin([])).toBe('')
  })
})
