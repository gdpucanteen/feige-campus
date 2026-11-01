/**
 * H5 分享链接的构造（fullaudit-20261006 D-FA-051；2026-10-13 X-16 改造）。
 *
 * <p>weapp 运行时没有 {@code location} 全局，而可选链 {@code location?.origin} 不防
 * "未声明标识符"——在 weapp 的严格模块作用域里求值直接抛 ReferenceError，被页面的
 * catch 吞成t('mini.common.copyFailed')。必须用 {@code typeof} 守卫：它对未声明标识符安全，
 * H5 与 weapp 共用同一条构造路径。
 *
 * <p>weapp 端的回退值来自构建期注入的 {@code TARO_APP_H5_ORIGIN}（config/index.ts
 * defineConstants，部署拓扑公布 H5 公网域名后由 CI/打包注入）。未注入时构造结果为
 * null——调用方必须显式降级（跳过二维码 / 提示暂不可分享），不得产出指向占位域名的死链。
 */

/** H5 站点公网入口：H5 端取 location.origin；weapp 端取构建期注入值，未配置为空串。 */
export function originForShareLink(): string {
  return typeof location === 'undefined' ? (process.env.TARO_APP_H5_ORIGIN || '') : location.origin
}

/**
 * 内容页路由 → 完整 H5 分享链接（hash 路由）。
 * 返回 null 表示当前环境无法构造有效链接（weapp 且未注入 TARO_APP_H5_ORIGIN）。
 */
export function buildShareLink(path: string): string | null {
  const origin = originForShareLink()
  return origin ? `${origin}#${path}` : null
}

/**
 * 邀请码 → 邀请落地链接（V137，海报二维码与深链共用）：auth 页挂 invite 参数，
 * 登录/注册成功后由 auth 页自动兑换（先到先得，见 auth 页 v2_pending_invite_code）。
 * 复用 buildShareLink 的 origin 口径与 null 降级语义：构造不出有效链接返回 null，
 * 调用方必须显式降级（隐藏海报按钮 / 提示复制邀请码），不得产出指向占位域名的死链。
 */
export function buildInviteLink(code: string): string | null {
  if (!code) return null
  return buildShareLink(`/v2/pages/auth/index?invite=${encodeURIComponent(code)}`)
}
