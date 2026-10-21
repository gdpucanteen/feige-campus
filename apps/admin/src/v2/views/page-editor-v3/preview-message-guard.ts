/**
 * P2-1 修复：低代码预览窗口消息的可信校验（管理端编辑器接收侧）。
 *
 * 背景：页面编辑器既通过同源 iframe 画布、也通过 popup 预览与预览页通信。
 * - BroadcastChannel 天然同源，无需 origin 校验；
 * - `window.postMessage` 跨文档通道必须在**接收侧**校验 `event.origin`，否则任意
 *   （可拿到本窗口引用的）页面都能向编辑器推送伪造的 canvas 消息（insert/resize/move/tap），
 *   篡改编辑中的页面文档。
 *
 * 合法来源：编辑器自己打开的预览窗口/同源 iframe（`/editor-preview-v3`，与编辑器同源）。
 * 发送侧 targetOrigin 已在 preview-sync 中固定为精确 origin（`window.location.origin`），
 * 本 helper 只负责接收侧：origin 必须精确匹配；能拿到期望窗口句柄时再校验 source。
 * 不改变消息协议与业务行为：仅过滤不可信事件。
 */

export interface PreviewMessageTrustOptions {
  /** 期望的 origin（精确匹配）。空串=false（拒绝一切，避免"未配置即放行"）。 */
  expectedOrigin: string
  /** 期望的消息来源窗口；null/undefined 表示当前拿不到句柄（如 noopener popup），此时只校验 origin。 */
  expectedSource?: Window | null
}

export function isTrustedPreviewMessageEvent(
  event: Pick<MessageEvent, 'origin' | 'source'>,
  options: PreviewMessageTrustOptions,
): boolean {
  if (!options.expectedOrigin) return false
  if (event.origin !== options.expectedOrigin) return false
  if (options.expectedSource && event.source !== options.expectedSource) return false
  return true
}

/** 解析预览消息的目标 origin：显式传入优先，否则用当前页面 origin；绝不返回 '*'。 */
export function resolvePreviewTargetOrigin(explicit?: string): string {
  if (explicit) return explicit
  return typeof window !== 'undefined' && window.location ? window.location.origin : ''
}
