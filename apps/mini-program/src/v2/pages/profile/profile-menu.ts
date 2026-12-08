/**
 * 个人中心功能入口的单一事实源（2026-11-22）。
 *
 * 入口身份/图标/默认文案键/默认目标页来自 `@feige/api-core` 的 PROFILE_MENU_CATALOG，
 * 后台低代码编辑器与小程序共用同一份目录；本文件只负责把目录组织成页面可渲染的分组，
 * 并把后台编排结果（顺序 / 自定义文案 / 目标页 / 分组）套进同一结构。
 */
import {
  PROFILE_MENU_CATALOG,
  PROFILE_MENU_GROUP_ORDER,
  catalogEntryFor,
  type ProfileMenuGroupKey,
  type ProfileMenuItemConfig,
} from '@feige/api-core'

export interface ProfileMenuEntry {
  key: string
  labelKey: string
  /** 运营自定义文案；未填时页面回退 labelKey 的 i18n 文案。 */
  label?: string
  icon: string
  url: string
}

export interface ProfileMenuGroup {
  key: ProfileMenuGroupKey
  titleKey: string
  entries: ProfileMenuEntry[]
}

export interface ProfileMenuView {
  groups: ProfileMenuGroup[]
  entries: ProfileMenuEntry[]
}

const GROUP_TITLE_KEYS: Record<ProfileMenuGroupKey, string> = {
  trade: 'mini.profile.menuGroupTrade',
  errand: 'mini.profile.menuGroupErrand',
  content: 'mini.profile.menuGroupContent',
  account: 'mini.profile.menuGroupAccount',
}

function entryFromCatalog(key: string): ProfileMenuEntry {
  const catalog = catalogEntryFor(key)
  if (!catalog) throw new Error(`unknown profile menu entry: ${key}`)
  return { key: catalog.key, labelKey: catalog.labelKey, icon: catalog.icon, url: catalog.path }
}

export const PROFILE_MENU_GROUPS: ProfileMenuGroup[] = PROFILE_MENU_GROUP_ORDER.map((group) => ({
  key: group,
  titleKey: GROUP_TITLE_KEYS[group],
  entries: PROFILE_MENU_CATALOG.filter((item) => item.group === group).map((item) => entryFromCatalog(item.key)),
}))

/** 旧单列模式使用：保持原先 23 行自上而下的顺序（分组顺序不适用于列表）。 */
const CLASSIC_ORDER = [
  'notifications', 'my-posts', 'subscribe-manage', 'campus', 'favorites', 'followed-sellers',
  'browse-history', 'membership', 'growth', 'listing-publish', 'rider-onboarding', 'rider-earnings',
  'rider-invites', 'errand-order', 'address-book', 'offers', 'invite', 'help', 'reports',
  'feedback', 'school-switch', 'settings', 'security',
]

export const PROFILE_MENU_ENTRIES: ProfileMenuEntry[] = CLASSIC_ORDER.map(entryFromCatalog)

/**
 * 后台编排 → 页面渲染结构。
 * `null`（未配置 / 配置损坏 / 无法解析）= 完整内置菜单，绝不半套渲染。
 * 自定义文案为空串时仍走 i18n，避免运营随手保存把四端文案都变成空标签。
 */
export function buildProfileMenuView(items: readonly ProfileMenuItemConfig[] | null | undefined): ProfileMenuView {
  if (!items || items.length === 0) {
    return { groups: PROFILE_MENU_GROUPS, entries: PROFILE_MENU_ENTRIES }
  }
  const mapped: ProfileMenuEntry[] = []
  for (const item of items) {
    const catalog = catalogEntryFor(item.key)
    if (!catalog) continue
    mapped.push({
      key: catalog.key,
      labelKey: catalog.labelKey,
      label: item.label.trim() || undefined,
      icon: catalog.icon,
      url: item.path.trim() || catalog.path,
    })
  }
  if (mapped.length === 0) {
    return { groups: PROFILE_MENU_GROUPS, entries: PROFILE_MENU_ENTRIES }
  }
  const groups = PROFILE_MENU_GROUP_ORDER
    .map((group) => ({
      key: group,
      titleKey: GROUP_TITLE_KEYS[group],
      entries: mapped.filter((entry) => {
        const item = items.find((candidate) => candidate.key === entry.key)
        return item?.group === group
      }),
    }))
    .filter((group) => group.entries.length > 0)
  return { groups, entries: groups.flatMap((group) => group.entries) }
}
