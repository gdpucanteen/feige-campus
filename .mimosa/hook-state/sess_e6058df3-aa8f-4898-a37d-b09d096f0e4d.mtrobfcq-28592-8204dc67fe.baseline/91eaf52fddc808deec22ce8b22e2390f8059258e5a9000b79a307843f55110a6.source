/**
 * T7.4: 硬编码颜色 → CSS Variable Token 映射表
 *
 * 本文件供 P5（小程序页面）/ P6（admin 页面）执行存量替换时参考。
 * 替换规则: 将硬编码颜色值替换为对应的 var(--token-name)。
 *
 * 示例:
 *   background: #4f46e5  →  background: var(--accent)
 *   color: #fff          →  color: var(--text-inverse)   (在彩色背景上)
 *   background: #fff     →  background: var(--bg-card)    (白色卡片背景)
 *   border-radius: 16rpx →  border-radius: var(--radius-lg)
 *
 * 本轮目标: 存量 161 处 #4f46e5 硬编码至少完成 60% 替换
 *
 * ⚠️ 重要: 同一颜色值在不同 CSS 属性上下文中含义不同:
 *   - #fff 作为 background → var(--bg-card)
 *   - #fff 作为 color      → var(--text-inverse)
 *   - #333 作为 color      → var(--text-primary)
 *   - #333 作为 border-color → var(--border-color)
 *
 * 因此拆分为按上下文分离的映射表，避免 JS 对象重复键静默覆盖。
 */

/**
 * 主色系映射（无歧义，所有上下文通用）
 */
export const ACCENT_COLOR_TOKEN_MAP: Record<string, string> = {
  // 主色系
  '#4f46e5': 'var(--accent)',
  '#4F46E5': 'var(--accent)',
  '#4f46E5': 'var(--accent)',
  '#6366f1': 'var(--accent-light)',
  '#6366F1': 'var(--accent-light)',
  '#4338ca': 'var(--accent-dark)',
  'rgba(79, 70, 229, 0.08)': 'var(--accent-bg)',
  'rgba(79,70,229,0.08)': 'var(--accent-bg)',

  // 辅助色（紫色系）
  '#7c3aed': 'var(--secondary)',
  '#7C3AED': 'var(--secondary)',
  '#9333ea': 'var(--secondary-light)',
  '#8b5cf6': 'var(--secondary-light)',

  // 状态色
  '#10b981': 'var(--success)',
  '#10B981': 'var(--success)',
  '#34d399': 'var(--success-light)',
  '#f59e0b': 'var(--warning)',
  '#F59E0B': 'var(--warning)',
  '#fbbf24': 'var(--warning-light)',
  '#ef4444': 'var(--danger)',
  '#EF4444': 'var(--danger)',
  '#f87171': 'var(--danger-light)',
  '#3b82f6': 'var(--info)',
  '#3B82F6': 'var(--info)',

  // 评分色
  '#ff9500': 'var(--star)',
  '#FF9500': 'var(--star)',
  '#ffd700': 'var(--star)',
  '#FFD700': 'var(--star)',
}

/**
 * 背景色映射（background / background-color 属性专用）
 */
export const BG_COLOR_TOKEN_MAP: Record<string, string> = {
  '#f5f5f5': 'var(--bg-primary)',
  '#ffffff': 'var(--bg-card)',
  '#fff': 'var(--bg-card)',
  '#f0f0f0': 'var(--bg-hover)',
  '#1a1a1a': 'var(--bg-card)', // dark mode 上下文
  '#0d0d0d': 'var(--bg-primary)', // dark mode 上下文
}

/**
 * 文字色映射（color 属性专用）
 */
export const TEXT_COLOR_TOKEN_MAP: Record<string, string> = {
  '#ffffff': 'var(--text-inverse)',
  '#fff': 'var(--text-inverse)',
  '#1a1a1a': 'var(--text-primary)',
  '#333333': 'var(--text-primary)',
  '#333': 'var(--text-primary)',
  '#666666': 'var(--text-secondary)',
  '#666': 'var(--text-secondary)',
  '#999999': 'var(--text-tertiary)',
  '#999': 'var(--text-tertiary)',
  '#cccccc': 'var(--text-disabled)',
  '#ccc': 'var(--text-disabled)',
}

