/**
 * 个人中心（"我的"页）功能入口配置（2026-11-22）。
 *
 * 两个服务端键：
 * - profile.menuLayout：0=旧单列，1=分组 4 列图标宫格（默认），2=分组 2 列横向卡片，
 *   3=分组 5 列图标 Dock，4=3 列彩色图标卡，5=2 列拼图 Bento，6=分组玻璃面板。
 * - profile.menuItems：后台低代码编辑器编排的入口数组（顺序/文案/目标页/分组）。
 *
 * 单飞加载 + 会话内缓存；一次请求同时取版式与入口配置，避免进页发两次设置请求。
 * 拉取失败按默认宫格 + 内置 23 项降级并清空 inflight，下一次进页重试——
 * 不能让一次瞬时故障把用户永久打回 23 行单列或把入口清空。
 */
import { parseProfileMenuItems, type ProfileMenuItemConfig } from '@feige/api-core'
import { getForumSettingsClient } from '../../services/api/content'

export type ProfileMenuLayout = 'list' | 'grid' | 'bento' | 'dock' | 'tiles' | 'mosaic' | 'glass'

export const DEFAULT_PROFILE_MENU_LAYOUT: ProfileMenuLayout = 'grid'

const BY_MODE: Record<number, ProfileMenuLayout> = {
  0: 'list',
  1: 'grid',
  2: 'bento',
  3: 'dock',
  4: 'tiles',
  5: 'mosaic',
  6: 'glass',
}

export interface ProfileMenuConfig {
  layout: ProfileMenuLayout
  /** null = 未配置 / 配置损坏：页面回落内置 23 项。 */
  items: ProfileMenuItemConfig[] | null
}

let cached: ProfileMenuConfig | null = null
let inflight: Promise<ProfileMenuConfig> | null = null

/** 同步取当前生效版式：未加载完成时按默认分组宫格渲染，页面不等待配置。 */
export function profileMenuLayout(): ProfileMenuLayout {
  return cached?.layout ?? DEFAULT_PROFILE_MENU_LAYOUT
}

/** 同步取当前生效入口配置：未加载完成时 null（页面按内置菜单渲染）。 */
export function profileMenuItemConfigs(): ProfileMenuItemConfig[] | null {
  return cached?.items ?? null
}

/** 把查询串里的调试覆盖值收窄到合法版式；非法值返回 null，交回服务端设置。 */
export function parseProfileMenuLayout(raw: unknown): ProfileMenuLayout | null {
  const value = String(raw ?? '').trim()
  return value === 'list' || value === 'grid' || value === 'bento' || value === 'dock'
    || value === 'tiles' || value === 'mosaic' || value === 'glass'
    ? value
    : null
}

export function loadProfileMenuConfig(): Promise<ProfileMenuConfig> {
  if (cached) return Promise.resolve(cached)
  if (!inflight) {
    inflight = Promise.resolve()
      .then(() => getForumSettingsClient())
      .then((res) => {
        const mode = Number(res.values['profile.menuLayout'])
        const next: ProfileMenuConfig = {
          layout: BY_MODE[mode] ?? DEFAULT_PROFILE_MENU_LAYOUT,
          items: parseProfileMenuItems(res.values['profile.menuItems']),
        }
        cached = next
        return next
      })
      .catch(() => {
        inflight = null
        return { layout: DEFAULT_PROFILE_MENU_LAYOUT, items: null }
      })
  }
  return inflight
}

export function loadProfileMenuLayout(): Promise<ProfileMenuLayout> {
  return loadProfileMenuConfig().then((config) => config.layout)
}

export function loadProfileMenuItems(): Promise<ProfileMenuItemConfig[] | null> {
  return loadProfileMenuConfig().then((config) => config.items)
}

/** 测试隔离用：清空会话内缓存（生产代码不得调用）。 */
export function resetProfileMenuLayout(): void {
  cached = null
  inflight = null
}
