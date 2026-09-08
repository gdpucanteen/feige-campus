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
 *   - H5 环境: 使用 Web Crypto API (crypto.subtle) 进行 RSA-OAEP + SHA-256 加密
 *   - 微信小程序环境: crypto.subtle 不可用，使用 jsencrypt (JSEncrypt) 进行 RSA PKCS#1 v1.5 真实加密。
 *     后端 RsaUtils.decrypt 为双格式兼容实现（OAEP-SHA256 优先，PKCS#1 v1.5 回退），
 *     JSEncrypt 密文可被后端正常解密。
 *     BUG-3修复: 移除原"降级返回 Base64 明文"路径 — 后端对密码字段无条件 RSA 解密，
 *     明文/裸 Base64 必然触发"密码解密失败"，降级路径与后端解密契约不兼容。
 *
 * 使用方式:
 *   import { rsaEncrypt } from '@/utils/rsa'
 *   const encrypted = await rsaEncrypt(plainText)
 *   // 或传入已有的 publicKey 避免重复获取:
 *   const publicKey = await authApi.getPublicKey()
 *   const encrypted = await rsaEncrypt(plainText, publicKey)
 */

import Taro from '@tarojs/taro'
import { JSEncrypt } from 'jsencrypt'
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
 * 微信小程序环境的 RSA 加密（JSEncrypt / PKCS#1 v1.5）
 *
 * BUG-3修复: 替代原"返回 Base64 明文"降级路径。小程序环境无 Web Crypto，
 * 使用纯 JS 实现的 jsencrypt 做真实 RSA 加密；后端 RsaUtils.decrypt
 * 按 OAEP-SHA256 优先、PKCS#1 v1.5 回退的双格式解密，JSEncrypt 密文可正常解出。
 *
 * @param plainText 待加密明文
 * @param publicKeyBase64 Base64(SPKI) 格式公钥（后端 /v1/auth/public-key 下发，无 PEM 头也可解析）
 * @returns Base64 编码的 RSA 密文
 */
function encryptWithJSEncrypt(plainText: string, publicKeyBase64: string): string {
  const encryptor = new JSEncrypt()
  encryptor.setPublicKey(publicKeyBase64)
  const encrypted = encryptor.encrypt(plainText)
  if (!encrypted) {
    throw new Error('RSA 加密失败')
  }
  return encrypted
}

/**
 * RSA 加密（按环境自动选择实现）
 *
 * 将明文使用 RSA 加密，返回 Base64 编码的密文。
 *
 * 环境兼容:
 *   - H5: 使用 Web Crypto API (crypto.subtle) 进行 RSA-OAEP + SHA-256 加密
 *   - 微信小程序: crypto.subtle 不可用，使用 jsencrypt 进行 RSA PKCS#1 v1.5 真实加密
 *     （后端双格式解密兼容，无明文降级路径）
 *
 * @param plainText 待加密的明文
 * @param publicKeyBase64 可选，Base64 编码的 SPKI 格式公钥。如不提供则从后端获取。
 * @returns Base64 编码的加密结果
 */
export async function rsaEncrypt(plainText: string, publicKeyBase64?: string): Promise<string> {
  const publicKey = publicKeyBase64 || await getPublicKey()

  // 微信小程序环境: crypto.subtle 不可用，走 jsencrypt（PKCS#1 v1.5）真实加密
  if (isWeAppEnv() && !isH5Env()) {
    return encryptWithJSEncrypt(plainText, publicKey)
  }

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
