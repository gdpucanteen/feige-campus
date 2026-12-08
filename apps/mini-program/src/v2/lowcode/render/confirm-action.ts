/**
 * 低代码按钮二次确认的宿主侧判定。
 *
 * 渲染层只把 confirmText 上抛，真正的弹窗由宿主平台执行：
 *  - 空文案 → 直接放行（老节点行为不变）；
 *  - 平台弹窗返回 false / 抛错 → 一律不执行（宁可少做，不能绕过确认）。
 */
import type { ActionPlatform } from '../action/action-executor'

export async function confirmAction(
  platform: Pick<ActionPlatform, 'showModal'>,
  title: string,
  confirmText: string | undefined,
): Promise<boolean> {
  if (!confirmText) return true
  return platform.showModal(title, confirmText).catch(() => false)
}
