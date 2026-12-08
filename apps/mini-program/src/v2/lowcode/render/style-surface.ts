/**
 * 自带"铺满节点内层卡面"的组件类型。
 *
 * 这些组件内部又画了一张卡片/气泡，节点的背景/边框/圆角如果不路由到内层，
 * 就会被内层盖住。清单同时被 `LowcodeNode.vue` 与
 * `scripts/v2/audit-lowcode-style-consumption.mjs` 读取，避免两处漂移。
 */
export const INNER_CARD_SURFACE_COMPONENT_TYPES = new Set([
  'post-card',
  'order-card',
  'user-card',
  'notice-bar',
  'data-card',
])

/**
 * 内层卡面额外吃的外层样式键：逐边边框、逐角圆角、阴影。
 * 统一背景/边框/圆角已由各组件 props 承接，这里只补"无法用单个 props 表达"的部分，
 * 避免出现 "样式面板能设、内层卡面不认" 的 70 个覆盖键。
 */
export const INNER_CARD_EXTRA_STYLE_KEYS = [
  'box-shadow',
  'border-style',
  'border-top', 'border-right', 'border-bottom', 'border-left',
  'border-top-width', 'border-right-width', 'border-bottom-width', 'border-left-width',
  'border-top-color', 'border-right-color', 'border-bottom-color', 'border-left-color',
  'border-top-left-radius', 'border-top-right-radius',
  'border-bottom-left-radius', 'border-bottom-right-radius',
] as const
