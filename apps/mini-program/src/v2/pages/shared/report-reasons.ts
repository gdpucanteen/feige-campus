import { t } from '../../i18n'

/**
 * 举报原因（feed 卡片菜单 / 内容详情向导共用）。
 * 枚举按契约 ReportCreateRequest.reason；展示标签走 `mini.enums.reportReason.*`（R-12 第六批），
 * 渲染用 `reportReasonLabel(value)` 取文案（调用期读取，跟随语言切换）。
 */
export const REPORT_REASONS = [
  { value: 'PORN' },
  { value: 'VIOLENCE' },
  { value: 'POLITICAL' },
  { value: 'ADVERTISEMENT' },
  { value: 'HARASSMENT' },
  { value: 'PRIVACY_LEAK' },
  { value: 'FRAUD' },
  { value: 'OTHER' },
] as const

export type ReportReasonValue = (typeof REPORT_REASONS)[number]['value']

const REPORT_REASON_KEYS: Record<ReportReasonValue, string> = {
  PORN: 'porn',
  VIOLENCE: 'violence',
  POLITICAL: 'political',
  ADVERTISEMENT: 'advertisement',
  HARASSMENT: 'harassment',
  PRIVACY_LEAK: 'privacyLeak',
  FRAUD: 'fraud',
  OTHER: 'other',
}

/** 举报原因 → 展示标签。 */
export function reportReasonLabel(value: ReportReasonValue): string {
  return t(`mini.enums.reportReason.${REPORT_REASON_KEYS[value]}`)
}
