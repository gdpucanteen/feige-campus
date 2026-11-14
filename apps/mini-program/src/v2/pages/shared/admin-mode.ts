import Taro from '@tarojs/taro'
import { adminModeEnabled, refreshAbilities, resetAbilities } from './abilities'
import type { CurrentUser } from '../../services/api/identity'

/**
 * 管理视角（兼容层，2026-11-07 起改为**能力驱动**）。
 *
 * <p>历史：这里曾经维护一个角色白名单（`MODERATOR/SCHOOL_ADMIN/PLATFORM_ADMIN`）与
 * 本地开关 `feige.v2.admin.mode`。白名单与服务端细粒度 RBAC 错位，已移除；现在的唯一事实
 * 来源是 `GET /api/v2/auth/permissions`（见 {@link ./abilities}）。
 *
 * <p>本文件保留两个导出名，避免一次性改动所有调用点：
 * <ul>
 *   <li>{@link adminModeEnabled} —— "当前是否有任一管理能力"，模板直接消费；</li>
 *   <li>{@link setAdminRole} —— 页面在 `me()` 回来后调用一次，语义已变为"刷新权限"，
 *       参数仅为兼容旧签名而保留，**不再**参与任何判定。</li>
 * </ul>
 * 新代码请直接 `can('forum.contents')` 这类能力查询，不要再判断角色。
 */

export { adminModeEnabled }

/**
 * 页面拿到 `me()` 结果后触发权限刷新。
 *
 * @param _role 兼容旧签名；**不使用**。角色不再参与管理 UI 的判定。
 *
 * <p>为什么不在这里做角色→权限的本地映射：内置角色的权限集在服务端
 * `AdminPermissionCatalog` 里维护，客户端复制一份必然漂移（这次错位就是这么来的）。
 */
export function setAdminRole(_role?: CurrentUser['role'] | null): void {
  void refreshAbilities()
}

/** 退出登录 / 换号 / 切校：清空能力缓存，避免下一个身份继承管理 UI。 */
export function resetAdminMode(): void {
  resetAbilities()
}

/** 被服务端 403 拒绝后调用：强制重拉权限，让 UI 立刻收敛到真实状态。 */
export function refreshAdminMode(): Promise<void> {
  return refreshAbilities(true)
}

/** 旧存储键：仅用于清理历史遗留值（角色白名单时代写入的 true/false）。 */
export const ADMIN_MODE_STORAGE_KEY = 'feige.v2.admin.mode'

/** 清理历史开关残留（新模型不再读取该键）。 */
export function clearLegacyAdminModeFlag(): void {
  try {
    Taro.removeStorageSync(ADMIN_MODE_STORAGE_KEY)
  } catch {
    // 存储不可用：无残留可清。
  }
}
