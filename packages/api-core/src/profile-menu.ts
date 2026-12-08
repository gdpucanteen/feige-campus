/**
 * “我的（个人中心）”功能入口的跨端契约（2026-11-22）。
 *
 * 后台低代码编辑器编排入口顺序 / 文案 / 目标页，小程序按同一份配置渲染；
 * 默认值（23 项、4 组、图标与文案键）只在这里维护一次，避免后台与小程序的
 * 入口集合、图标、跳转目标各抄一份后漂移。
 *
 * 约束：
 * - key 是入口身份，必须来自 PROFILE_MENU_CATALOG；后台不能凭空造一个没有图标/兜底文案的入口。
 * - label 为空串 = 使用小程序既有 i18n 文案；填了则作为运营自定义文案覆盖（四端一致，不翻译）。
 * - path 只允许站内 `/v2/` 或 `/pages/`，防止后台把入口配成外链或 javascript:。
 */
export const PROFILE_MENU_GROUP_ORDER = ['trade', 'errand', 'content', 'account'] as const

export type ProfileMenuGroupKey = (typeof PROFILE_MENU_GROUP_ORDER)[number]

export interface ProfileMenuCatalogEntry {
  key: string
  group: ProfileMenuGroupKey
  icon: string
  path: string
  /** 小程序 i18n 键：运营未改文案时的默认显示名。 */
  labelKey: string
  /** 后台编排器的中文默认名（只用于后台展示，不参与小程序渲染）。 */
  labelZh: string
}

export const PROFILE_MENU_CATALOG: readonly ProfileMenuCatalogEntry[] = [
  // 交易与收藏
  { key: 'listing-publish', group: 'trade', icon: 'feige-i-tag-gray', path: '/v2/pages-trade/listing-publish/index', labelKey: 'mini.profile.publishSecondhand', labelZh: '发布二手' },
  { key: 'offers', group: 'trade', icon: 'feige-i-tag-gray', path: '/v2/pages-trade/offers/index', labelKey: 'mini.profile.myOffers', labelZh: '我的还价' },
  { key: 'favorites', group: 'trade', icon: 'feige-i-star-gray', path: '/v2/pages-trade/favorites/index', labelKey: 'mini.profile.statFavorites', labelZh: '我的收藏' },
  { key: 'followed-sellers', group: 'trade', icon: 'feige-i-star-gray', path: '/v2/pages-trade/followed-sellers/index', labelKey: 'mini.profile.menuFollowedSellers', labelZh: '关注的卖家' },
  { key: 'browse-history', group: 'trade', icon: 'feige-i-receipt-gray', path: '/v2/pages-trade/browse-history/index', labelKey: 'mini.secondhandV2.browseHistory', labelZh: '浏览足迹' },
  { key: 'membership', group: 'trade', icon: 'feige-i-crown-gold', path: '/v2/pages-trade/membership/index', labelKey: 'mini.profile.membership', labelZh: '会员中心' },
  { key: 'invite', group: 'trade', icon: 'feige-i-share-gray', path: '/v2/pages-trade/invite/index', labelKey: 'mini.profile.invite', labelZh: '邀请同学' },

  // 跑腿与骑手
  { key: 'errand-order', group: 'errand', icon: 'feige-i-send-gray', path: '/v2/pages-trade/errand-order/index', labelKey: 'mini.profile.errand', labelZh: '校园跑腿' },
  { key: 'rider-onboarding', group: 'errand', icon: 'feige-i-box-gray', path: '/v2/pages-trade/rider-onboarding/index', labelKey: 'mini.profile.riderOnboarding', labelZh: '骑手入驻' },
  { key: 'rider-earnings', group: 'errand', icon: 'feige-i-receipt-indigo', path: '/v2/pages-trade/rider-earnings/index', labelKey: 'mini.errandEarnings.pageTitle', labelZh: '骑手收益' },
  { key: 'rider-invites', group: 'errand', icon: 'feige-i-send-gray', path: '/v2/pages-trade/rider-invites/index', labelKey: 'mini.profile.riderInvites', labelZh: '定向邀约' },
  { key: 'address-book', group: 'errand', icon: 'feige-i-home-gray', path: '/v2/pages-trade/address-book/index', labelKey: 'mini.profile.addressBook', labelZh: '地址簿' },

  // 内容与通知
  { key: 'notifications', group: 'content', icon: 'feige-i-bell-gray', path: '/v2/pages-trade/notifications/index', labelKey: 'mini.profile.notifications', labelZh: '通知中心' },
  { key: 'my-posts', group: 'content', icon: 'feige-i-receipt-gray', path: '/v2/pages/my-posts/index', labelKey: 'mini.myPosts.title', labelZh: '我的帖子' },
  { key: 'subscribe-manage', group: 'content', icon: 'feige-i-bell-gray', path: '/v2/pages/subscribe-manage/index', labelKey: 'mini.subscribe.entryTitle', labelZh: '订阅管理' },
  { key: 'campus', group: 'content', icon: 'feige-i-building-gray', path: '/v2/pages-trade/campus/index', labelKey: 'mini.profile.menuCampus', labelZh: '校园公告' },
  { key: 'growth', group: 'content', icon: 'feige-i-star-gray', path: '/v2/pages/growth/index', labelKey: 'mini.growth.title', labelZh: '我的成长' },

  // 账号与帮助
  { key: 'school-switch', group: 'account', icon: 'feige-i-building-gray', path: '/v2/pages/school-switch/index', labelKey: 'mini.profile.switchSchool', labelZh: '切换学校' },
  { key: 'settings', group: 'account', icon: 'feige-i-gear-gray', path: '/v2/pages/settings/index', labelKey: 'mini.profile.settings', labelZh: '设置' },
  { key: 'security', group: 'account', icon: 'feige-i-shield-gray', path: '/v2/pages-trade/security/index', labelKey: 'mini.profile.accountSecurity', labelZh: '账号安全' },
  { key: 'help', group: 'account', icon: 'feige-i-bell-gray', path: '/v2/pages/help/index', labelKey: 'mini.profile.help', labelZh: '帮助与客服' },
  { key: 'reports', group: 'account', icon: 'feige-i-shield-gray', path: '/v2/pages/reports/index', labelKey: 'mini.profile.myReports', labelZh: '我的举报' },
  { key: 'feedback', group: 'account', icon: 'feige-i-comment-gray', path: '/v2/pages/feedback/index', labelKey: 'mini.profile.feedback', labelZh: '提交反馈' },
]

