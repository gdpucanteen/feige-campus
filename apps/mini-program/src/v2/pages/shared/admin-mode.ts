import Taro from '@tarojs/taro'
import { ref } from 'vue'
import type { CurrentUser } from '../../services/api/identity'

/**
 * 管理模式（小程序端管理员）的本地开关与角色判定。
 *
 * <p>模型：
 * <ul>
 *   <li>角色判定只信服务端下发的 {@link CurrentUser.role}（ActorRole 枚举），客户端绝不自行推断；</li>
 *   <li>管理模式开关是**设备本地**偏好（Taro storage）：仅管理员角色可见可开，开启后
 *       feed / 详情页长按出管理菜单、个人中心显示黄色提示条；</li>
 *   <li>非管理员即使存储里残留 true（换号/角色被回收），页面侧仍以 {@link isAdminRole} 为
 *       第一闸门——开关只是"管理员本人的阅读模式"，不构成任何权限证明。</li>
 * </ul>
 */

/** 存储键：带 v2 版本前缀，避免与其它页面的键冲突（与 hidden-contents 同口径）。 */
export const ADMIN_MODE_STORAGE_KEY = 'feige.v2.admin.mode'

/**
 * 内容管理类管理员角色。FINANCE_OPERATOR 只管资金、不管内容，不进管理模式；
 * ANONYMOUS/STUDENT 是普通用户。
 */
export const ADMIN_ROLES: ReadonlySet<CurrentUser['role']> = new Set(['MODERATOR', 'SCHOOL_ADMIN', 'PLATFORM_ADMIN'])

/** 是否内容管理员（角色以服务端 me() 下发为准）。 */
export function isAdminRole(role: CurrentUser['role'] | undefined | null): boolean {
  return Boolean(role) && ADMIN_ROLES.has(role as CurrentUser['role'])
}

function readStored(): boolean {
  try {
    return Taro.getStorageSync(ADMIN_MODE_STORAGE_KEY) === true
  } catch {
    return false
  }
}

/** 管理模式开关（响应式）：模板直接消费；初值来自本地存储。 */
export const adminModeEnabled = ref<boolean>(readStored())

/** 当前是否开启管理模式（只读函数，供脚本侧取用 ref 值）。 */
export function isAdminModeEnabled(): boolean {
  return adminModeEnabled.value
}

/** 切换/设置管理模式：同步写存储（失败仅退化为本次会话生效，不阻塞开关动作）。 */
export function setAdminModeEnabled(on: boolean): void {
  adminModeEnabled.value = on
  try {
    Taro.setStorageSync(ADMIN_MODE_STORAGE_KEY, on)
  } catch {
    // 存储不可用：本次会话态仍生效，只是不跨刷新持久化（与 hidden-contents 同降级口径）。
  }
}

/** 退出登录 / 角色不再是管理员时复位：避免"换了普通账号还残留管理模式"。 */
export function resetAdminMode(): void {
  setAdminModeEnabled(false)
}
