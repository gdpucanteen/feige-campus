/**
 * 设备身份（Admin 端）：`deviceId` + `deviceFingerprint`。
 *
 * <p style="display:none">服务端 {@code DeviceSession#sameDevice} 在刷新时比对"与签发时同一个
 * deviceId 且同一个指纹"，不匹配就撤销整条 refresh 会话族（防令牌被搬用）。所以这两个值必须
 * 稳定且由**同一个来源**供给：登录一处算、刷新另一处算，浏览器标签一开一关就会把自己踢下线。</p>
 *
 * <p>与小程序版（{@code apps/mini-program/src/v2/services/api/device.ts}）同一套约定，
 * 差别只有存储：这里用 localStorage，指纹取浏览器上稳定的可见字段。</p>
 */

const DEVICE_ID_KEY = 'v2_device_id'
const DEVICE_FINGERPRINT_KEY = 'v2_device_fingerprint'

export interface DeviceIdentity {
  deviceId(): string
  deviceFingerprint(): string
}

function webStorage(): Storage | null {
  try {
    const value = globalThis.localStorage
    return typeof value !== 'undefined' && typeof value?.getItem === 'function' ? value : null
  } catch {
    // 隐私模式下访问 localStorage 会直接抛：拿不到存储时退到"本次会话内稳定"的内存值。
    return null
  }
}

const memoryFallback = new Map<string, string>()

function read(key: string): string | null {
  const store = webStorage()
  if (store) {
    const value = store.getItem(key)
    return typeof value === 'string' && value.length > 0 ? value : null
  }
  return memoryFallback.get(key) ?? null
}

function write(key: string, value: string): void {
  const store = webStorage()
  if (store) store.setItem(key, value)
  else memoryFallback.set(key, value)
}

function randomHex(): string {
  const bytes = new Uint8Array(16)
  const crypto = globalThis.crypto
  if (typeof crypto?.getRandomValues === 'function') crypto.getRandomValues(bytes)
  else for (let i = 0; i < bytes.length; i += 1) bytes[i] = Math.floor(Math.random() * 256)
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
}

/** 只取浏览器上相对稳定的字段；UA 里的版本号会变，变了就当新设备（重新登录即可）。 */
function browserFingerprint(): string {
  const nav = globalThis.navigator
  const screenInfo = globalThis.screen
  return [nav?.userAgent, nav?.language, nav?.platform, screenInfo?.width, screenInfo?.height, screenInfo?.colorDepth]
    .map((part) => (part === undefined || part === null ? '' : String(part)))
    .join('|')
}

/** 32 位十六进制摘要：只做"同一台机器每次算出同一个值"，不承担密码学强度。 */
function digest(input: string): string {
  let h = 0xcbf29ce484222325n
  let g = 0x9e3779b97f4a7c15n
  for (let i = 0; i < input.length; i += 1) {
    h = ((h ^ BigInt(input.charCodeAt(i))) * 0x100000001b3n) & 0xffffffffffffffffn
    g = ((g ^ BigInt(input.charCodeAt(input.length - 1 - i) + 0x2f)) * 0x100000001b3n) & 0xffffffffffffffffn
  }
  return h.toString(16).padStart(16, '0') + g.toString(16).padStart(16, '0')
}

export function createWebDeviceIdentity(): DeviceIdentity {
  return {
    deviceId() {
      const existing = read(DEVICE_ID_KEY)
      if (existing) return existing
      const created = `dev-${randomHex()}`
      write(DEVICE_ID_KEY, created)
      return created
    },
    deviceFingerprint() {
      const existing = read(DEVICE_FINGERPRINT_KEY)
      if (existing) return existing
      const created = digest(browserFingerprint())
      write(DEVICE_FINGERPRINT_KEY, created)
      return created
    },
  }
}

export function createMemoryDeviceIdentity(deviceId = 'dev-admin-memory-0000000000000001', fingerprint = digest('memory')): DeviceIdentity {
  return {
    deviceId: () => deviceId,
    deviceFingerprint: () => fingerprint,
  }
}

let shared: DeviceIdentity | null = null

/** 进程内唯一默认实现：登录与刷新必须同源。 */
export function defaultDeviceIdentity(): DeviceIdentity {
  if (!shared) shared = createWebDeviceIdentity()
  return shared
}
