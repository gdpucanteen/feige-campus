/**
 * V2 媒体直传编排（小程序端）。
 *
 * /api/v2/media 的完整流程是三步：createMedia 拿短时效 uploadUrl → 客户端把字节
 * PUT 到对象存储直传地址 → completeMediaUpload 触发服务端复核。此前的缺口是
 * 没有任何页面执行后两步，导致发布图片/认证材料/送达凭证全链不可用。
 *
 * 学生认证（/verifications）返回的是"一次性上传槽"，不属于 /media 体系，
 * 但同样是对一个直传 URL PUT 字节——复用 putBytesToUploadUrl 原语。
 *
 * 校验和：契约要求 checksumSha256（64 位十六进制）。小程序运行时没有
 * WebCrypto/Node crypto，这里内置纯 TS SHA-256（仅用于 ≤1GB 的媒体文件，
 * 分块处理无必要）。
 */
import Taro from '@tarojs/taro'
import { createMedia, completeMediaUpload } from './content'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
export type MediaRecord = Schemas['Media']
export type MediaPurpose = Schemas['MediaCreateRequest']['purpose']

// ==================== SHA-256（纯 TS，无依赖） ====================

const SHA_K = new Uint32Array([
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
])

function rotr(x: number, n: number): number {
  return ((x >>> n) | (x << (32 - n))) >>> 0
}

export function sha256Hex(input: ArrayBuffer | Uint8Array): string {
  const data = input instanceof Uint8Array ? input : new Uint8Array(input)
  const byteLen = data.length
  const padded = new Uint8Array((((byteLen + 8) >> 6) + 1) << 6)
  padded.set(data)
  padded[byteLen] = 0x80
  const view = new DataView(padded.buffer)
  // 比特长度 = 字节数 × 8，写进末尾 8 字节（高 32 位在前）
  view.setUint32(padded.length - 8, Math.floor(byteLen / 536870912))
  view.setUint32(padded.length - 4, (byteLen << 3) >>> 0)

  let h0 = 0x6a09e667, h1 = 0xbb67ae85, h2 = 0x3c6ef372, h3 = 0xa54ff53a
  let h4 = 0x510e527f, h5 = 0x9b05688c, h6 = 0x1f83d9ab, h7 = 0x5be0cd19
  const w = new Uint32Array(64)

  for (let offset = 0; offset < padded.length; offset += 64) {
    for (let i = 0; i < 16; i++) w[i] = view.getUint32(offset + i * 4)
    for (let i = 16; i < 64; i++) {
      const s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >>> 3)
      const s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >>> 10)
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0
    }
    let a = h0, b = h1, c = h2, d = h3, e = h4, f = h5, g = h6, h = h7
    for (let i = 0; i < 64; i++) {
      const S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25)
      const ch = (e & f) ^ (~e & g)
      const t1 = (h + S1 + ch + SHA_K[i] + w[i]) >>> 0
      const S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22)
      const maj = (a & b) ^ (a & c) ^ (b & c)
      const t2 = (S0 + maj) >>> 0
      h = g; g = f; f = e; e = (d + t1) >>> 0
      d = c; c = b; b = a; a = (t1 + t2) >>> 0
    }
    h0 = (h0 + a) >>> 0; h1 = (h1 + b) >>> 0; h2 = (h2 + c) >>> 0; h3 = (h3 + d) >>> 0
    h4 = (h4 + e) >>> 0; h5 = (h5 + f) >>> 0; h6 = (h6 + g) >>> 0; h7 = (h7 + h) >>> 0
  }
  return [h0, h1, h2, h3, h4, h5, h6, h7].map((x) => x.toString(16).padStart(8, '0')).join('')
}

// ==================== 文件读取与直传 ====================

const MIME_BY_EXT: Record<string, string> = {
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  png: 'image/png',
  gif: 'image/gif',
  webp: 'image/webp',
  heic: 'image/heic',
  pdf: 'application/pdf',
}

export function guessMimeType(pathOrName: string): string {
  const dot = pathOrName.lastIndexOf('.')
  const ext = dot >= 0 ? pathOrName.slice(dot + 1).toLowerCase() : ''
  return MIME_BY_EXT[ext] ?? 'application/octet-stream'
}

export function fileNameFromPath(path: string): string {
  const slash = path.lastIndexOf('/')
  return slash >= 0 ? path.slice(slash + 1) : path
}

export function readFileBytes(filePath: string): Promise<ArrayBuffer> {
  return new Promise((resolve, reject) => {
    const fs = Taro.getFileSystemManager?.()
    if (!fs) {
      reject(new Error('当前环境不支持文件读取'))
      return
    }
    fs.readFile({
      filePath,
      success: (res) => resolve(res.data as ArrayBuffer),
      fail: (err) => reject(new Error(`读取文件失败：${err?.errMsg ?? '未知原因'}`)),
    })
  })
}

/** 把字节 PUT 到直传地址（对象存储签名 URL，短时效；非 2xx 视为失败）。 */
export async function putBytesToUploadUrl(uploadUrl: string, bytes: ArrayBuffer, mimeType: string): Promise<void> {
  const result = (await Taro.request({
    url: uploadUrl,
    method: 'PUT',
    data: bytes,
    header: { 'Content-Type': mimeType },
    timeout: 60000,
  })) as { statusCode?: number }
  const status = result?.statusCode ?? 0
  if (status < 200 || status >= 300) {
    throw new Error(`直传失败（HTTP ${status}），请重试`)
  }
}

export type UploadMediaInput = {
  filePath: string
  purpose: MediaPurpose
  fileName?: string
  mimeType?: string
  width?: number
  height?: number
}

/**
 * 完整媒体上传：createMedia → PUT 直传 → completeMediaUpload。
 * 返回完成复核受理后的 Media 记录（state 通常为 UPLOADED/SCANNING，最终
 * AVAILABLE/REJECTED 以服务端复核为准，调用方不应假定拿到即AVAILABLE）。
 */
export async function uploadMediaFile(input: UploadMediaInput, options?: { idempotencyKey?: string }): Promise<MediaRecord> {
  const bytes = await readFileBytes(input.filePath)
  if (bytes.byteLength === 0) throw new Error('文件内容为空，无法上传')
  if (bytes.byteLength > 1073741824) throw new Error('文件超过 1GB 上限')

  const fileName = input.fileName ?? fileNameFromPath(input.filePath)
  const mimeType = input.mimeType ?? guessMimeType(fileName)
  const created = await createMedia(
    {
      fileName,
      mimeType,
      sizeBytes: bytes.byteLength,
      checksumSha256: sha256Hex(bytes),
      purpose: input.purpose,
      ...(input.width !== undefined ? { width: input.width } : {}),
      ...(input.height !== undefined ? { height: input.height } : {}),
    },
    options,
  )
  if (!created.uploadUrl) {
    throw new Error('服务端未返回直传地址，上传中止')
  }
  await putBytesToUploadUrl(created.uploadUrl, bytes, mimeType)
  return completeMediaUpload(created.id, options)
}
