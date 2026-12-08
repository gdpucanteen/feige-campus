import Taro from '@tarojs/taro'
import { getNavConfig } from '../services/api/nav'
import { getMediaDownloadUrls } from '../services/api/content'
import { DEFAULT_SKIN_POLICY, parseSkinPolicy, type SkinPolicy } from './skin-policy'

/**
 * 底部导航配置（V107）的端上共享层：weapp 原生 custom-tab-bar 与 H5 外壳共用的
 * 配置契约、解析、storage 读写与服务端拉取。
 *
 * <p>契约（与 OpenAPI {@code NavConfigClient} 对齐）：
 * <ul>
 *   <li>items（1~5）：key/label/icon（内置键或 {@code media:<uuid>}）/selectedIcon/
 *       iconSize(rpx)/color/selectedColor/path/raised/badge；</li>
 *   <li>全局：backgroundColor/color/selectedColor/height(rpx)/version/updatedAt。</li>
 * </ul>
 *
 * <p>自定义图标只存 {@code media:<uuid>} 引用，启动时经 {@code resolveMediaIcons} 批量换
 * 短时效签名 URL 后写入 storage（{@code feige_nav_config_v1}）——storage 里永远是
 * "内置键或可渲染 URL"，原生组件无需联网。单条换签失败按同 key 回退内置默认图标，
 * 槽位不消失、导航不中断。
 *
 * <p>兼容历史：编辑器时代写入的是裸数组（只含 items），parseNavConfig 同时接受
 * 对象（{@code items+样式}）与数组两种形态。
 */
export const NAV_STORAGE_KEY = 'feige_nav_config_v1'

export const NAV_ICON_NAMES = ['home', 'dm', 'create', 'notifications', 'profile', 'errand'] as const
export type NavIconName = (typeof NAV_ICON_NAMES)[number]

/** 图标 path（2026-10-09 实测 threads.com 底栏官方 path，实心 fill 渲染；errand 闪电为校园特有手绘） */
export const NAV_ICON_PATHS: Record<NavIconName, string> = {
  home: 'M13.4056 3.72522C12.5838 3.06783 11.4162 3.06783 10.5944 3.72522L4.28209 8.7751C3.62975 9.29697 3.25 10.0871 3.25 10.9225V18C3.25 19.5188 4.48122 20.75 6 20.75H18C19.5188 20.75 20.75 19.5188 20.75 18V10.9225C20.75 10.0871 20.3703 9.29697 19.7179 8.7751L13.4056 3.72522ZM9.0327 1.77305C10.7675 0.385221 13.2325 0.38522 14.9673 1.77305L21.2796 6.82293C22.525 7.81923 23.25 9.32762 23.25 10.9225V18C23.25 20.8995 20.8995 23.25 18 23.25H6C3.1005 23.25 0.75 20.8995 0.75 18V10.9225C0.75 9.32763 1.47497 7.81923 2.72035 6.82293L9.0327 1.77305Z',
  dm: 'M1.28991 6.08111C0.300992 2.49678 4.11016 -0.512612 7.36803 1.27936L20.9452 8.74811C23.5084 10.1583 23.5084 13.8418 20.9452 15.252L7.36803 22.7208C4.11015 24.5127 0.30101 21.5033 1.28991 17.919L2.92272 12.0001L1.28991 6.08111ZM5.17174 13.2501L3.70006 18.584C3.29928 20.0367 4.84259 21.2564 6.16295 20.5303L19.3973 13.2501H5.17174ZM6.16295 3.46979C4.84258 2.74374 3.29928 3.96344 3.70006 5.41607L5.17174 10.7501H19.3973L6.16295 3.46979Z',
  create: 'M13.25 3.00001C13.25 2.30965 12.6904 1.75001 12 1.75001C11.3096 1.75001 10.75 2.30965 10.75 3.00001V10.75H3C2.30964 10.75 1.75 11.3097 1.75 12C1.75 12.6904 2.30964 13.25 3 13.25H10.75V21C10.75 21.6904 11.3096 22.25 12 22.25C12.6904 22.25 13.25 21.6904 13.25 21V13.25H21C21.6904 13.25 22.25 12.6904 22.25 12C22.25 11.3097 21.6904 10.75 21 10.75H13.25V3.00001Z',
  notifications: 'M16.4045 1.50879C14.785 1.50879 13.2185 2.16259 12 3.30764C10.7815 2.16259 9.215 1.50879 7.5955 1.50879C3.41766 1.50879 0.5 4.62796 0.5 9.09411C0.5 13.7857 4.70617 18.9703 11.2153 22.3022C11.4605 22.428 11.7298 22.4912 11.9995 22.4912C12.2692 22.4912 12.5395 22.428 12.7847 22.3022C19.2938 18.9703 23.5 13.7857 23.5 9.09411C23.5 4.62796 20.5823 1.50879 16.4045 1.50879ZM12 19.9518C6.65166 17.1137 2.94684 12.6864 2.94684 9.09411C2.94684 5.97251 4.77133 3.95556 7.5955 3.95556C9.825 3.95556 11.0773 5.80961 12 7.26504C12.9227 5.80961 14.175 3.95556 16.4045 3.95556C19.2287 3.95556 21.0532 5.97251 21.0532 9.09411C21.0532 12.6864 17.3483 17.1137 12 19.9518Z',
  profile: 'M12 0.75C8.82431 0.75 6.25 3.32437 6.25 6.5C6.25 9.67563 8.82431 12.25 12 12.25C15.1757 12.25 17.75 9.67563 17.75 6.5C17.75 3.32437 15.1757 0.75 12 0.75ZM8.75 6.5C8.75 4.70507 10.205 3.25 12 3.25C13.795 3.25 15.25 4.70507 15.25 6.5C15.25 8.29493 13.795 9.75 12 9.75C10.205 9.75 8.75 8.29493 8.75 6.5ZM12.0003 13.75C6.97423 13.75 2.73384 17.086 1.30779 21.6254C1.10089 22.284 1.46707 22.9856 2.1257 23.1925C2.78432 23.3994 3.48596 23.0333 3.69287 22.3746C4.80482 18.835 8.10976 16.25 12.0003 16.25C15.8909 16.25 19.1958 18.835 20.3078 22.3746C20.5147 23.0333 21.2163 23.3994 21.8749 23.1925C22.5336 22.9856 22.8997 22.284 22.6928 21.6254C21.2668 17.086 17.0264 13.75 12.0003 13.75Z',
  errand: 'M13 2 3 14h9l-1 8 10-12h-9l1-8z',
}

