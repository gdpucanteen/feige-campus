/**
 * 全站皮肤策略（2026-11-30）的端上解析层。
 *
 * <p>策略随底栏配置（V107 {@code /api/v2/nav-config}）一起下发，形状为
 * {@code { skin, policy, tabBarFollowSkin }}；这里只做"白名单校验 + 缺省补齐"，
 * 不碰网络与响应式状态，避免 theme.ts 为了读一个 storage 而拉起 API 客户端。
 *
 * <p>三态语义（与服务端 NavConfigService.NavSkinPolicy 对齐）：
 * <ul>
 *   <li>{@code USER_CHOICE}：skin 只是未选择用户的默认值，本地选择优先；</li>
 *   <li>{@code FORCED}：skin 对全量用户强制生效，端上设置页置灰；</li>
 *   <li>{@code tabBarFollowSkin}：底栏是否用当前皮肤色板（管理端开关）。</li>
 * </ul>
 *
 * <p>storage 读的是底栏配置本体（{@code feige_nav_config_v1}），冷启动时先按上次下发的策略
 * 着色，等 {@code refreshNavConfig()} 回来后再由 theme.ts 覆盖成最新值。
 */
import Taro from '@tarojs/taro'
import { isSkinId, type SkinId } from './ui-skins'

export type SkinPolicyMode = 'USER_CHOICE' | 'FORCED'

export interface SkinPolicy {
  /** 默认皮肤（FORCED 时即强制皮肤） */
  skin: SkinId
  /** 用户可自选 / 管理员强制 */
  policy: SkinPolicyMode
  /** 底栏背景与选中色是否跟随当前皮肤 */
  tabBarFollowSkin: boolean
}

export const DEFAULT_SKIN_POLICY: SkinPolicy = {
  skin: 'threads',
  policy: 'USER_CHOICE',
  tabBarFollowSkin: false,
}

/** 底栏配置 storage key（与 nav-config.ts 的 NAV_STORAGE_KEY 同值；此处写死避免循环依赖）。 */
const NAV_CONFIG_STORAGE_KEY = 'feige_nav_config_v1'

function unwrapStorage(raw: unknown): unknown {
  let value = raw
  if (typeof value === 'string') {
    try {
      const parsed = JSON.parse(value)
      value = parsed && typeof parsed === 'object' && 'data' in parsed ? (parsed as { data: unknown }).data : parsed
    } catch {
      return undefined
    }
  }
  if (typeof value === 'string') {
    try { value = JSON.parse(value) } catch { return undefined }
  }
  return value
}

/** 解析服务端/本地策略；任何非法字段回落缺省，绝不把未知皮肤放给页面。 */
export function parseSkinPolicy(raw: unknown): SkinPolicy {
  if (!raw || typeof raw !== 'object') return DEFAULT_SKIN_POLICY
  const source = raw as Record<string, unknown>
  const skin = isSkinId(source.skin) ? source.skin : DEFAULT_SKIN_POLICY.skin
  const policy = source.policy === 'FORCED' ? 'FORCED' : 'USER_CHOICE'
  return {
    skin,
    policy,
    tabBarFollowSkin: source.tabBarFollowSkin === true,
  }
}

/** 从上次下发的底栏配置里读策略（冷启动首帧用；无配置时回落缺省）。 */
export function readStoredSkinPolicy(): SkinPolicy {
  try {
    const raw = unwrapStorage(Taro.getStorageSync(NAV_CONFIG_STORAGE_KEY))
    if (!raw || typeof raw !== 'object') return DEFAULT_SKIN_POLICY
    return parseSkinPolicy((raw as { skinPolicy?: unknown }).skinPolicy)
  } catch {
    return DEFAULT_SKIN_POLICY
  }
}
