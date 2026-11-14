/**
 * 帮助中心 FAQ 的唯一事实源（2026-11-11）。
 *
 * 原生帮助页与低代码 `help-faq-list` 都从这里取条目：两处各写一份 12 条 q/a 键，
 * 改一条忘一处就会出现“原生说这样、低代码说那样”。这里只存**键**，不存译文——
 * 文案仍在 `mini.help.qN / aN`，四语言由 i18n 词池供给，和模板文案同一套机制。
 *
 * 分类值与原生页、反馈契约保持一致（`CONTENT` 在反馈里映射为 `ABUSE`）。
 */
export type HelpFaqCategory = 'ACCOUNT' | 'PAYMENT' | 'TRADE' | 'ERRAND' | 'CONTENT'
export type HelpCategoryChip = '' | HelpFaqCategory

export interface HelpFaqEntry {
  id: string
  category: HelpFaqCategory
  questionKey: string
  answerKey: string
}

export interface HelpCategoryChipEntry {
  value: HelpCategoryChip
  labelKey: string
}

export const HELP_FAQ_ENTRIES: readonly HelpFaqEntry[] = [
  { id: 'account-ban', category: 'ACCOUNT', questionKey: 'mini.help.q1', answerKey: 'mini.help.a1' },
  { id: 'account-password', category: 'ACCOUNT', questionKey: 'mini.help.q2', answerKey: 'mini.help.a2' },
  { id: 'payment-pending', category: 'PAYMENT', questionKey: 'mini.help.q3', answerKey: 'mini.help.a3' },
  { id: 'payment-refund-time', category: 'PAYMENT', questionKey: 'mini.help.q4', answerKey: 'mini.help.a4' },
  { id: 'trade-refund-rejected', category: 'TRADE', questionKey: 'mini.help.q5', answerKey: 'mini.help.a5' },
  { id: 'payment-withdraw-failed', category: 'PAYMENT', questionKey: 'mini.help.q6', answerKey: 'mini.help.a6' },
  { id: 'trade-locked', category: 'TRADE', questionKey: 'mini.help.q7', answerKey: 'mini.help.a7' },
  { id: 'errand-receipt-code', category: 'ERRAND', questionKey: 'mini.help.q8', answerKey: 'mini.help.a8' },
  { id: 'errand-rider-late', category: 'ERRAND', questionKey: 'mini.help.q9', answerKey: 'mini.help.a9' },
  { id: 'content-review', category: 'CONTENT', questionKey: 'mini.help.q10', answerKey: 'mini.help.a10' },
  { id: 'content-report', category: 'CONTENT', questionKey: 'mini.help.q11', answerKey: 'mini.help.a11' },
  { id: 'account-delete', category: 'ACCOUNT', questionKey: 'mini.help.q12', answerKey: 'mini.help.a12' },
]

export const HELP_CATEGORY_CHIPS: readonly HelpCategoryChipEntry[] = [
  { value: '', labelKey: 'mini.help.all' },
  { value: 'ACCOUNT', labelKey: 'mini.help.catAccount' },
  { value: 'PAYMENT', labelKey: 'mini.help.catPayment' },
  { value: 'TRADE', labelKey: 'mini.help.catTrade' },
  { value: 'ERRAND', labelKey: 'mini.help.catErrand' },
  { value: 'CONTENT', labelKey: 'mini.help.catContent' },
]

/** 帮助类目 → 反馈契约分类：内容类走举报（ABUSE），其余归 OTHER/PAYMENT。 */
export function feedbackCategoryOf(category: HelpFaqCategory): 'ABUSE' | 'PAYMENT' | 'OTHER' {
  return category === 'CONTENT' ? 'ABUSE' : category === 'PAYMENT' ? 'PAYMENT' : 'OTHER'
}