/** storage 中的运行时槽位（icon/selectedIcon 已是"内置键或可渲染 URL"）。 */
export interface NavItemRuntime {
  key: string
  label: string
  icon: string
  selectedIcon?: string
  iconSize?: number
  color?: string
  selectedColor?: string
  path: string
  raised?: boolean
  badge?: 'unread'
  /** 该槽红点独立色；缺省跟随全局 badgeColor。 */
  badgeColor?: string
  /** 该槽红点尺寸（rpx）；0/缺省跟随全局 badgeSize。 */
  badgeSize?: number
  /** 是否显示文字；缺省 true。发布键可关掉留纯图标位。 */
  labelVisible?: boolean
  /** 该项文字字号（rpx）；缺省继承 glass.labelFontSize。 */
  labelFontSize?: number
  /** 该项固定宽度（rpx）；缺省按剩余空间均分。 */
  slotWidth?: number
  /** 该项选中态形状；缺省 inherit = 跟随整栏材质。 */
  activeStyle?: NavActiveStyle
  /** 该项选中形状（下划线/胶囊/光晕）独立颜色；缺省/空=跟随 selectedColor。 */
  activeBgColor?: string
  /** 显式胶囊底片透明度（%）；缺省 16；inherit 液态走全局 activeFillOpacity。 */
  activeBgOpacity?: number
  /** 显式胶囊描边透明度（%）；缺省 36；0=无描边。 */
  activeBorderOpacity?: number
  /** 显式胶囊/发布键描边颜色；缺省跟随本槽形状色。 */
  activeBorderColor?: string
  /** 显式胶囊/发布键描边粗细（px）；缺省 1；0=无边框。 */
  activeBorderWidth?: number
  /** 显式下划线粗细（px）；缺省 2；0=不画线。 */
  underlineWidth?: number
  /** 显式光晕强度（%）；缺省 42；0=无光晕。 */
  glowOpacity?: number
  /** 显式光晕扩散半径（px）；缺省 5。 */
  glowRadius?: number
  /** 该项未选中时图标与文字的透明度（%）；缺省 100。 */
  idleOpacity?: number
  /** 该项未选中时的形状；缺省 none。 */
  idleStyle?: 'none' | 'pill' | 'underline'
  /** 选中态图标尺寸（rpx）；0/缺省=跟随未选中尺寸。 */
  selectedIconSize?: number
  /** 未选中形状浓度（%）；缺省 20。 */
  idleBgOpacity?: number
  /** 未选中形状独立色；缺省沿用本槽未选中色。 */
  idleBgColor?: string
  /** 未选中 pill 描边颜色；缺省跟随本槽未选中形状色。 */
  idleBorderColor?: string
  /** 未选中 pill 描边粗细（px）；缺省 0=无边框；仅 idleStyle=pill 生效。 */
  idleBorderWidth?: number
  /** 未选中 pill 描边透明度（%）；缺省 36；idleBorderWidth=0 时不生效。 */
  idleBorderOpacity?: number
}

