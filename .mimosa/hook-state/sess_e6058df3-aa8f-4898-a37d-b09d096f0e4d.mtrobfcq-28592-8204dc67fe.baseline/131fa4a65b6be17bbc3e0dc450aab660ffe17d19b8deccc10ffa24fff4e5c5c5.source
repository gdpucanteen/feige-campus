/**
 * RSA 加密工具 — BUG-347 修复
 *
 * 问题:
 *   login/index.vue 和 edu-system/index.vue 中各自重复定义了 rsaEncrypt 函数，
 *   违反 DRY 原则，且任何一处修复遗漏都会导致不一致。
 *
 * 方案:
 *   提取为公共工具函数，所有页面统一调用。
 *   RSA 公钥从后端 /v1/auth/public-key 动态获取（不再硬编码）。
 *   使用 RSA-OAEP + SHA-256（符合 OWASP 推荐）。
 *
 * 兼容性:
 *   - H5 环境: 使用 Web Crypto API (crypto.subtle)
 *   - 微信小程序环境: 不直接调用 RSA 加密 — 微信登录用 Taro.login() code，
 *     不需要前端加密；教务系统登录在小程序环境中降级为明文传输（通过 HTTPS 保护），
 *     或由后端提供专用的加密代理接口
 *
 * 使用方式:
 *   import { rsaEncrypt } from '@/utils/rsa'
 *   const encrypted = await rsaEncrypt(plainText)
 *   // 或传入已有的 publicKey 避免重复获取:
 *   const publicKey = await authApi.getPublicKey()
 *   const encrypted = await rsaEncrypt(plainText, publicKey)
 */

import Taro from '@tarojs/taro'
import { authApi } from '@/services/api'

// 公钥缓存（TTL 1小时，减少网络请求）
let _cachedPublicKey: string | null = null
let _cachedPublicKeyTime = 0
const PUBLIC_KEY_TTL = 60 * 60 * 1000 // 1小时

/**
 * 检测当前是否为 H5 环境（支持 Web Crypto API）
 */
function isH5Env(): boolean {
  try {
    return typeof crypto !== 'undefined' && typeof crypto.subtle !== 'undefined'
  } catch {
    return false
  }
}

/**
 * 检测当前是否为微信小程序环境
 */
function isWeAppEnv(): boolean {
  try {
    return Taro.getEnv() === Taro.ENV_TYPE.WEAPP
  } catch {
    return false
  }
}

/**
 * H5 环境下的 Base64 解码（替代 atob）
 */
function _atob(base64: string): string {
  if (typeof atob === 'function') {
    return atob(base64)
  }
  // 降级：手动解码 Base64
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'
  let result = ''
  let i = 0
  const cleaned = base64.replace(/[^A-Za-z0-9+/=]/g, '')
  while (i < cleaned.length) {
    const enc1 = chars.indexOf(cleaned.charAt(i++))
    const enc2 = chars.indexOf(cleaned.charAt(i++))
    const enc3 = chars.indexOf(cleaned.charAt(i++))
    const enc4 = chars.indexOf(cleaned.charAt(i++))
    const chr1 = (enc1 << 2) | (enc2 >> 4)
    const chr2 = ((enc2 & 15) << 4) | (enc3 >> 2)
    const chr3 = ((enc3 & 3) << 6) | enc4
    result += String.fromCharCode(chr1)
    if (enc3 !== 64) result += String.fromCharCode(chr2)
    if (enc4 !== 64) result += String.fromCharCode(chr3)
  }
  return result
}

/**
 * H5 环境下的 Base64 编码（替代 btoa）
 */
function _btoa(str: string): string {
  if (typeof btoa === 'function') {
    return btoa(str)
  }
  // 降级：手动编码 Base64
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'
  let result = ''
  let i = 0
  while (i < str.length) {
    const chr1 = str.charCodeAt(i++) & 0xFF
    const chr2 = i < str.length ? str.charCodeAt(i++) & 0xFF : NaN
    const chr3 = i < str.length ? str.charCodeAt(i++) & 0xFF : NaN
    const enc1 = chr1 >> 2
    const enc2 = ((chr1 & 3) << 4) | (isNaN(chr2) ? 0 : (chr2 >> 4))
    const enc3 = isNaN(chr2) ? 64 : (((chr2 & 15) << 2) | (isNaN(chr3) ? 0 : (chr3 >> 6)))
    const enc4 = isNaN(chr3) ? 64 : (chr3 & 63)
    result += chars.charAt(enc1) + chars.charAt(enc2)
    result += isNaN(chr2) ? '=' : chars.charAt(enc3)
    result += isNaN(chr3) ? '=' : chars.charAt(enc4)
  }
  return result
}

/**
 * H5 环境下的 UTF-8 编码（替代 TextEncoder）
 */
