/**
 * 管理处置理由（写入 operation_audit 的 reason 字段，是审计里唯一能区分几十条记录的文本）。
 *
 * 审查 P0-3 的结论：原先所有处置共用一句"小程序管理模式处置"，事后无法区分谁为什么被折叠。
 * 现在按动作给一句能读懂的业务理由，由处置人看到并随请求提交。
 *
 * 文案放 i18n 而不写死在页面里：V2 小程序有模板段/脚本段"零中文硬编码"门禁，
 * 且四语言用户的审计文本应当是他自己看得懂的那一句。
 */
export type AdminReasonKey =
  | 'fold'
  | 'unfold'
  | 'delete'
  | 'restore'
  | 'pin'
  | 'unpin'
  | 'feature'
  | 'unfeature'
  | 'comment'
  | 'mute'
  | 'ban'
  | 'unban'

const REASON_KEYS: Record<AdminReasonKey, string> = {
  fold: 'mini.tpl.admin-reason-fold',
  unfold: 'mini.tpl.admin-reason-unfold',
  delete: 'mini.tpl.admin-reason-delete',
  restore: 'mini.tpl.admin-reason-restore',
  pin: 'mini.tpl.admin-reason-pin',
  unpin: 'mini.tpl.admin-reason-unpin',
  feature: 'mini.tpl.admin-reason-feature',
  unfeature: 'mini.tpl.admin-reason-unfeature',
  comment: 'mini.tpl.admin-reason-comment',
  mute: 'mini.tpl.admin-reason-mute',
  ban: 'mini.tpl.admin-reason-ban',
  unban: 'mini.tpl.admin-reason-unban',
}

/** 取处置理由文案；调用方传入页面的 `t`，避免这里再挂一份语言状态。 */
export function adminReason(t: (key: string) => string, key: AdminReasonKey): string {
  return t(REASON_KEYS[key])
}
