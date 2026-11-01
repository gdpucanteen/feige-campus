import Taro from '@tarojs/taro'
import { ref } from 'vue'
import type { CurrentUser } from '../../services/api/identity'

/**
 * 管理视角（小程序端管理员）的角色驱动开关与角色判定。
 *
 * <p>模型（2026-11-01 PM 审查改造，开关 → 身份驱动）：
 * <ul>
 *   <li>角色判定只信服务端下发的 {@link CurrentUser.role}（ActorRole 枚举），客户端绝不自行推断；</li>
 *   <li>管理视角由**服务端角色直接驱动**：me() 回来后 setAdminRole(role) 是唯一写入路径——
 *       管理员打开应用即处于管理视角（feed / 详情页长按出管理菜单、个人中心显示身份提示条），
 *       无需任何手动开启动作；</li>
 *   <li>非管理员即使存储里残留 true（换号/角色被回收），setAdminRole(false) 与页面侧
 *       {@link isAdminRole} 第一闸门双重兜底——视角只是"管理员本人的阅读模式"，
 *       不构成任何权限证明；管理动作的裁决永远在服务端。</li>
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

/** 管理视角（响应式）：模板直接消费。写入者只有一个——setAdminRole 按服务端角色回填。 */
export const adminModeEnabled = ref<boolean>(readStored())

/** 当前是否处于管理视角（只读函数，供脚本侧取用 ref 值）。 */
export function isAdminModeEnabled(): boolean {
  return adminModeEnabled.value
}

/**
 * 按服务端下发的角色回填管理视角（2026-11-01 PM 审查改造：开关 → 身份驱动）。
 *
 * <p>此前管理员要先进"我的"页手动开管理模式，长按菜单才出管理动作——手机上管理
 * 天然要"打开就能管"，不该多一步开关。现在唯一写入路径是 me() 回来后的 setAdminRole：
 * 管理员角色 → 视角常开；普通用户/角色被回收 → 自动关闭。setAdminModeEnabled 仅保留
 * 给测试与旧调用兼容，页面不再把开关暴露给用户。
 */
export function setAdminRole(role: CurrentUser['role'] | undefined | null): void {
  setAdminModeEnabled(isAdminRole(role))
}

/** 同步写存储（失败仅退化为本次会话生效，不阻塞回填动作）。 */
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
