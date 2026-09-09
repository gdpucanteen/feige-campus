/**
 * 渲染器共享逻辑 — 提取自原 index.vue 的辅助函数
 * 供所有 renderer 子组件使用
 */
import Taro from '@tarojs/taro'

export type StyleObj = Record<string, string | number | undefined>
export type I18nFn = (key: string) => string

/** Normalize values from legacy page schemas before doing CSS arithmetic. */
export function toNumber(value: unknown, fallback: number): number {
  if (typeof value === 'number') return Number.isFinite(value) ? value : fallback
  if (typeof value !== 'string' || value.trim() === '') return fallback
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : fallback
}

export function toPositiveInt(value: unknown, fallback: number, max: number): number {
  const parsed = Math.floor(toNumber(value, fallback))
  return parsed > 0 ? Math.min(parsed, max) : fallback
}

export function getProgressPercent(value: unknown, max: unknown): number {
  const normalizedMax = toNumber(max, 100)
  if (normalizedMax <= 0) return 0
  return Math.min(100, Math.max(0, (toNumber(value, 0) / normalizedMax) * 100))
}

/** 将 JSON 字符串或数组安全解析为数组（带记忆化缓存） */
// 缓存上限，防止内存泄漏
const MAX_PARSE_CACHE_SIZE = 200
const parseCache = new Map<string, unknown[]>()
export function parseList<T = unknown>(val: unknown): T[] {
  if (Array.isArray(val)) return val as T[]
  if (!val || typeof val !== 'string') return []
  const cached = parseCache.get(val)
  if (cached) return cached as T[]
  try {
    const result = JSON.parse(val || '[]')
    const arr = Array.isArray(result) ? result : []
    // LRU 淘汰：超出容量时删除最早的缓存
    if (parseCache.size >= MAX_PARSE_CACHE_SIZE) {
      const firstKey = parseCache.keys().next().value
      if (firstKey !== undefined) parseCache.delete(firstKey)
    }
    parseCache.set(val, arr)
    return arr as T[]
  } catch {
    return []
  }
}

/** 清除 parseList 缓存 */
export function clearParseCache(): void {
  parseCache.clear()
}

// S2/S5修复: URL 白名单校验
const ALLOWED_HOSTS = ['feige.com', 'www.feige.com', 'mp.feige.com']
export function isAllowedUrl(url: string): boolean {
  if (!url) return false
  if (url.startsWith('/') && !url.startsWith('//')) return true
  if (url.startsWith('tel:')) return true
  try {
    const parsed = new URL(url)
    return parsed.protocol === 'https:' && ALLOWED_HOSTS.some(h => parsed.hostname === h || parsed.hostname.endsWith('.' + h))
  } catch {
    return false
  }
}

/**
 * 处理动作跳转
 * 修复: useI18n() 不能在事件回调中调用（依赖组件实例上下文）
 * 改为接收 t 函数参数，由调用方在 setup 顶层获取
 */
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function handleAction(props: Record<string, any>, t?: I18nFn): void {
  if (!props.actionType || props.actionType === 'none') return
  const url = props.actionUrl
  if (!url) return

  if (props.actionType === 'call') {
    // 修复: 电话号码格式校验，防止注入任意字符
    const phone = url.replace(/^tel:/, '').trim()
    if (!/^[\d\-+\s()]+$/.test(phone)) {
      Taro.showToast({ title: (t ? t('号码格式不正确') : '号码格式不正确'), icon: 'none' })
      return
    }
    Taro.makePhoneCall({ phoneNumber: phone })
    return
  }

  if (!isAllowedUrl(url)) {
    Taro.showToast({ title: (t ? t('不允许跳转到该地址') : '不允许跳转到该地址'), icon: 'none' })
    return
  }

  if (props.actionType === 'navigate') {
    Taro.navigateTo({ url })
  } else if (props.actionType === 'redirectTo') {
    Taro.redirectTo({ url })
  } else if (props.actionType === 'switchTab') {
    Taro.switchTab({ url })
  } else if (props.actionType === 'webview') {
    Taro.navigateTo({ url: '/package_misc/pages/webview/index?url=' + encodeURIComponent(url) })
  }
}

export function navigateTo(url: string): void {
  if (url && isAllowedUrl(url)) {
    Taro.navigateTo({ url })
  }
}

export function handleCall(phone: string): void {
  // 修复: 电话号码格式校验
  if (phone && /^[\d\-+\s()]+$/.test(phone.trim())) {
    Taro.makePhoneCall({ phoneNumber: phone.trim() })
  }
}

export function goContentDetail(id: string): void {
  // 修复: id 参数校验，防止 URL 注入
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.navigateTo({ url: `/pages/content-detail/index?id=${id}` })
  }
}

// ==================== 样式辅助函数 ====================
// P0-8 渲染树收敛：通用样式全部委托 @feige/page-renderer-schema 的 compute*Style('mini')，
// 消除 admin/mini/composables 三端各写一份导致的漂移；本文件仅保留入参适配。

import {
  computeWrapperStyle,
  computeTextStyle,
  computeButtonStyle,
  computeFloatButtonStyle,
  computeWeatherStyle,
  computeProgressBarStyle,
  computeProgressRingStyle,
  computeProgressRingInnerStyle,
  computeStatCardStyle,
  computeTagStyle,
  computeTabsContainerStyle,
  computeTabItemStyle,
} from '@feige/page-renderer-schema'

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getPostItemStyle(props: Record<string, any>): StyleObj {
  const layout = props.layout || 'list'
  if (layout === 'card') {
    return {
      background: '#fff',
      borderRadius: '16rpx',
      padding: '24rpx',
      margin: '16rpx',
      boxShadow: '0 2rpx 8rpx rgba(0,0,0,0.04)',
    }
  }
  return {
    background: '#fff',
    padding: '24rpx',
    borderBottom: '1rpx solid #f5f5f5',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getTextStyle(props: Record<string, any>): StyleObj {
  return computeTextStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getWrapperStyle(props: Record<string, any>): StyleObj {
  return computeWrapperStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getBtnStyle(props: Record<string, any>): StyleObj {
  return computeButtonStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getFloatStyle(props: Record<string, any>): StyleObj {
  return computeFloatButtonStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getTabsContainerStyle(props: Record<string, any>): StyleObj {
  const base = computeTabsContainerStyle(props, 'mini')
  return {
    ...base,
    position: props.fixed ? 'sticky' : 'relative',
    top: props.fixed ? '0' : 'auto',
    zIndex: 10,
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getTabItemStyle(props: Record<string, any>, blockId: string, index: number, activeTabs: Record<string, number>): StyleObj {
  return computeTabItemStyle(props, activeTabs[blockId] ?? 0, index, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getWeatherStyle(props: Record<string, any>): StyleObj {
  return computeWeatherStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getProgressBarStyle(props: Record<string, any>): StyleObj {
  return computeProgressBarStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getProgressRingStyle(props: Record<string, any>): StyleObj {
  return computeProgressRingStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getProgressRingInnerStyle(props: Record<string, any>): StyleObj {
  return computeProgressRingInnerStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getStatCardStyle(props: Record<string, any>): StyleObj {
  return computeStatCardStyle(props, 'mini')
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getTagStyle(tag: any, props: Record<string, any>): StyleObj {
  return computeTagStyle(tag, props, 'mini')
}
