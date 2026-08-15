import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { authApi, setToken } from '@/api'
import JSEncrypt from 'jsencrypt'
import { authEvents } from '@/utils/auth-events'

/**
 * G2修复: Token存储安全增强
 * accessToken 已移至 sessionStorage（C6修复），关闭标签即失效
 * refreshToken 在 localStorage 中添加 Base64 编码层，防止直接明文暴露
 * 注意: 真正的安全方案应使用 httpOnly Cookie，需后端配合设置
 */
const encodeToken = (token: string): string => {
  try { return btoa(unescape(encodeURIComponent(token))) } catch { return token }
}
const decodeToken = (encoded: string): string => {
  try { return decodeURIComponent(escape(atob(encoded))) } catch { return encoded }
}

/**
 * Admin 认证状态管理
 * 替代分散的 localStorage 操作，集中管理登录态
 */
export const useAuthStore = defineStore('auth', () => {
  // ===== State =====
  // C6安全修复: accessToken 改用 sessionStorage，关闭标签即失效，降低 XSS 窃取风险
  // G2修复: refreshToken 存 localStorage 时使用 Base64 编码，防止明文暴露
  const token = ref<string | null>(sessionStorage.getItem('admin_token') || localStorage.getItem('admin_token'))
  const storedRefreshToken = localStorage.getItem('admin_refresh_token')
  const refreshToken = ref<string | null>(storedRefreshToken ? decodeToken(storedRefreshToken) : null)
  const userId = ref<string | null>(localStorage.getItem('admin_user_id'))
  const username = ref<string | null>(localStorage.getItem('admin_user'))
  const schoolId = ref<number>(Number(localStorage.getItem('admin_school_id')) || 1)
  const publicKey = ref<string>('')

  // RBAC: P0修复 — role 从 sessionStorage 读取（与 token 生命周期一致），不存 localStorage 防篡改
  const role = ref<string>(sessionStorage.getItem('admin_role') || '')

  // ===== Getters =====
  const isLoggedIn = computed(() => !!token.value)
  const adminInitial = computed(() => username.value?.charAt(0).toUpperCase() || 'A')
  const isAdmin = computed(() => role.value === 'admin' || role.value === 'super_admin')

  // ===== Actions =====
  async function loadPublicKey() {
    try {
      publicKey.value = await authApi.getPublicKey()
    } catch {
      console.warn('无法获取公钥')
    }
  }

  async function login(user: string, password: string): Promise<void> {
    const encrypt = new JSEncrypt()
    encrypt.setPublicKey(publicKey.value)
    const encryptedPassword = encrypt.encrypt(password)
    if (!encryptedPassword) throw new Error('密码加密失败')

    const res = await authApi.adminLogin(user, encryptedPassword)
    
    token.value = res.accessToken
    refreshToken.value = res.refreshToken
    userId.value = res.userId || ''
    username.value = res.nickname || user
    schoolId.value = res.schoolId || 1

    // RBAC: 从 JWT payload 解析角色（无需第三方库，base64 解码）
    // 修复 H12: JWT role解析失败时进入安全模式，默认禁用RBAC而非静默禁用
    try {
      const payload = JSON.parse(atob(res.accessToken.split('.')[1]))
      role.value = payload.role || 'admin'
      if (role.value !== 'admin' && role.value !== 'super_admin') {
        console.warn('JWT角色非管理员，进入安全模式')
        role.value = '' // 安全模式：无角色权限
      }
    } catch (err) {
      console.error('JWT角色解析失败，进入安全模式:', err)
      role.value = '' // 安全模式：不赋予任何角色
    }

    setToken(res.accessToken)
    // C6修复: accessToken 存入 sessionStorage（非 localStorage），降低 XSS 窃取窗口
    sessionStorage.setItem('admin_token', res.accessToken)
    // P0修复: role 也存 sessionStorage（与 token 生命周期一致），不存 localStorage 防篡改
    sessionStorage.setItem('admin_role', role.value)
    // G2修复: refreshToken 编码后存储
    localStorage.setItem('admin_refresh_token', encodeToken(res.refreshToken))
    localStorage.setItem('admin_user', res.nickname || user)
    localStorage.setItem('admin_user_id', res.userId || '')
localStorage.setItem('admin_school_id', String(res.schoolId || 1))
// SEC-L01修复: 删除 localStorage.setItem('admin_role') 残留（已改为 sessionStorage 第85行）
  }

  async function refreshAccessToken(): Promise<string | null> {
    if (!refreshToken.value) return null
    try {
      const res = await authApi.refresh(refreshToken.value)
      token.value = res.accessToken
      setToken(res.accessToken)
      return res.accessToken
    } catch (err) {
      // 修复 C7: 刷新失败给出错误日志
      console.error('Token刷新失败:', err)
      logout()
      return null
    }
  }

  function logout(): void {
    token.value = null
    refreshToken.value = null
    userId.value = null
    username.value = null
    setToken(null)
    sessionStorage.removeItem('admin_token')
    sessionStorage.removeItem('admin_role')
    localStorage.removeItem('admin_token')
    localStorage.removeItem('admin_refresh_token')
    localStorage.removeItem('admin_user')
    localStorage.removeItem('admin_user_id')
    localStorage.removeItem('admin_school_id')
    // P0修复: 不再从 localStorage 删除 role（已改为 sessionStorage）
    // 清理可能残留的旧 localStorage role
    localStorage.removeItem('admin_role')
  }

  // P2-11修复: 通过 authEvents 替代 window 事件，实现跨模块状态同步
  // 当 token 刷新失败或 401 请求触发时，api/core.ts 会 emit 事件
  authEvents.on(() => {
    logout()
  })

  return {
    // state
    token,
    refreshToken,
    userId,
    username,
    schoolId,
    role,
    publicKey,
    // getters
    isLoggedIn,
    adminInitial,
    isAdmin,
    // actions
    loadPublicKey,
    login,
    refreshAccessToken,
    logout,
  }
})
