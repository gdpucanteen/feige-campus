/**
 * 低代码节点视图计算（阶段二，纯函数便于双端一致测试）。
 *
 * 分发规则：
 *  - 未登记类型 → unknown-type（渲染受控占位并上报，不允许静默空白）；
 *  - 版本不兼容 → version-incompatible（同上）；
 *  - props 违反组件 manifest propsSchema → invalid-props（同上）；
 *  - 已登记但运行时未实现 → not-implemented（按 manifest fallback 降级并上报）。
 * 实现状态由 IMPLEMENTED_COMPONENT_TYPES 显式登记，不靠运行时猜测。
 */
import type { components } from '@api-schema'
import {
  resolveComponent,
  validateAgainstLowcodeJsonSchema,
  type LowcodeComponentManifest,
} from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import type { LowcodeSchemaIssue } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'
import { normalizeLowcodeStyle } from './normalize-style'
import type { LowcodeThemeTokens } from './tokens'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

/** 阶段二已落地的运行时组件；其余登记组件按 manifest fallback 降级。 */
export const IMPLEMENTED_COMPONENT_TYPES: ReadonlySet<string> = new Set([
  'container', 'text', 'rich-text', 'image', 'icon', 'badge', 'button', 'divider', 'spacer',
  'repeat-container',
  'stack', 'row', 'grid', 'card', 'tabs', 'collapse', 'swiper-banner',
  'data-list', 'data-card', 'empty-state', 'loading-state', 'error-state', 'load-more', 'wallet-ledger-list', 'feedback-thread-list', 'invite-tier-list', 'help-faq-list', 'errand-order-card', 'secondhand-order-card', 'rider-onboarding-card',
  'activity-entry', 'activity-countdown', 'signup-entry', 'product-info', 'product-gallery',
  'product-purchase-entry', 'login-gate', 'native-order-status',
  // 页面壳族（3.3）：顶栏/底栏/轮播/快捷入口/运营位/公告条
  'page-header', 'page-footer', 'banner-carousel', 'quick-entry-grid', 'operation-slot', 'notice-bar',
  // 业务展示族（3.4）：帖子卡片/订单卡片/用户卡片/话题标签/统计行/价格标签/状态胶囊
  'post-card', 'order-card', 'user-card', 'topic-chip', 'stats-row', 'price-tag', 'status-pill',
  // 表单族：输入框/表单按钮/地址选择器
  'form-input', 'form-button', 'address-picker',
  // 设置控件族：开关行/单选组（设置页低代码化）
  'switch-row', 'radio-group',
  // 设置页语义区块：外观/通知/协议/账号，低代码只管排版样式，原生执行器管行为
  'settings-appearance', 'settings-notification', 'settings-consent', 'settings-account',
])

export type LowcodeNodeViewStatus =
  | 'ok'
  | 'unknown-type'
  | 'version-incompatible'
  | 'invalid-props'
  | 'not-implemented'

export interface LowcodeNodeView {
  status: LowcodeNodeViewStatus
  manifest?: LowcodeComponentManifest
  propsIssues: LowcodeSchemaIssue[]
  style: Record<string, string>
  styleIssues: string[]
  /** root 上的 tap/long-press 对应的 actionId（button 自管，不在 root）。 */
  rootTapActionId?: string
  rootLongPressActionId?: string
}

/** 单个节点 props 的 JSON Schema 属性表；未登记/版本不符时返回 undefined。 */
export function propSchemaForNode(node: LowcodeComponentNode): Record<string, unknown> | undefined {
  const resolution = resolveComponent(String(node.componentType), node.componentVersion)
  if (resolution.status !== 'ok') return undefined
  return resolution.manifest.propsSchema.properties as Record<string, unknown> | undefined
}

export function computeNodeView(node: LowcodeComponentNode, theme: LowcodeThemeTokens | undefined): LowcodeNodeView {  const resolution = resolveComponent(String(node.componentType), node.componentVersion)
  if (resolution.status === 'unknown-type') {
    return { status: 'unknown-type', propsIssues: [], style: {}, styleIssues: [] }
  }
  if (resolution.status === 'version-incompatible') {
    return { status: 'version-incompatible', propsIssues: [], style: {}, styleIssues: [] }
  }
  const manifest = resolution.manifest
  const propsIssues: LowcodeSchemaIssue[] = []
  if (node.props !== undefined) {
    validateAgainstLowcodeJsonSchema(node.props, manifest.propsSchema, 'props', propsIssues)
  }
  if (propsIssues.length > 0) {
    return { status: 'invalid-props', manifest, propsIssues, style: {}, styleIssues: [] }
  }
  const normalized = normalizeLowcodeStyle(node.style, theme)
  const events = (node.events ?? []) as readonly { event: string; actionId: string }[]
  const view: LowcodeNodeView = {
    status: 'ok',
    manifest,
    propsIssues,
    style: normalized.style,
    styleIssues: normalized.issues,
  }
  if (node.componentType !== 'button') {
    view.rootTapActionId = events.find((e) => e.event === 'tap')?.actionId
    view.rootLongPressActionId = events.find((e) => e.event === 'long-press')?.actionId
  }
  if (!IMPLEMENTED_COMPONENT_TYPES.has(String(node.componentType))) {
    return { ...view, status: 'not-implemented' }
  }
  return view
}