/**
 * 边框色映射（border-color 属性专用）
 */
export const BORDER_COLOR_TOKEN_MAP: Record<string, string> = {
  '#e5e5e5': 'var(--border-color)',
  '#d0d0d0': 'var(--border-dark)',
  '#333333': 'var(--border-color)', // dark mode
  '#f0f0f0': 'var(--border-color)',
  '#f5f5f5': 'var(--border-color)',
}

/**
 * @deprecated 使用 ACCENT_COLOR_TOKEN_MAP / BG_COLOR_TOKEN_MAP / TEXT_COLOR_TOKEN_MAP / BORDER_COLOR_TOKEN_MAP 代替
 *
 * 保留向后兼容的合并映射表。注意: 由于 JS 对象重复键特性，
 * 此表中同键冲突时后者覆盖前者，以下顺序已调整为最常用语义优先。
 * 新代码请使用按上下文分离的映射表。
 */
export const COLOR_TOKEN_MAP: Record<string, string> = {
  ...ACCENT_COLOR_TOKEN_MAP,
  // 背景色和文字色冲突项: 优先文字语义（更高频使用场景）
  ...TEXT_COLOR_TOKEN_MAP,
  ...BG_COLOR_TOKEN_MAP,
  ...BORDER_COLOR_TOKEN_MAP,
}

/**
 * 圆角硬编码 → token 映射
 */
export const RADIUS_TOKEN_MAP: Record<string, string> = {
  '4rpx': 'var(--radius-xs)',
  '8rpx': 'var(--radius-sm)',
  '12rpx': 'var(--radius-md)',
  '16rpx': 'var(--radius-lg)',
  '24rpx': 'var(--radius-xl)',
  '44rpx': 'var(--radius-full)',
  '50%': 'var(--radius-full)',
  '9999rpx': 'var(--radius-full)',
}

/**
 * 字号硬编码 → token 映射
 */
export const FONT_SIZE_TOKEN_MAP: Record<string, string> = {
  '20rpx': 'var(--font-xs)',
  '22rpx': 'var(--font-xs)', // 近似
  '24rpx': 'var(--font-sm)',
  '26rpx': 'var(--font-sm)', // 近似
  '28rpx': 'var(--font-md)',
  '30rpx': 'var(--font-md)', // 近似
  '32rpx': 'var(--font-lg)',
  '36rpx': 'var(--font-xl)',
  '48rpx': 'var(--font-2xl)',
  '56rpx': 'var(--font-2xl)', // 近似
  '72rpx': 'var(--font-3xl)',
}

/**
 * 间距硬编码 → token 映射
 */
export const SPACE_TOKEN_MAP: Record<string, string> = {
  '8rpx': 'var(--space-xs)',
  '16rpx': 'var(--space-sm)',
  '20rpx': 'var(--space-sm)', // 近似
  '24rpx': 'var(--space-md)',
  '32rpx': 'var(--space-lg)',
  '40rpx': 'var(--space-lg)', // 近似
  '48rpx': 'var(--space-xl)',
  '64rpx': 'var(--space-2xl)',
}

/**
 * 完整映射表（合并所有维度）
 * 注意: 此表合并了不同上下文的颜色映射，同键冲突时按合并顺序覆盖。
 * 精确替换请使用按上下文分离的映射表。
 */
export const FULL_TOKEN_MAP: Record<string, string> = {
  ...COLOR_TOKEN_MAP,
  ...RADIUS_TOKEN_MAP,
  ...FONT_SIZE_TOKEN_MAP,
  ...SPACE_TOKEN_MAP,
}

/**
 * 渐变色模板 → token 版本
 */
export const GRADIENT_TOKEN_MAP: Record<string, string> = {
  'linear-gradient(135deg, #4f46e5, #7c3aed)': 'linear-gradient(135deg, var(--accent), var(--secondary))',
  'linear-gradient(135deg, #4F46E5, #7C3AED)': 'linear-gradient(135deg, var(--accent), var(--secondary))',
  'linear-gradient(135deg, #6366F1, #818CF8)': 'linear-gradient(135deg, var(--accent-light), var(--accent-light))',
}
