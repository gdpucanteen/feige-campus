/**
 * 底栏主题兜底色——H5（`app.ts` 的 `applyNavTheme`）与 weapp（`custom-tab-bar` 的
 * `renderIcons`）**共用这一份**，不再各写一对字面量。
 *
 * 为什么值得抽出来：这两端各有一份「选中态/未选中态兜底色」，此前靠注释互相提醒
 * 「同值」。灰阶在 2026-11-11 从 `#999999/#777777` 抬到 tertiary 档时，就是两边分别改、
 * 靠人肉核对；只要有一端漏改，同一个用户在 H5 和真机上看到的是两种灰。
 *
 * 取值依据（都是实测过的对比度，不是审美）：
 * - `muted` = 灰阶 tertiary：`#767676`（白底 4.58）、`#878787`（`#101010` 底 5.26），过正文 4.5 线；
 *   旧的 `#999999` 2.86 / `#777777` 4.21 不合格。
 * - `foreground` = 选中态：`#101010` 白底 19.0、`#f5f5f7` 深底 17.4，与未选中拉开层级。
 *
 * 一致性由 `nav-theme.spec.ts` 兜住：它会去读 `design-tokens.scss`，确认 `muted` 仍然
 * 等于 tertiary 档——谁改了令牌没改这里（或反过来），用例直接红。
 */
export const NAV_THEME_COLORS = {
  light: { foreground: '#101010', muted: '#767676' },
  dark: { foreground: '#f5f5f7', muted: '#878787' },
} as const

export interface NavThemeColors {
  foreground: string
  muted: string
}

/** 按当前主题取兜底色；`dark` 由调用方决定（显式 data-theme 优先，否则跟随系统）。 */
export function navThemeColors(dark: boolean): NavThemeColors {
  return dark ? NAV_THEME_COLORS.dark : NAV_THEME_COLORS.light
}
