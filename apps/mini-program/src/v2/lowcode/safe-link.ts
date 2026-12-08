/**
 * 低代码入口链接收窄（2026-11-22）。
 *
 * 快捷宫格的 entries[].link 来自后台运营配置，运行时不能把任意字符串直接交给
 * `Taro.navigateTo`：外链、协议、反斜杠、空白都可能在部分端上触发越权跳转或白屏。
 * 只放行站内绝对路径（/v2/... 或 /pages/...），其余返回 null，由调用方回落到
 * 节点级 tap 动作——配置写错时入口仍可点，只是不跳外链。
 */
export function safeMiniProgramLink(raw: unknown): string | null {
  const link = String(raw ?? '').trim()
  if (!link || link.length > 500) return null
  if (/\s|\\/.test(link)) return null
  if (/[a-z][a-z0-9+.-]*:\/\//i.test(link)) return null
  if (/^javascript:/i.test(link) || /^data:/i.test(link)) return null
  // 必须是以 /v2/ 或 /pages/ 开头的站内绝对路径；`//` 开头的协议相对 URL 一律拒绝。
  if (!/^\/(?:v2|pages)\//.test(link) || /^\//.test(link.slice(1))) return null
  return link
}

const IMAGE_SCHEME_RE = /^[a-z][a-z0-9+.-]*:/i
const MAX_IMAGE_SRC_LENGTH = 2048

/**
 * 低代码图片地址收窄（2026-11-28）。
 *
 * 图片 src 来自运营配置（轮播 slide.url、素材解析结果），运行时不能原样交给 `<image>`：
 * `data:` 可以是内联大图/追踪像素，`blob:`/`file:` 在部分端可读本地资源，协议相对 `//host`
 * 会把请求打到未登记域名。这里只放行 http(s) 与站内相对路径，其余一律返回 null，
 * 由调用方渲染失败占位（不静默塞一个空 src 触发整页加载）。
 */
export function safeImageSrc(raw: unknown): string | null {
  const src = String(raw ?? '').trim()
  if (!src || src.length > MAX_IMAGE_SRC_LENGTH) return null
  if (/\s|\\/.test(src)) return null
  // `//host/x` 是协议相对地址，会跟随页面协议打到任意域名，拒绝。
  if (src.startsWith('//')) return null
  if (IMAGE_SCHEME_RE.test(src)) {
    return /^https?:\/\//i.test(src) ? src : null
  }
  // 无 scheme：站内相对路径（含小程序包内静态资源）放行。
  return src
}
