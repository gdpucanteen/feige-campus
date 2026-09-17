/**
 * OSS 图片 URL 压缩参数工具
 *
 * 统一为阿里云 OSS 图片追加 `x-oss-process` 处理参数（缩放/质量/webp），
 * 列表/网格/头像等场景显著降低流量与解码开销。
 *
 * 设计约束（与 PostCard 原实现一致）:
 *  - 仅改写 aliyuncs.com 及其子域（精确后缀匹配，避免 "cross"/"loss" 等子串误判）
 *  - 非 OSS 地址（本地临时文件/第三方 CDN）原样返回
 *  - 已带 query 的 URL 用 & 追加，防止覆盖签名参数导致 403
 */

const OSS_HOST_SUFFIX = '.aliyuncs.com'

export interface OssImageOptions {
  /** 目标宽度（px，短边适配） */
  width?: number
  /** 目标高度（px，可选；缺省按宽度等比） */
  height?: number
  /** 质量 0-100，默认 80 */
  quality?: number
}

/**
 * 为 OSS 图片 URL 追加压缩参数；非 OSS 地址原样返回。
 * @example ossImage(url)           // w_300,q_80,webp（列表默认）
 * @example ossImage(url, 750)      // 详情页大图
 * @example ossImage(url, 96, 96)   // 头像
 */
export function ossImage(url: string | undefined | null, width = 300, height?: number, quality = 80): string {
  if (!url) return ''
  const hostMatch = url.match(/^https?:\/\/([^/?#]+)/i)
  if (!hostMatch) return url
  const host = hostMatch[1].toLowerCase()
  const isOssHost = host === 'aliyuncs.com' || host.endsWith(OSS_HOST_SUFFIX)
  if (!isOssHost) return url

  const resize = height
    ? `image/resize,w_${width},h_${height}/quality,q_${quality}/format,webp`
    : `image/resize,w_${width}/quality,q_${quality}/format,webp`
  const sep = url.includes('?') ? '&' : '?'
  return `${url}${sep}x-oss-process=${resize}`
}
