/**
 * 单位转换规则
 *
 * 设计基准: 375px 画布宽度
 * - Admin 端: 1 设计单位 = 1px (直接在 375px 画布中渲染)
 * - Mini 端:  1 设计单位 = 2rpx (750rpx = 375px 标准转换)
 *
 * 使用方式:
 *   Admin: px(120) → '120px'
 *   Mini:  rpx(120) → '240rpx'
 */

/** 转换倍率 */
export const ADMIN_SCALE = 1   // Admin: 1 设计单位 = 1px
export const MINI_SCALE = 2    // Mini:  1 设计单位 = 2rpx

/**
 * Admin 端: 设计单位 → px 字符串
 * @param value 设计单位数值
 * @returns 如 '120px'
 */
export function toAdminPx(value: number): string {
  return `${value * ADMIN_SCALE}px`
}

/**
 * Mini 端: 设计单位 → rpx 字符串
 * @param value 设计单位数值
 * @returns 如 '240rpx'
 */
export function toMiniRpx(value: number): string {
  return `${value * MINI_SCALE}rpx`
}

/**
 * Admin 端: 获取数值（px）
 */
export function adminNum(value: number): number {
  return value * ADMIN_SCALE
}

/**
 * Mini 端: 获取数值（rpx）
 */
export function miniNum(value: number): number {
  return value * MINI_SCALE
}

/**
 * 验证 Admin 和 Mini 的转换关系是否正确
 * 规则: miniValue = adminValue * 2
 */
export function verifyConsistency(adminValue: number, miniValue: number): boolean {
  return miniValue === adminValue * MINI_SCALE
}

/**
 * 平台类型
 */
export type Platform = 'admin' | 'mini'

/**
 * 根据平台转换设计单位为对应 CSS 值
 */
export function toUnit(value: number, platform: Platform): string {
  return platform === 'admin' ? toAdminPx(value) : toMiniRpx(value)
}

/**
 * 根据平台获取数值
 */
export function toNum(value: number, platform: Platform): number {
  return platform === 'admin' ? adminNum(value) : miniNum(value)
}