function _encodeUtf8(str: string): Uint8Array {
  if (typeof TextEncoder === 'function') {
    return new TextEncoder().encode(str)
  }
  // 降级：手动 UTF-8 编码
  const bytes: number[] = []
  for (let i = 0; i < str.length; i++) {
    const charCode = str.charCodeAt(i)
    if (charCode < 0x80) {
      bytes.push(charCode)
    } else if (charCode < 0x800) {
      bytes.push(0xC0 | (charCode >> 6), 0x80 | (charCode & 0x3F))
    } else if (charCode < 0xD800 || charCode >= 0xE000) {
      bytes.push(0xE0 | (charCode >> 12), 0x80 | ((charCode >> 6) & 0x3F), 0x80 | (charCode & 0x3F))
    } else {
      // Surrogate pair
      i++
      const surrogate = 0x10000 + ((charCode & 0x3FF) << 10) + (str.charCodeAt(i) & 0x3FF)
      bytes.push(
        0xF0 | (surrogate >> 18),
        0x80 | ((surrogate >> 12) & 0x3F),
        0x80 | ((surrogate >> 6) & 0x3F),
        0x80 | (surrogate & 0x3F),
      )
    }
  }
  return new Uint8Array(bytes)
}

/**
 * 获取 RSA 公钥（带缓存）
 * BUG-347修复: 公钥不再硬编码，从后端动态获取
 */
export async function getPublicKey(): Promise<string> {
  // 检查缓存是否有效
  if (_cachedPublicKey && Date.now() - _cachedPublicKeyTime < PUBLIC_KEY_TTL) {
    return _cachedPublicKey
  }

  const publicKey = await authApi.getPublicKey() as string
  if (!publicKey) {
    throw new Error('获取RSA公钥失败')
  }

  _cachedPublicKey = publicKey
  _cachedPublicKeyTime = Date.now()
  return publicKey
}

/**
 * 清除公钥缓存（登出时调用）
 */
export function clearPublicKeyCache(): void {
  _cachedPublicKey = null
  _cachedPublicKeyTime = 0
}

/**
 * RSA-OAEP 加密
 *
 * 将明文使用 RSA-OAEP + SHA-256 加密，返回 Base64 编码的密文。
 *
 * 环境兼容:
 *   - H5: 使用 Web Crypto API (crypto.subtle) 进行 RSA-OAEP 加密
 *   - 微信小程序: crypto.subtle 不可用，降级返回明文（依赖 HTTPS 保护传输）
 *     微信小程序登录使用 Taro.login() code，不需要前端 RSA 加密
 *
 * @param plainText 待加密的明文
 * @param publicKeyBase64 可选，Base64 编码的 SPKI 格式公钥。如不提供则从后端获取。
 * @returns Base64 编码的加密结果（H5）或明文（小程序降级）
 */
export async function rsaEncrypt(plainText: string, publicKeyBase64?: string): Promise<string> {
  // 微信小程序环境: crypto.subtle 不可用，降级处理
  // 微信小程序登录使用 Taro.login() code，不经过此函数
  // 教务系统密码在小程序中通过 HTTPS 传输保护，后端可选择性解密
  if (isWeAppEnv() && !isH5Env()) {
    // 小程序环境: 返回 Base64 编码的明文作为降级方案
    // 后端需检测是否为 Base64 编码的明文（非 RSA 密文长度）来决定是否解密
    // BUG-C修复: 替换已废弃的 unescape(encodeURIComponent()) 为 TextEncoder
    const _bytes = new TextEncoder().encode(plainText)
    let _binary = ''
    _bytes.forEach(b => { _binary += String.fromCharCode(b) })
    return _btoa(_binary)
  }

  const publicKey = publicKeyBase64 || await getPublicKey()

  // 将 base64 公钥转为 ArrayBuffer
  const binaryString = _atob(publicKey)
  const bytes = new Uint8Array(binaryString.length)
  for (let i = 0; i < binaryString.length; i++) {
    bytes[i] = binaryString.charCodeAt(i)
  }

  // 导入公钥 (SPKI 格式) — 使用 Web Crypto API
  const cryptoKey = await crypto.subtle.importKey(
    'spki',
    bytes.buffer,
    { name: 'RSA-OAEP', hash: 'SHA-256' },
    false,
    ['encrypt'],
  )

  // 加密
  const encoded = _encodeUtf8(plainText)
  const encrypted = await crypto.subtle.encrypt(
    { name: 'RSA-OAEP' },
    cryptoKey,
    encoded,
  )

  // 转为 base64
  const encryptedBytes = new Uint8Array(encrypted)
  let result = ''
  for (let i = 0; i < encryptedBytes.length; i++) {
    result += String.fromCharCode(encryptedBytes[i])
  }
  return _btoa(result)
}
