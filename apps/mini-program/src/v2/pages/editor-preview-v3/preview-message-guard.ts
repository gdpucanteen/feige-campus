/**
 * P2-1 修复：低代码预览窗口消息的可信校验（小程序 H5 预览宿主侧）。
 *
 * 背景：`editor-preview-v3` 在 H5 下既可能被编辑器以同源 iframe 嵌入，也可能被同源 popup 打开；
 * 两种情形都会收到 `window.postMessage`。原实现只在 `window.opener` 存在时校验 source，
 * 无 opener 时不校验任何来源——任意页面只要拿到该窗口引用即可注入伪造 lowcode schema
 * （渲染任意内容/跳转），属于跨源消息注入面。
 *
 * 合法来源：与预览页**同源**的编辑器宿主（iframe parent / popup opener 均在部署上同源）。
 * 校验规则：origin 必须精确等于本页 origin；有 opener 时再校验 source===opener；
 * 无 opener（同源 iframe 嵌入）时由 origin 校验兜底。不改变消息协议与业务行为。
 */

export interface PreviewWindowMessageTrustOptions {
  expectedOrigin: string
  expectedSource?: Window | null
}

export function isTrustedPreviewWindowMessage(
  event: Pick<MessageEvent, 'origin' | 'source'>,
  options: PreviewWindowMessageTrustOptions,
): boolean {
  if (!options.expectedOrigin) return false
  if (event.origin !== options.expectedOrigin) return false
  if (options.expectedSource && event.source !== options.expectedSource) return false
  return true
}