export type NavActiveStyle = 'inherit' | 'underline' | 'pill' | 'glow' | 'none'

/** 液态玻璃底栏材质（与 OpenAPI NavGlassConfig 对齐；端上写成 CSS 变量 / SVG 滤镜参数）。 */
export interface NavGlassRuntime {
  enabled: boolean
  fillColor: string
  fillOpacity: number
  tintColor: string
  tintOpacity: number
  materialOpacity: number
  blur: number
  saturation: number
  refractionEnabled: boolean
  refraction: number
  radius: number
  sideMargin: number
  bottomGap: number
  borderWidth: number
  borderColor: string
  borderOpacity: number
  highlightOpacity: number
  hairlineColor: string
  hairlineOpacity: number
  shadowColor: string
  shadowOpacity: number
  shadowBlur: number
  shadowY: number
  activeFillColor: string
  activeFillOpacity: number
  activeBorderOpacity: number
  activeRadius: number
  activeIconScale: number
  createWidth: number
  createRadius: number
  createFillOpacity: number
  badgeSize: number
  badgeColor: string
  labelVisible: boolean
  labelFontSize: number
  labelWeight: number
  iconLabelGap: number
  itemGap: number
  itemPaddingY: number
  itemRadius: number
  darkFillColor: string
  darkFillOpacity: number
  darkTintColor: string
  darkTintOpacity: number
  darkBorderColor: string
  darkBorderOpacity: number
  darkHairlineColor: string
  darkHairlineOpacity: number
  darkShadowColor: string
  darkShadowOpacity: number
}

/** 上边框/分隔线样式（对标微信 tabBar borderStyle）：black=深色、white=浅色、none=无。 */
export type NavBorderStyle = 'black' | 'white' | 'none'

/** 上边框线型：与低代码 styleSpec 的 borderStyle 同枚举。 */
export type NavBorderLineStyle = 'solid' | 'dashed' | 'dotted'

/** storage 中的运行时配置体。 */
export interface NavConfigRuntime {
  items: NavItemRuntime[]
  backgroundColor: string
  color: string
  selectedColor: string
  height: number
  borderStyle: NavBorderStyle
  /** 上边框粗细（rpx）：0=无边框；缺省 1（历史配置）。 */
  borderWidth: number
  /** 上边框颜色；缺省按 borderStyle 预设（black=深色、white=浅色）。 */
  borderColor?: string
  borderLineStyle: NavBorderLineStyle
  /** 液态玻璃全维度参数；历史配置缺省时回落 DEFAULT_NAV_GLASS。 */
  glass: NavGlassRuntime
  /** 全站皮肤策略（默认/强制 + 底栏跟随）；历史配置缺省时回落默认。 */
  skinPolicy: SkinPolicy
  version: number
  updatedAt?: string
}

/** 默认玻璃材质：与 H5 当前 v66 实测参数一致（浅色低透明 + 边缘折射 + 深色独立材质）。 */
export const DEFAULT_NAV_GLASS: NavGlassRuntime = {
  enabled: true,
  fillColor: '#FFFFFF',
  fillOpacity: 12,
  tintColor: '#FFFFFF',
  tintOpacity: 18,
  materialOpacity: 50,
  blur: 12,
  saturation: 210,
  refractionEnabled: true,
  refraction: 36,
  radius: 60,
  sideMargin: 16,
  bottomGap: 16,
  borderWidth: 2,
  borderColor: '#FFFFFF',
  borderOpacity: 52,
  highlightOpacity: 92,
  hairlineColor: '#101828',
  hairlineOpacity: 12,
  shadowColor: '#101828',
  shadowOpacity: 24,
  shadowBlur: 88,
  shadowY: 36,
  activeFillColor: '#FFFFFF',
  activeFillOpacity: 14,
  activeBorderOpacity: 52,
  activeRadius: 36,
  activeIconScale: 100,
  createWidth: 100,
  createRadius: 32,
  createFillOpacity: 14,
  badgeSize: 16,
  badgeColor: '#E5484D',
  labelVisible: true,
  labelFontSize: 24,
  labelWeight: 500,
  iconLabelGap: 4,
  itemGap: 4,
  itemPaddingY: 8,
  itemRadius: 36,
  darkFillColor: '#141416',
  darkFillOpacity: 26,
  darkTintColor: '#FFFFFF',
  darkTintOpacity: 4,
  darkBorderColor: '#FFFFFF',
  darkBorderOpacity: 22,
  darkHairlineColor: '#FFFFFF',
  darkHairlineOpacity: 10,
  darkShadowColor: '#000000',
  darkShadowOpacity: 62,
}

