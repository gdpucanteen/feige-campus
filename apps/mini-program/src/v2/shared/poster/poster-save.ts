/**
 * 海报保存流程共享（方向 A · 2026-10-28）。
 *
 * <p>weapp：canvas 2d 节点 → canvasToTempFilePath 临时图 → saveImageToPhotosAlbum 存相册；
 * 相册权限被拒（auth deny）如实 toast「需要相册权限」，不伪装成功。
 * H5：data URL → <a download> 触发下载。
 *
 * <p>文案由调用方注入（各页 i18n 实例），本文件不 import i18n。
 */
import Taro from '@tarojs/taro'

/** 保存流程文案（weapp 存相册三件套）。 */
export interface PosterSaveTexts {
  /** 成功 toast：「海报已保存到相册」 */
  saved: string
  /** 失败 toast（含相册权限拒绝）：「保存失败（需要相册权限）」 */
  saveFailed: string
}

/**
 * weapp：canvas 节点导出临时图并存相册。
 * 可观测行为与 feed 既有实现一致（index.weapp.spec.ts 锁定）：
 * canvasToTempFilePath({canvas, fileType:'png'}) → saveImageToPhotosAlbum({filePath}) → 成功/失败 toast。
 */
export function saveWeappCanvasPoster(canvasNode: unknown, texts: PosterSaveTexts): Promise<void> {
  return Taro.canvasToTempFilePath({ canvas: canvasNode, fileType: 'png' } as never)
    .then((out) => Taro.saveImageToPhotosAlbum({ filePath: out.tempFilePath }))
    .then(() => Taro.showToast({ title: texts.saved, icon: 'none' }))
    .then(() => undefined)
    .catch(() => Taro.showToast({ title: texts.saveFailed, icon: 'none' }))
    .then(() => undefined)
}

/** H5：data URL 转 <a download> 触发下载（weapp 无 document，调用方先判环境）。 */
export function downloadH5Poster(dataUrl: string, filename: string, savedToast: string): void {
  if (!dataUrl || typeof document === 'undefined') return
  const a = document.createElement('a')
  a.href = dataUrl
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  Taro.showToast({ title: savedToast, icon: 'none' })
}
