/**
 * 举报原因（feed 卡片菜单 / 内容详情向导共用）。
 * 枚举按契约 ReportCreateRequest.reason，文案为展示标签。
 */
export const REPORT_REASONS = [
  { value: 'PORN', label: '色情低俗' },
  { value: 'VIOLENCE', label: '暴力血腥' },
  { value: 'POLITICAL', label: '违法违规' },
  { value: 'ADVERTISEMENT', label: '垃圾广告' },
  { value: 'HARASSMENT', label: '骚扰辱骂' },
  { value: 'PRIVACY_LEAK', label: '隐私泄露' },
  { value: 'FRAUD', label: '欺诈诈骗' },
  { value: 'OTHER', label: '其他' },
] as const

export type ReportReasonValue = (typeof REPORT_REASONS)[number]['value']