const CATALOG_BY_KEY = new Map(PROFILE_MENU_CATALOG.map((entry) => [entry.key, entry]))

const MAX_ITEMS = 60
const MAX_LABEL_LENGTH = 24
const MAX_PATH_LENGTH = 256
const KEY_PATTERN = /^[a-z0-9][a-z0-9-]{0,39}$/

export interface ProfileMenuItemConfig {
  key: string
  group: ProfileMenuGroupKey
  /** 空串 = 用小程序既有 i18n 文案；非空 = 运营自定义文案。 */
  label: string
  path: string
}

export function defaultProfileMenuItems(): ProfileMenuItemConfig[] {
  return PROFILE_MENU_CATALOG.map((entry) => ({
    key: entry.key,
    group: entry.group,
    label: '',
    path: entry.path,
  }))
}

export function catalogEntryFor(key: string): ProfileMenuCatalogEntry | undefined {
  return CATALOG_BY_KEY.get(key)
}

function isGroupKey(value: unknown): value is ProfileMenuGroupKey {
  return typeof value === 'string' && (PROFILE_MENU_GROUP_ORDER as readonly string[]).includes(value)
}

/** 只接受站内路径，且不允许路径穿越；外链 / 协议头 / javascript: 一律拒绝。 */
export function isAllowedProfileMenuPath(value: string): boolean {
  const path = value.trim()
  if (!path || path.length > MAX_PATH_LENGTH) return false
  if (!path.startsWith('/v2/') && !path.startsWith('/pages/')) return false
  if (path.includes('..') || path.includes('\\')) return false
  if (path.includes('://')) return false
  return true
}

/**
 * 解析服务端下发的 JSON 串（`profile.menuItems`）。
 * 返回 null = 未配置 / 配置损坏 / 含未知入口，调用方应回落完整默认菜单；绝不半套渲染。
 */
export function parseProfileMenuItems(raw: unknown): ProfileMenuItemConfig[] | null {
  const text = typeof raw === 'string' ? raw.trim() : ''
  if (!text) return null
  let parsed: unknown
  try {
    parsed = JSON.parse(text)
  } catch {
    return null
  }
  if (!Array.isArray(parsed) || parsed.length === 0 || parsed.length > MAX_ITEMS) return null

  const seen = new Set<string>()
  const items: ProfileMenuItemConfig[] = []
  for (const entry of parsed) {
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) return null
    const record = entry as Record<string, unknown>
    const key = typeof record.key === 'string' ? record.key.trim() : ''
    if (!KEY_PATTERN.test(key) || !CATALOG_BY_KEY.has(key) || seen.has(key)) return null
    seen.add(key)
    if (!isGroupKey(record.group)) return null
    const rawLabel = record.label
    if (rawLabel !== undefined && typeof rawLabel !== 'string') return null
    const label = typeof rawLabel === 'string' ? rawLabel.trim() : ''
    if (label.length > MAX_LABEL_LENGTH) return null
    const path = typeof record.path === 'string' ? record.path.trim() : ''
    if (!isAllowedProfileMenuPath(path)) return null
    items.push({ key, group: record.group, label, path })
  }
  return items
}

/** 按分组顺序 + 组内顺序归一，保证保存出去的 JSON 与预览顺序同源。 */
export function orderedProfileMenuItems(items: readonly ProfileMenuItemConfig[]): ProfileMenuItemConfig[] {
  return PROFILE_MENU_GROUP_ORDER.flatMap((group) => items.filter((item) => item.group === group))
}

/** 序列化为 compact JSON；空数组写空串（= 回落默认），避免后台改到一半存出“全隐藏”。 */
export function serializeProfileMenuItems(items: readonly ProfileMenuItemConfig[]): string {
  const ordered = orderedProfileMenuItems(items)
  return ordered.length === 0 ? '' : JSON.stringify(ordered)
}

/**
 * 拖拽/上下移的统一落点算法：key 项移到 toGroup 的第 toIndex 位。
 * 同组时先摘除再插入（索引会左移一位），跨组时按目标组锚点插入；目标组为空则落到组尾。
 */
export function moveProfileMenuItem(
  items: readonly ProfileMenuItemConfig[],
  key: string,
  toGroup: ProfileMenuGroupKey,
  toIndex: number,
): ProfileMenuItemConfig[] {
  const fromIndex = items.findIndex((item) => item.key === key)
  if (fromIndex < 0) return [...items]
  const dragged = items[fromIndex]!
  const rest = items.filter((_, index) => index !== fromIndex)
  const targetItems = rest.filter((item) => item.group === toGroup)
  const clamped = Math.max(0, Math.min(toIndex, targetItems.length))

  let insertIndex: number
  if (clamped >= targetItems.length) {
    const last = targetItems[targetItems.length - 1]
    insertIndex = last ? rest.indexOf(last) + 1 : rest.length
  } else {
    insertIndex = rest.indexOf(targetItems[clamped]!)
  }

  const next = [...rest]
  next.splice(insertIndex, 0, { ...dragged, group: toGroup })
  return next
}
