/**
 * 低代码页面根的主题 CSS 变量覆盖。
 *
 * 背景：主题 token 之前只落到根容器的 `background` / `color`，组件里大量
 * `var(--feige-surface)` / `var(--feige-text-secondary)` 仍读全局浅色令牌，
 * 选暗色就会出现“页面底黑、卡片白、卡片里浅字”的浅底浅字事故。
 *
 * 这里把主题 token 转成**限定在 `.lowcode-page` 子树内**的 `--feige-*` 覆盖，
 * 不碰全局 `:root`，因此不会污染其它原生页；历史页面即使 themeRef 指向已下架主题
 * 也能按原 token 解析。纯函数，便于单测与端侧复用。
 */

export interface LowcodeThemeStyleTokens {
  readonly [token: string]: string
}

/** token 名 → 设计令牌变量名。 */
const TOKEN_TO_VAR: Readonly<Record<string, string>> = {
  primary: '--feige-primary',
  text: '--feige-text',
  'text-secondary': '--feige-text-secondary',
  'text-tertiary': '--feige-text-tertiary',
  warning: '--feige-warning',
  success: '--feige-success',
  danger: '--feige-danger',
  background: '--feige-bg',
  border: '--feige-border',
  surface: '--feige-surface',
  cta: '--feige-accent',
}

/**
 * token 名 → `var(--feige-*)` 引用。
 *
 * 「跟随小程序皮肤」的页面不注入任何覆盖，但节点里显式写下的 `token:primary` 仍然要有值：
 * 直接回落成全局变量的引用，皮肤一换它跟着换，也不会在渲染报告里刷"token 未定义"。
 */
export function tokenCssVar(token: string): string | undefined {
  const cssVar = TOKEN_TO_VAR[token]
  return cssVar ? `var(${cssVar})` : undefined
}

/** #rgb/#rrggbb 的相对亮度（sRGB，0..1）；非法值返回 null。 */
function luminance(hex: string | undefined): number | null {
  if (!hex) return null
  const value = hex.trim().replace(/^#/, '')
  const expanded = value.length === 3
    ? value.split('').map((c) => c + c).join('')
    : value
  if (!/^[0-9a-fA-F]{6}$/.test(expanded)) return null
  const channels = [0, 2, 4].map((offset) => {
    const channel = parseInt(expanded.slice(offset, offset + 2), 16) / 255
    return channel <= 0.03928 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
}

/** 在给定底色上选可读的前景（黑或白），用于主色按钮/强调底。 */
function contrastOn(background: string | undefined): string {
  const bg = luminance(background)
  if (bg === null || bg === undefined) return '#ffffff'
  // 黑/白与任意底色的对比度取较高者；阈值 0.179 是 WCAG 的相对亮度分界。
  return bg > 0.179 ? '#000000' : '#ffffff'
}

/** #rrggbb → rgba(r,g,b,alpha)；非法值返回 null。 */
function tint(hex: string | undefined, alpha: number): string | null {
  if (!hex) return null
  const value = hex.trim().replace(/^#/, '')
  const expanded = value.length === 3
    ? value.split('').map((c) => c + c).join('')
    : value
  if (!/^[0-9a-fA-F]{6}$/.test(expanded)) return null
  const [r, g, b] = [0, 2, 4].map((i) => parseInt(expanded.slice(i, i + 2), 16))
  return `rgba(${r}, ${g}, ${b}, ${alpha})`
}

/**
 * 生成根节点内联样式：`background`/`color` 兼容小程序内联样式，
 * `--feige-*` 供子树组件消费。
 *
 * 空 token 表（「跟随小程序皮肤」）返回 undefined：一个变量都不写，子树直接消费全局
 * `--feige-*`。写成空对象会让调用方把 `background: undefined` 塞进内联样式，虽然 Vue
 * 会丢掉，但读代码的人分不清"没主题"和"主题为空"。
 */
export function lowcodeThemeCssVars(
  tokens: LowcodeThemeStyleTokens | null | undefined,
): Record<string, string> | undefined {
  if (!tokens) return undefined
  const style: Record<string, string> = {}
  for (const [token, value] of Object.entries(tokens)) {
    const cssVar = TOKEN_TO_VAR[token]
    if (cssVar && value) style[cssVar] = value
  }
  const background = tokens.background
  const text = tokens.text
  if (background) style.background = background
  if (text) style.color = text
  if (background) {
    const dark = (luminance(background) ?? 1) < 0.179
    // 三级面：卡片/输入/弱底都从主题 surface 派生，避免组件各写白底。
    if (tokens.surface) {
      style['--feige-surface-muted'] = tokens.surface
      style['--feige-bg-muted'] = tokens.surface
      style['--feige-field-bg'] = tokens.surface
    }
    if (tokens.border) {
      style['--feige-border-strong'] = tokens.border
      style['--feige-field-border'] = tokens.border
      style['--feige-hairline-strong'] = tokens.border
    }
    style['--feige-hairline'] = dark ? 'rgba(255, 255, 255, 0.15)' : 'rgba(0, 0, 0, 0.1)'
    style['--feige-primary-contrast'] = contrastOn(tokens.primary ?? tokens.cta ?? background)
    style['--feige-accent-contrast'] = style['--feige-primary-contrast']
    if (tokens['text-tertiary']) style['--feige-text-placeholder'] = tokens['text-tertiary']
    if (dark) {
      // 语义色软底：全局 --feige-*-bg 是浅色面，暗色页里会露出整块白底。
      // 用语义色自身做低透明度叠加，既保留语义又不破坏暗底。
      for (const [token, varName] of [
        ['warning', '--feige-warning-bg'],
        ['success', '--feige-success-bg'],
        ['danger', '--feige-danger-bg'],
        ['primary', '--feige-primary-soft'],
      ] as const) {
        const value = tint(tokens[token], 0.16)
        if (value) style[varName] = value
      }
    }
  }
  // 一个可识别 token 都没有 → 视同"无主题"，交给全局皮肤（不要塞空对象）。
  return Object.keys(style).length > 0 ? style : undefined
}
