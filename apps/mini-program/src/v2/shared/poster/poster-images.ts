/**
 * 海报网络图加载共享（方向 A · 2026-10-28）。
 *
 * <p>weapp canvas 2d 不支持直接 drawImage 远程 URL：必须先 downloadFile 落本地临时路径，
 * 再 canvas.createImage() 加载。签名 URL（/media/{id}/download-url，分钟级 TTL）在
 * 「用户点开分享面板 → 立即下载」的秒级窗口内有效——海报是实时绘制，不受分享卡片
 * 签名 URL 过期限制（见 mini-poster-pm-audit-20261028.md §5）。
 *
 * <p>失败一律返回 null：调用方画灰底占位块，海报仍出，不阻塞存相册。
 */
import Taro from '@tarojs/taro'

/** url 为空/下载失败/状态码异常 → null（调用方降级占位）。 */
export async function downloadWeappPosterImage(url: string): Promise<string | null> {
  if (!url) return null
  try {
    const res = await Taro.downloadFile({ url })
    if (res.statusCode && res.statusCode >= 400) return null
    return res.tempFilePath || null
  } catch {
    return null
  }
}
