/**
 * 海报二维码来源解析（项3 · 双码策略，2026-10-28）。
 *
 * <p>优先小程序码（wxacode，GET /mini-program/wxacode?path=&scene=）：扫码直达小程序内帖子页。
 * 微信凭据未配置时后端 fail-closed 返回 503 CAPABILITY_NOT_CONFIGURED（不下发假图）；
 * 本层捕获 503 / 任何异常后降级为现有落地链接二维码，并由调用方如实提示——不假装成功。
 *
 * <p>本文件不 import i18n：文案由调用方 t() 注入。降级提示只在「真的请求过 wxacode 却失败」
 * 时弹出（degraded=true），避免每次海报都噪音。
 */
import Taro from '@tarojs/taro'
import { V2_BASE_URL } from '../../services/api/client'

/** wxacode 端点路径。 */
const WXACODE_PATH = '/api/v2/mini-program/wxacode'

/** 海报二维码来源解析结果。 */
export type PosterQrSource =
  | { kind: 'wxacode'; imageUrl: string }
  /** 降级链接二维码：调用方按现有 QRCode.create(link)/toDataURL(link) 绘制。 */
  | { kind: 'link' }

function accessToken(): string | null {
  try {
    const raw = Taro.getStorageSync('v2_access_token')
    return typeof raw === 'string' && raw ? raw : null
  } catch {
    return null
  }
}

/**
 * 请求 wxacode PNG。weapp 用 downloadFile（带 Authorization），H5 用 fetch（带 Authorization）。
 * 200 → 返回可 drawImage 的本地/对象 URL；503（未配置）或任何异常 → null（调用方降级链接码）。
 */
async function fetchWxacodeImage(path: string, scene: string): Promise<string | null> {
  const token = accessToken()
  if (!token) return null
  const url = `${V2_BASE_URL}${WXACODE_PATH}?path=${encodeURIComponent(path)}&scene=${encodeURIComponent(scene)}`
  try {
    if (typeof Taro.downloadFile === 'function' && process.env.TARO_ENV === 'weapp') {
      const res = await Taro.downloadFile({ url, header: { Authorization: `Bearer ${token}` } })
      if (res.statusCode === 200 && res.tempFilePath) return res.tempFilePath
      // 503 CAPABILITY_NOT_CONFIGURED / 其他失败 → 降级
      return null
    }
    // H5：fetch blob → object URL
    const resp = await fetch(url, { headers: { Authorization: `Bearer ${token}` } })
    if (!resp.ok) return null
    const blob = await resp.blob()
    return URL.createObjectURL(blob)
  } catch {
    return null
  }
}

/**
 * 解析海报二维码来源。
 * 请求 wxacode：成功返回图片 URL；503 未配置 / 异常 / 未登录 → 降级 link，degraded=true。
 */
export async function resolvePosterQrSource(args: {
  /** 落地链接（降级二维码内容）。 */
  link: string
  /** 小程序页面路径（wxacode page）。 */
  pagePath: string
}): Promise<{ source: PosterQrSource; degraded: boolean }> {
  // scene 上限 32 字符（微信硬约束）：帖子 ID 截断传入，扫码端自行解析完整路径。
  const scene = args.pagePath.replace(/^\//, '').slice(0, 32)
  const imageUrl = await fetchWxacodeImage(args.pagePath, scene)
  if (imageUrl) {
    return { source: { kind: 'wxacode', imageUrl } satisfies PosterQrSource, degraded: false }
  }
  const source: PosterQrSource = { kind: 'link' }
  return { source, degraded: true }
}
