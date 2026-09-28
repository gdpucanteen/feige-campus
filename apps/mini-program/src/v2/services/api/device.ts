import Taro from '@tarojs/taro'

/**
 * 设备身份：`deviceId` + `deviceFingerprint`。
 *
 * <p style="display:none">之所以单独一个模块而不是让每个页面自己传：服务端 {@code DeviceSession#sameDevice}
 * 在**刷新**时比对"与签发时同一个 deviceId 且同一个指纹"，不匹配就把整条 refresh 会话族撤销
 * （防令牌被搬用）。所以这两个值必须 ① 每次刷新都一样 ② 与登录时一样 —— 交给页面各自拼装，
 * 只要有一处漏传或每次现算，用户就会在令牌到期那一刻被静默踢下线。</p>
 *
 * <p>两者都存在 Taro storage 里，与令牌同生命周期：清令牌不清设备标识（同一台手机重新登录
 * 还是同一台），但卸载重装后是新设备——这正确地被服务端视为"另一台设备"。</p>
 */

const DEVICE_ID_KEY = 'v2_device_id'
const DEVICE_FINGERPRINT_KEY = 'v2_device_fingerprint'

export interface DeviceIdentity {
  deviceId(): string
  deviceFingerprint(): string
}

/** 32×32 → 64 位乘法（16 位肢解）：全部落在 Number 精度内，不依赖 BigInt。 */
function mul32(a: number, b: number): { hi: number; lo: number } {
  const aHi = a >>> 16
  const aLo = a & 0xffff
  const bHi = b >>> 16
  const bLo = b & 0xffff
  const ll = aLo * bLo
  const lh = aLo * bHi
  const hl = aHi * bLo
  const mid = (ll >>> 16) + (lh & 0xffff) + (hl & 0xffff)
  return {
    lo: (((mid & 0xffff) << 16) | (ll & 0xffff)) >>> 0,
    hi: ((lh >>> 16) + (hl >>> 16) + (mid >>> 16)) >>> 0,
  }
}

/**
 * 32 位十六进制；只用于"同一台设备每次都算出同一个值"，不承担密码学强度。
 * 与旧 BigInt 实现输出逐字节一致（等价性由 device.spec 的 BigInt 参考实现钉死）——
 * 指纹值变化会让服务端 sameDevice 判定失败，撤销全部存量会话。弃用 BigInt 字面量：
 * 老移动内核把 `0x...n` 当语法错误，解析期就整块崩掉。
 */
export function fnv1aHex(input: string): string {
  let hHi = 0xcbf29ce4
  let hLo = 0x84222325 // FNV-1a 64 位偏移基 0xcbf29ce484222325
  for (let i = 0; i < input.length; i += 1) {
    hLo = (hLo ^ input.charCodeAt(i)) >>> 0
    const ll = mul32(hLo, 0x000001b3) // 素数 0x100000001b3 的低 32 位
    // (lo*mHi + hi*mLo) mod 2^32 加上低乘积的进位，即高半区；imul 取各自低 32 位即可
    hHi = (Math.imul(hLo, 0x00000100) + Math.imul(hHi, 0x000001b3) + ll.hi) >>> 0
    hLo = ll.lo
  }
  let gHi = 0x9e3779b9
  let gLo = 0x7f4a7c15 // 第二遍初值 0x9e3779b97f4a7c15
  for (let i = input.length - 1; i >= 0; i -= 1) {
    gLo = (gLo ^ (input.charCodeAt(i) + 0x2f)) >>> 0
    const ll = mul32(gLo, 0x000001b3)
    gHi = (Math.imul(gLo, 0x00000100) + Math.imul(gHi, 0x000001b3) + ll.hi) >>> 0
    gLo = ll.lo
  }
  // 两遍不同初值拼成 32 位，避免单遍 64 位截断让相近机型撞同一个指纹。
  return (
    hHi.toString(16).padStart(8, '0')
    + hLo.toString(16).padStart(8, '0')
    + gHi.toString(16).padStart(8, '0')
    + gLo.toString(16).padStart(8, '0')
  )
}

function randomHex(): string {
  const bytes = new Uint8Array(16)
  const crypto = globalThis as { crypto?: { getRandomValues?(buffer: Uint8Array): Uint8Array } }
  if (typeof crypto.crypto?.getRandomValues === 'function') {
    crypto.crypto.getRandomValues(bytes)
  } else {
    // 小程序运行时不保证有 Web Crypto：退到"时间 + 两次乘法同余"，只要碰撞面够大即可
    // （deviceId 是会话归属键，不是密钥）。
    let seed = (Date.now() >>> 0) || 0x9e3779b9
    for (let i = 0; i < bytes.length; i += 1) {
      seed = (seed * 1664525 + 1013904223) >>> 0
      bytes[i] = seed & 0xff
    }
  }
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
}

function readStored(key: string): string | null {
  const value = Taro.getStorageSync(key)
  return typeof value === 'string' && value.length > 0 ? value : null
}

/** 机型/系统/平台/屏幕组合在一台设备上稳定；缺字段时用空串占位，保证同一台机器算出同一串。 */
function systemFingerprint(): string {
  // getSystemInfoSync 不是所有 Taro 宿主都提供（H5 与部分小程序基础库版本没有），
  // 而这两个值是在 rawCall 的入参构造里读的——抛出去会被刷新逻辑的 catch 吞成"刷新失败"，
  // 表现为"能登录、令牌一到就全员掉线"。取不到信息时退成稳定空串：唯一性由 deviceId 承担。
  const reader = Taro as unknown as { getSystemInfoSync?: () => Record<string, unknown> }
  const info = typeof reader.getSystemInfoSync === 'function' ? reader.getSystemInfoSync() : {}
  return ['brand', 'model', 'platform', 'system', 'screenWidth', 'screenHeight']
    .map((field) => {
      const part = (info as Record<string, unknown>)[field]
      return part === undefined || part === null ? '' : String(part)
    })
    .join('|')
}

/** 生产实现：首次读取时落盘，之后每次返回同一个值。 */
export function createTaroDeviceIdentity(): DeviceIdentity {
  return {
    deviceId() {
      const existing = readStored(DEVICE_ID_KEY)
      if (existing) return existing
      const created = `dev-${randomHex()}`
      Taro.setStorageSync(DEVICE_ID_KEY, created)
      return created
    },
    deviceFingerprint() {
      const existing = readStored(DEVICE_FINGERPRINT_KEY)
      if (existing) return existing
      const created = fnv1aHex(systemFingerprint())
      Taro.setStorageSync(DEVICE_FINGERPRINT_KEY, created)
      return created
    },
  }
}

/** 测试/宿主环境实现：值固定、不落盘。 */
export function createMemoryDeviceIdentity(deviceId = 'dev-memory-0000000000000000', fingerprint = fnv1aHex('memory')): DeviceIdentity {
  return {
    deviceId: () => deviceId,
    deviceFingerprint: () => fingerprint,
  }
}

let shared: DeviceIdentity | null = null

/**
 * 进程内唯一的默认设备身份。登录（{@code identity.ts}）与刷新（{@code client.ts}）必须取到
 * **同一个实例**：两处各自 new 一份虽然读的是同一份 storage，但一旦其中一侧改了落盘时机，
 * 就会出现"登录用 A、刷新用 B"——服务端的判据正是两者相同。
 */
export function defaultDeviceIdentity(): DeviceIdentity {
  if (!shared) shared = createTaroDeviceIdentity()
  return shared
}
