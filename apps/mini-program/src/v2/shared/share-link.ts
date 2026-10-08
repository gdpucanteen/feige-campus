/**
 * H5 分享链接的构造（fullaudit-20261006 D-FA-051）。
 *
 * <p>weapp 运行时没有 {@code location} 全局，而可选链 {@code location?.origin} 不防
 * "未声明标识符"——在 weapp 的严格模块作用域里求值直接抛 ReferenceError，被页面的
 * catch 吞成"复制失败"。必须用 {@code typeof} 守卫：它对未声明标识符安全，
 * H5 与 weapp 共用同一条构造路径。
 */

/** 分享链接的 scheme+host+port；非 H5 环境（weapp）回退到既定的 H5 部署地址。 */
export function originForShareLink(): string {
  return typeof location === 'undefined' ? 'https://h5.example.com' : location.origin
}

/** 内容页路由 → 完整 H5 分享链接（hash 路由）。 */
export function buildShareLink(path: string): string {
  return `${originForShareLink()}#${path}`
}
