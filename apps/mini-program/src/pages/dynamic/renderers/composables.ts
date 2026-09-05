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

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getTextStyle(props: Record<string, any>): StyleObj {
  return {
    fontSize: toNumber(props.fontSize, 14) * 2 + 'rpx',
    color: props.color || '#333',
    fontWeight: props.fontWeight || 'normal',
    textAlign: props.textAlign || 'left',
    lineHeight: toNumber(props.lineHeight, 1.6),
    letterSpacing: toNumber(props.letterSpacing, 0) * 2 + 'rpx',
    padding: toNumber(props.paddingTop, 8) * 2 + 'rpx ' + '24rpx',
    wordBreak: 'break-word',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getWrapperStyle(props: Record<string, any>): StyleObj {
  return {
    marginTop: toNumber(props.marginTop, 0) * 2 + 'rpx',
    marginBottom: toNumber(props.marginBottom, 0) * 2 + 'rpx',
    marginLeft: toNumber(props.marginLeft, 0) * 2 + 'rpx',
    marginRight: toNumber(props.marginRight, 0) * 2 + 'rpx',
    paddingTop: toNumber(props.paddingTop, 0) * 2 + 'rpx',
    paddingBottom: toNumber(props.paddingBottom, 0) * 2 + 'rpx',
    borderRadius: toNumber(props.borderRadius, 0) * 2 + 'rpx',
    background: props.bgColor && props.bgColor !== 'transparent' ? props.bgColor : 'transparent',
    borderWidth: toNumber(props.borderWidth, 0) > 0 ? toNumber(props.borderWidth, 0) * 2 + 'rpx' : '0',
    borderColor: props.borderColor || 'transparent',
    borderStyle: 'solid',
    overflow: 'hidden',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getBtnStyle(props: Record<string, any>): StyleObj {
  return {
    width: props.fullWidth ? '100%' : 'auto',
    padding: '16rpx 48rpx',
    background: props.bgColor,
    color: props.textColor,
    border: 'none',
    borderRadius: props.round ? '48rpx' : '12rpx',
    fontSize: toNumber(props.fontSize, 14) * 2 + 'rpx',
    fontWeight: props.bold ? 'bold' : 'normal',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getFloatStyle(props: Record<string, any>): StyleObj {
  const pos: StyleObj = { position: 'fixed', zIndex: 999 }
  const offsetBottom = toNumber(props.offsetBottom, 80)
  const offsetSide = toNumber(props.offsetSide, 24)
  if (props.position === 'bottom-right') { pos.bottom = offsetBottom * 2 + 'rpx'; pos.right = offsetSide * 2 + 'rpx' }
  else if (props.position === 'bottom-left') { pos.bottom = offsetBottom * 2 + 'rpx'; pos.left = offsetSide * 2 + 'rpx' }
  else if (props.position === 'top-right') { pos.top = offsetBottom * 2 + 'rpx'; pos.right = offsetSide * 2 + 'rpx' }
  else if (props.position === 'top-left') { pos.top = offsetBottom * 2 + 'rpx'; pos.left = offsetSide * 2 + 'rpx' }
  pos.width = toNumber(props.size, 48) * 2 + 'rpx'
  pos.height = toNumber(props.size, 48) * 2 + 'rpx'
  pos.borderRadius = '50%'
  pos.background = props.bgColor
  pos.display = 'flex'
  pos.alignItems = 'center'
  pos.justifyContent = 'center'
  pos.boxShadow = '0 8rpx 24rpx rgba(0,0,0,0.2)'
  return pos
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getTabsContainerStyle(props: Record<string, any>): StyleObj {
  const type = props.type || 'line'
  const base: StyleObj = {
    display: 'flex',
    background: props.bgColor || '#fff',
    position: props.fixed ? 'sticky' : 'relative',
    top: props.fixed ? '0' : 'auto',
    zIndex: 10,
  }
  if (type === 'line') {
    base.borderBottom = '1rpx solid #f0f0f0'
  } else if (type === 'card') {
    base.padding = '16rpx 24rpx'
    base.gap = '8rpx'
  } else if (type === 'pill') {
    base.padding = '20rpx 24rpx'
    base.gap = '12rpx'
    base.justifyContent = 'center'
  }
  return base
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getTabItemStyle(props: Record<string, any>, blockId: string, index: number, activeTabs: Record<string, number>): StyleObj {
  const type = props.type || 'line'
  const isActive = activeTabs[blockId] === index
  const activeColor = props.activeColor || '#4f46e5'
  const inactiveColor = props.inactiveColor || '#999'
  const base: StyleObj = {
    fontSize: '28rpx',
    whiteSpace: 'nowrap',
  }
  if (type === 'line') {
    base.padding = '20rpx 32rpx'
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? activeColor : inactiveColor
    base.borderBottom = isActive ? '4rpx solid ' + activeColor : '4rpx solid transparent'
  } else if (type === 'card') {
    base.padding = '16rpx 32rpx'
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? '#fff' : inactiveColor
    base.background = isActive ? activeColor : 'transparent'
    base.borderRadius = '8rpx'
  } else if (type === 'pill') {
    base.padding = '16rpx 40rpx'
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? '#fff' : inactiveColor
    base.background = isActive ? activeColor : '#f0f0f0'
    base.borderRadius = '40rpx'
  }
  return base
}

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
export function getWeatherStyle(props: Record<string, any>): StyleObj {
  const isGradient = props.variant === 'glass' || props.variant === 'detailed'
  return {
    background: isGradient ? 'transparent' : (props.bgColor || '#fff'),
    borderRadius: toNumber(props.borderRadius, 12) * 2 + 'rpx',
    padding: toNumber(props.paddingTop, 16) * 2 + 'rpx ' + '32rpx',
    boxShadow: props.variant === 'horizontal' ? '0 4rpx 24rpx rgba(0,0,0,0.06)' : 'none',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getProgressBarStyle(props: Record<string, any>): StyleObj {
  const percent = getProgressPercent(props.value, props.max)
  const barColor = props.barColor || '#4f46e5'
  const barColorTo = props.barColorTo || '#6366f1'
  let background: string = `linear-gradient(90deg, ${barColor}, ${barColorTo})`
  if (props.striped) {
    background = `repeating-linear-gradient(45deg, ${barColor}cc, ${barColor}cc 8rpx, ${barColor}99 8rpx, ${barColor}99 16rpx)`
  }
  return {
    width: percent + '%',
    height: '100%',
    borderRadius: toNumber(props.borderRadius, 6) * 2 + 'rpx',
    background,
    transition: props.animated ? 'width 0.8s ease' : 'width 0.6s ease',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getProgressRingStyle(props: Record<string, any>): StyleObj {
  const size = toNumber(props.size, 120) * 2
  const percent = getProgressPercent(props.value, props.max)
  return {
    width: size + 'rpx',
    height: size + 'rpx',
    borderRadius: '50%',
    background: `conic-gradient(${props.ringColor || '#4f46e5'} ${percent}%, ${props.trackColor || '#e8e8e8'} ${percent}%)`,
    position: 'absolute',
    top: '0',
    left: '0',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getProgressRingInnerStyle(props: Record<string, any>): StyleObj {
  const size = toNumber(props.size, 120) * 2
  const stroke = toNumber(props.strokeWidth, 8) * 2
  const innerSize = Math.max(0, size - stroke * 2)
  return {
    width: innerSize + 'rpx',
    height: innerSize + 'rpx',
    borderRadius: '50%',
    background: props.bgColor && props.bgColor !== 'transparent' ? props.bgColor : '#f5f5f5',
    position: 'absolute',
    top: stroke + 'rpx',
    left: stroke + 'rpx',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getStatCardStyle(props: Record<string, any>): StyleObj {
  return {
    background: `linear-gradient(135deg, ${props.gradientFrom || '#667eea'}, ${props.gradientTo || '#764ba2'})`,
    borderRadius: toNumber(props.borderRadius, 16) * 2 + 'rpx',
    padding: toNumber(props.paddingTop, 20) * 2 + 'rpx ' + '40rpx',
    boxShadow: '0 8rpx 40rpx rgba(0,0,0,0.1)',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function getTagStyle(tag: any, props: Record<string, any>): StyleObj {
  return {
    display: 'inline-block',
    padding: '8rpx 24rpx',
    fontSize: toNumber(props.textSize, 13) * 2 + 'rpx',
    color: tag.color || '#4f46e5',
    background: props.tagBg && props.tagBg !== 'transparent' ? props.tagBg : (props.tagBorder ? 'transparent' : (tag.color || '#4f46e5') + '15'),
    border: props.tagBorder ? `1rpx solid ${tag.color || '#4f46e5'}` : 'none',
    borderRadius: toNumber(props.tagRadius, 20) * 2 + 'rpx',
    marginRight: toNumber(props.gap, 8) * 2 + 'rpx',
    marginBottom: toNumber(props.gap, 8) * 2 + 'rpx',
  }
}
