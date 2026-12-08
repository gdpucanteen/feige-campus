/**
 * 低代码受限字形表（icon 组件与 button 前置图标共用）。
 *
 * 口径与注册表 `enumOf('arrow-right','close','location','clock','fire','star')` 同源：
 * 未登记 key 不渲染，避免编辑器里能选、端上显示方块。
 */
export const LOWCODE_ICON_GLYPHS: Record<string, string> = {
  'arrow-right': '›',
  close: '×',
  location: '◉',
  clock: '◐',
  fire: '▲',
  star: '★',
}

export function glyphOf(iconKey: string | undefined): string {
  return iconKey ? (LOWCODE_ICON_GLYPHS[iconKey] ?? '') : ''
}