export const DEFAULT_BORDER_WIDTH = 1
export const MAX_BORDER_WIDTH = 16

/** 上边框预设色（未配置 borderColor 时按 borderStyle 语义取值）。 */
function presetBorderColor(style: NavBorderStyle): string {
  return style === 'white' ? 'rgba(255, 255, 255, 0.2)' : 'rgba(0, 0, 0, 0.08)'
}

/**
 * 底栏上边框的 CSS 值（weapp/H5/后台预览同口径）。
 * rpx→px 按 0.5 折算（1rpx 发丝线 → 0.5px）；width=0 或 borderStyle=none 输出 none。
 */
export function navBorderCss(
  config: Pick<NavConfigRuntime, 'borderStyle' | 'borderWidth' | 'borderColor' | 'borderLineStyle'>,
): string {
  // 用 0px 显式覆盖：如果设成 'none'，部分宿主（H5 inline style）会清空该属性，
  // 反而让样式表里的默认边框透出来 → 必须显式写 0 宽。
  if (config.borderStyle === 'none' || (config.borderWidth ?? 0) <= 0) return '0px solid transparent'
  // 下限 1px：1rpx 在部分设备上会渲染成 0.5px 而"线消失"，默认 1rpx 必须至少可见 1px。
  const widthPx = Math.max(1, (config.borderWidth ?? DEFAULT_BORDER_WIDTH) / 2)
  const color = config.borderColor || presetBorderColor(config.borderStyle)
  return `${widthPx}px ${config.borderLineStyle || 'solid'} ${color}`
}

export const DEFAULT_ICON_SIZE = 52
export const DEFAULT_HEIGHT = 120

