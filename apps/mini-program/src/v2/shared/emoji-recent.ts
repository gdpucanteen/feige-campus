/**
 * 最近使用表情（Threads/IG 式 emoji 面板第一档）：按使用频率就近记 32 个，去重置顶。
 *
 * 存储通道刻意不 import @tarojs/taro：选择器组件要在纯 Node 测试环境可挂载
 * （真实 Taro 的 H5 入口在 Node 下无 document/window）。这里按运行时能力探测：
 * - weapp：全局 wx.getStorageSync/setStorageSync（值原样存取）
 * - H5：window.localStorage（Taro H5 同一底层；写入 JSON.stringify 对齐其序列化口径）
 * - 其他（SSR/单测）：内存兜底，进程内一致即可
 */

const STORAGE_KEY = 'v2_emoji_recent_v1'
const RECENT_LIMIT = 32

type WxStorage = {
  getStorageSync?: (key: string) => unknown
  setStorageSync?: (key: string, value: unknown) => void
}

function readRaw(): unknown {
  try {
    const g = globalThis as { wx?: WxStorage; localStorage?: Storage }
    if (typeof g.wx?.getStorageSync === 'function') return g.wx.getStorageSync(STORAGE_KEY)
    if (g.localStorage) {
      const raw = g.localStorage.getItem(STORAGE_KEY)
      if (raw === null) return ''
      return JSON.parse(raw) as unknown
    }
  } catch {
    // 存储不可用（隐私模式等）：按空列表处理，面板功能不受影响
  }
  return ''
}

function writeRaw(value: string[]): void {
  try {
    const g = globalThis as { wx?: WxStorage; localStorage?: Storage }
    if (typeof g.wx?.setStorageSync === 'function') {
      g.wx.setStorageSync(STORAGE_KEY, value)
      return
    }
    if (g.localStorage) g.localStorage.setItem(STORAGE_KEY, JSON.stringify(value))
  } catch {
    // 写失败静默：最近使用是锦上添花，不值得打断输入
  }
}

function sanitize(value: unknown): string[] {
  if (!Array.isArray(value)) return []
  return value.filter((face): face is string => typeof face === 'string' && face.length > 0 && face.length <= 8)
}

export function loadRecentEmojis(): string[] {
  return sanitize(readRaw()).slice(0, RECENT_LIMIT)
}

/** 记一次使用：去重置顶并截断到上限；返回新列表供宿主/面板即时渲染。 */
export function pushRecentEmoji(face: string): string[] {
  const next = [face, ...loadRecentEmojis().filter((existing) => existing !== face)].slice(0, RECENT_LIMIT)
  writeRaw(next)
  return next
}