// F1 任务 1：五槽固定为 广场 / 消息 / 发布 / 通知 / 我的，与 weapp 端
// src/custom-tab-bar/index.js 的 DEFAULT_ITEMS 逐项同序同路径（见 src/app.spec.ts 交叉校验）。
export const DEFAULT_NAV_ITEMS: NavItemRuntime[] = [
  { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
  { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
  { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
  { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index', badge: 'unread' },
  { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
]

export const DEFAULT_NAV_CONFIG: NavConfigRuntime = {
  items: DEFAULT_NAV_ITEMS,
  // 背景同样「未设」留空：未配置/历史裸数组形态回落时跟随系统主题（H5 由 CSS 令牌 --feige-bg 兜底，
  // 原生底栏由 renderIcons 主题兜底），管理端下发后恒为 #RRGGBB。
  backgroundColor: '',
  // 全局默认色留空 =「未设」：未配置/历史裸数组形态回落时跟随系统主题（深浅双通道），
  // 与 applyNavTheme / 原生底栏 renderIcons 的「槽位色 → 全局色 → 主题兜底」链条一致；
  // 管理端配置下发后全局色恒为 #RRGGBB，主题通道让位给运营色彩。
  color: '',
  selectedColor: '',
  height: DEFAULT_HEIGHT,
  borderStyle: 'black',
  borderWidth: DEFAULT_BORDER_WIDTH,
  borderLineStyle: 'solid',
  glass: DEFAULT_NAV_GLASS,
  skinPolicy: DEFAULT_SKIN_POLICY,
  version: 0,
}

const HEX = /^#[0-9a-fA-F]{6}$/
const MEDIA_REF = /^media:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/

function isBuiltinIcon(value: string): boolean {
  return value in NAV_ICON_PATHS
}

function isRenderableIcon(value: string): boolean {
  return isBuiltinIcon(value) || MEDIA_REF.test(value) || /^https?:\/\//.test(value)
}

function parseItem(raw: unknown): NavItemRuntime | null {
  if (!raw || typeof raw !== 'object') return null
  const it = raw as Record<string, unknown>
  if (typeof it.key !== 'string' || typeof it.icon !== 'string' || !isRenderableIcon(it.icon)) return null
  if (typeof it.path !== 'string' || !it.path.startsWith('/')) return null
  const item: NavItemRuntime = {
    key: it.key,
    label: typeof it.label === 'string' ? it.label.slice(0, 8) : '',
    icon: it.icon,
    path: it.path,
    raised: it.raised === true,
  }
  if (typeof it.selectedIcon === 'string' && isRenderableIcon(it.selectedIcon)) item.selectedIcon = it.selectedIcon
  if (typeof it.iconSize === 'number' && it.iconSize >= 20 && it.iconSize <= 96) item.iconSize = it.iconSize
  if (typeof it.selectedIconSize === 'number' && it.selectedIconSize === 0) item.selectedIconSize = 0
  if (typeof it.selectedIconSize === 'number' && it.selectedIconSize >= 20 && it.selectedIconSize <= 96) {
    item.selectedIconSize = Math.round(it.selectedIconSize)
  }
  if (typeof it.color === 'string' && HEX.test(it.color)) item.color = it.color
  if (typeof it.selectedColor === 'string' && HEX.test(it.selectedColor)) item.selectedColor = it.selectedColor
  if (it.badge === 'unread') item.badge = 'unread'
  if (typeof it.badgeColor === 'string' && HEX.test(it.badgeColor)) item.badgeColor = it.badgeColor
  if (typeof it.badgeSize === 'number' && it.badgeSize === 0) item.badgeSize = 0
  if (typeof it.badgeSize === 'number' && it.badgeSize >= 8 && it.badgeSize <= 28) {
    item.badgeSize = Math.round(it.badgeSize)
  }
  if (typeof it.labelVisible === 'boolean') item.labelVisible = it.labelVisible
  if (typeof it.labelFontSize === 'number' && it.labelFontSize >= 16 && it.labelFontSize <= 40) {
    item.labelFontSize = Math.round(it.labelFontSize)
  }
  if (typeof it.slotWidth === 'number' && it.slotWidth >= 1 && it.slotWidth <= 180) {
    item.slotWidth = Math.round(it.slotWidth)
  }
  if (typeof it.activeStyle === 'string' && ['inherit', 'underline', 'pill', 'glow', 'none'].includes(it.activeStyle)) {
    item.activeStyle = it.activeStyle as NavActiveStyle
  }
  if (typeof it.activeBgColor === 'string' && /^#[0-9a-fA-F]{6}$/.test(it.activeBgColor)) {
    item.activeBgColor = it.activeBgColor
  }
  if (typeof it.activeBgOpacity === 'number' && it.activeBgOpacity >= 0 && it.activeBgOpacity <= 100) {
    item.activeBgOpacity = Math.round(it.activeBgOpacity)
  }
  if (typeof it.activeBorderOpacity === 'number' && it.activeBorderOpacity >= 0 && it.activeBorderOpacity <= 100) {
    item.activeBorderOpacity = Math.round(it.activeBorderOpacity)
  }
  if (typeof it.activeBorderColor === 'string' && HEX.test(it.activeBorderColor)) {
    item.activeBorderColor = it.activeBorderColor
  }
  if (typeof it.activeBorderWidth === 'number' && it.activeBorderWidth >= 0 && it.activeBorderWidth <= 8) {
    item.activeBorderWidth = Math.round(it.activeBorderWidth)
  }
  if (typeof it.underlineWidth === 'number' && it.underlineWidth >= 0 && it.underlineWidth <= 8) {
    item.underlineWidth = Math.round(it.underlineWidth)
  }
  if (typeof it.glowOpacity === 'number' && it.glowOpacity >= 0 && it.glowOpacity <= 100) {
    item.glowOpacity = Math.round(it.glowOpacity)
  }
  if (typeof it.glowRadius === 'number' && it.glowRadius >= 0 && it.glowRadius <= 16) {
    item.glowRadius = Math.round(it.glowRadius)
  }
  if (typeof it.idleOpacity === 'number' && it.idleOpacity >= 20 && it.idleOpacity <= 100) {
    item.idleOpacity = Math.round(it.idleOpacity)
  }
  if (it.idleStyle === 'pill' || it.idleStyle === 'underline' || it.idleStyle === 'none') {
    item.idleStyle = it.idleStyle
  }
  if (typeof it.idleBgOpacity === 'number' && it.idleBgOpacity >= 0 && it.idleBgOpacity <= 100) {
    item.idleBgOpacity = Math.round(it.idleBgOpacity)
  }
  if (typeof it.idleBgColor === 'string' && HEX.test(it.idleBgColor)) item.idleBgColor = it.idleBgColor
  if (typeof it.idleBorderColor === 'string' && HEX.test(it.idleBorderColor)) item.idleBorderColor = it.idleBorderColor
  if (typeof it.idleBorderWidth === 'number' && it.idleBorderWidth >= 0 && it.idleBorderWidth <= 8) {
    item.idleBorderWidth = Math.round(it.idleBorderWidth)
  }
  if (typeof it.idleBorderOpacity === 'number' && it.idleBorderOpacity >= 0 && it.idleBorderOpacity <= 100) {
    item.idleBorderOpacity = Math.round(it.idleBorderOpacity)
  }
  return item
}

function hexOr(value: unknown, fallback: string): string {
  return typeof value === 'string' && HEX.test(value) ? value : fallback
}

function borderStyleOr(value: unknown): NavBorderStyle {
  return value === 'white' || value === 'none' ? value : 'black'
}

function borderWidthOr(value: unknown): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return DEFAULT_BORDER_WIDTH
  return Math.min(MAX_BORDER_WIDTH, Math.max(0, Math.round(value)))
}

function borderLineStyleOr(value: unknown): NavBorderLineStyle {
  return value === 'dashed' || value === 'dotted' ? value : 'solid'
}

function clampNumber(value: unknown, min: number, max: number, fallback: number): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return fallback
  return Math.min(max, Math.max(min, Math.round(value)))
}

/** 玻璃参数缺字段逐项回落默认；不接受越界值（服务端已校验，端上二次兜底）。 */
function parseGlass(raw: unknown): NavGlassRuntime {
  const d = DEFAULT_NAV_GLASS
  const g = raw && typeof raw === 'object' ? raw as Record<string, unknown> : {}
  const b = (value: unknown, fallback: boolean): boolean => typeof value === 'boolean' ? value : fallback
  return {
    enabled: b(g.enabled, d.enabled),
    fillColor: hexOr(g.fillColor, d.fillColor),
    fillOpacity: clampNumber(g.fillOpacity, 0, 60, d.fillOpacity),
    tintColor: hexOr(g.tintColor, d.tintColor),
    tintOpacity: clampNumber(g.tintOpacity, 0, 60, d.tintOpacity),
    materialOpacity: clampNumber(g.materialOpacity, 0, 100, d.materialOpacity),
    blur: clampNumber(g.blur, 0, 40, d.blur),
    saturation: clampNumber(g.saturation, 100, 300, d.saturation),
    refractionEnabled: b(g.refractionEnabled, d.refractionEnabled),
    refraction: clampNumber(g.refraction, 0, 60, d.refraction),
    radius: clampNumber(g.radius, 0, 80, d.radius),
    sideMargin: clampNumber(g.sideMargin, 0, 40, d.sideMargin),
    bottomGap: clampNumber(g.bottomGap, 0, 40, d.bottomGap),
    borderWidth: clampNumber(g.borderWidth, 0, 8, d.borderWidth),
    borderColor: hexOr(g.borderColor, d.borderColor),
    borderOpacity: clampNumber(g.borderOpacity, 0, 100, d.borderOpacity),
    highlightOpacity: clampNumber(g.highlightOpacity, 0, 100, d.highlightOpacity),
    hairlineColor: hexOr(g.hairlineColor, d.hairlineColor),
    hairlineOpacity: clampNumber(g.hairlineOpacity, 0, 40, d.hairlineOpacity),
    shadowColor: hexOr(g.shadowColor, d.shadowColor),
    shadowOpacity: clampNumber(g.shadowOpacity, 0, 100, d.shadowOpacity),
    shadowBlur: clampNumber(g.shadowBlur, 0, 160, d.shadowBlur),
    shadowY: clampNumber(g.shadowY, 0, 80, d.shadowY),
    activeFillColor: hexOr(g.activeFillColor, d.activeFillColor),
    activeFillOpacity: clampNumber(g.activeFillOpacity, 0, 50, d.activeFillOpacity),
    activeBorderOpacity: clampNumber(g.activeBorderOpacity, 0, 100, d.activeBorderOpacity),
    activeRadius: clampNumber(g.activeRadius, 0, 60, d.activeRadius),
    activeIconScale: clampNumber(g.activeIconScale, 90, 130, d.activeIconScale),
    createWidth: clampNumber(g.createWidth, 60, 140, d.createWidth),
    createRadius: clampNumber(g.createRadius, 0, 60, d.createRadius),
    createFillOpacity: clampNumber(g.createFillOpacity, 0, 50, d.createFillOpacity),
    badgeSize: clampNumber(g.badgeSize, 8, 28, d.badgeSize),
    badgeColor: hexOr(g.badgeColor, d.badgeColor),
    labelVisible: b(g.labelVisible, d.labelVisible),
    labelFontSize: clampNumber(g.labelFontSize, 16, 40, d.labelFontSize),
    labelWeight: clampNumber(g.labelWeight, 300, 800, d.labelWeight),
    iconLabelGap: clampNumber(g.iconLabelGap, 0, 20, d.iconLabelGap),
    itemGap: clampNumber(g.itemGap, 0, 24, d.itemGap),
    itemPaddingY: clampNumber(g.itemPaddingY, 0, 24, d.itemPaddingY),
    itemRadius: clampNumber(g.itemRadius, 0, 60, d.itemRadius),
    darkFillColor: hexOr(g.darkFillColor, d.darkFillColor),
    darkFillOpacity: clampNumber(g.darkFillOpacity, 0, 60, d.darkFillOpacity),
    darkTintColor: hexOr(g.darkTintColor, d.darkTintColor),
    darkTintOpacity: clampNumber(g.darkTintOpacity, 0, 60, d.darkTintOpacity),
    darkBorderColor: hexOr(g.darkBorderColor, d.darkBorderColor),
    darkBorderOpacity: clampNumber(g.darkBorderOpacity, 0, 100, d.darkBorderOpacity),
    darkHairlineColor: hexOr(g.darkHairlineColor, d.darkHairlineColor),
    darkHairlineOpacity: clampNumber(g.darkHairlineOpacity, 0, 40, d.darkHairlineOpacity),
    darkShadowColor: hexOr(g.darkShadowColor, d.darkShadowColor),
    darkShadowOpacity: clampNumber(g.darkShadowOpacity, 0, 100, d.darkShadowOpacity),
  }
}

/**
 * 解析配置：接受服务端/编辑器写入的对象形态（{@code {items, ...样式}}），
 * 也兼容编辑器历史写下的裸数组形态。任何非法项被剔除；空结果回落默认。
 */
export function parseNavConfig(raw: unknown): NavConfigRuntime {
  const source = raw && typeof raw === 'object' && Array.isArray((raw as { items?: unknown }).items)
    ? (raw as { items: unknown[] })
    : Array.isArray(raw)
      ? { items: raw }
      : null
  if (!source) return DEFAULT_NAV_CONFIG
  const items: NavItemRuntime[] = []
  for (const it of source.items) {
    const item = parseItem(it)
    if (item) {
      items.push(item)
      if (items.length >= 5) break
    }
  }
  if (items.length === 0) return DEFAULT_NAV_CONFIG
  const height = typeof (source as { height?: unknown }).height === 'number'
    ? Math.min(220, Math.max(80, Math.round((source as unknown as { height: number }).height)))
    : DEFAULT_HEIGHT
  const rawBorderColor = (source as { borderColor?: unknown }).borderColor
  return {
    items,
    backgroundColor: hexOr((source as { backgroundColor?: unknown }).backgroundColor, ''),
    // 全局色缺省留空 =「未设」→ 跟随系统主题（见 DEFAULT_NAV_CONFIG 注释）；服务端下发恒为 #RRGGBB。
    color: hexOr((source as { color?: unknown }).color, ''),
    selectedColor: hexOr((source as { selectedColor?: unknown }).selectedColor, ''),
    height,
    borderStyle: borderStyleOr((source as { borderStyle?: unknown }).borderStyle),
    borderWidth: borderWidthOr((source as { borderWidth?: unknown }).borderWidth),
    borderColor: typeof rawBorderColor === 'string' && HEX.test(rawBorderColor) ? rawBorderColor : undefined,
    borderLineStyle: borderLineStyleOr((source as { borderLineStyle?: unknown }).borderLineStyle),
    glass: parseGlass((source as { glass?: unknown }).glass),
    skinPolicy: parseSkinPolicy((source as { skinPolicy?: unknown }).skinPolicy),
    version: typeof (source as { version?: unknown }).version === 'number' ? (source as unknown as { version: number }).version : 0,
    updatedAt: typeof (source as { updatedAt?: unknown }).updatedAt === 'string'
      ? (source as unknown as { updatedAt: string }).updatedAt
      : undefined,
  }
}

function unwrapStorage(raw: unknown): unknown {
  // Taro setStorageSync 的包装格式：{"data":<真实值>}（JSON 字符串或对象都可能）
  let value = raw
  if (typeof value === 'string') {
    try {
      const parsed = JSON.parse(value)
      if (parsed && typeof parsed === 'object' && parsed.data !== undefined) value = parsed.data
      else value = parsed
    } catch { /* 非 JSON：按原值继续 */ }
  }
  if (typeof value === 'string') {
    try { value = JSON.parse(value) } catch { /* 保持原样，parseNavConfig 会拒绝 */ }
  }
  return value
}

/**
 * storage 读写适配：Taro storage 是首选（weapp 原生与 H5 运行时都有实现），
 * 不可用时（如单测/SSR 台架缺 Taro 适配层）回落到 window.localStorage——
 * H5 运行时 Taro storage 本就落在 localStorage，读侧两者同源，行为等价。
 */
function storageRead(key: string): unknown {
  if (typeof Taro.getStorageSync === 'function') {
    try { return Taro.getStorageSync(key) } catch { /* 落到 localStorage 兜底 */ }
  }
  if (typeof window !== 'undefined' && window.localStorage) {
    try { return window.localStorage.getItem(key) } catch { /* 隐私受限：视为无配置 */ }
  }
  return undefined
}

function storageWrite(key: string, value: unknown): void {
  if (typeof Taro.setStorageSync === 'function') {
    try { Taro.setStorageSync(key, value); return } catch { /* 落到 localStorage 兜底 */ }
  }
  if (typeof window !== 'undefined' && window.localStorage) {
    try { window.localStorage.setItem(key, JSON.stringify(value)) } catch { /* 写不进：本次启动用内存态 */ }
  }
}

export function loadNavConfig(): NavConfigRuntime {
  try {
    const raw = storageRead(NAV_STORAGE_KEY)
    if (!raw) return DEFAULT_NAV_CONFIG
    return parseNavConfig(unwrapStorage(raw))
  } catch {
    return DEFAULT_NAV_CONFIG
  }
}

export function saveNavConfig(config: NavConfigRuntime): void {
  storageWrite(NAV_STORAGE_KEY, config)
}

function fallbackIconFor(key: string): string {
  return DEFAULT_NAV_ITEMS.find((d) => d.key === key)?.icon ?? ''
}

/**
 * 把 items 里的 {@code media:<uuid>} 批量换成短时效签名 URL（换签失败按同 key
 * 回退内置默认图标，槽位不消失）。只依赖 URL 的槽位原样保留。
 */
export async function resolveMediaIcons(config: NavConfigRuntime): Promise<NavConfigRuntime> {
  const mediaIds = new Set<string>()
  for (const item of config.items) {
    for (const ref of [item.icon, item.selectedIcon]) {
      if (typeof ref === 'string' && MEDIA_REF.test(ref)) mediaIds.add(ref.slice('media:'.length))
    }
  }
  if (mediaIds.size === 0) return config
  try {
    const batch = await getMediaDownloadUrls([...mediaIds])
    const urlOf = new Map<string, string>()
    for (const [id, entry] of Object.entries(batch.urls ?? {})) {
      if (entry?.url) urlOf.set(id, entry.url)
    }
    const resolveRef = (ref: string | undefined): string | undefined => {
      if (!ref) return undefined
      if (!MEDIA_REF.test(ref)) return ref
      const url = urlOf.get(ref.slice('media:'.length))
      return url ?? fallbackIconFor(config.items.find((i) => i.icon === ref || i.selectedIcon === ref)?.key ?? '')
    }
    return {
      ...config,
      items: config.items.map((item) => {
        const icon = resolveRef(item.icon)
        const selectedIcon = item.selectedIcon !== undefined ? resolveRef(item.selectedIcon) : undefined
        return { ...item, icon: icon || fallbackIconFor(item.key), selectedIcon }
      }),
    }
  } catch {
    // 批量换签整体失败（离线/未登录/媒体服务不可用）：逐项回退内置默认，不让导航停摆。
    return {
      ...config,
      items: config.items.map((item) => ({
        ...item,
        icon: isRenderableIcon(item.icon) && !MEDIA_REF.test(item.icon) ? item.icon : fallbackIconFor(item.key),
        selectedIcon: item.selectedIcon !== undefined && isRenderableIcon(item.selectedIcon) && !MEDIA_REF.test(item.selectedIcon)
          ? item.selectedIcon
          : undefined,
      })),
    }
  }
}

/**
 * 启动拉取服务端底栏配置 → 换签 → 写 storage。任何失败都静默回落到当前本地值：
 * 导航绝不能因为配置拉取失败而停摆。返回生效配置供调用方（H5 外壳）即时重绘。
 */
export async function refreshNavConfig(): Promise<NavConfigRuntime> {
  try {
    const client = await getNavConfig()
    const parsed = parseNavConfig(client)
    const resolved = await resolveMediaIcons(parsed)
    saveNavConfig(resolved)
    return resolved
  } catch {
    return loadNavConfig()
  }
}
