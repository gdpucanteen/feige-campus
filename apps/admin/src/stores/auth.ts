import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { authApi, setToken } from '@/api'
// BUG-5修复: 直接从 core.ts 导入缓存清理（避免经由 barrel 引入无关模块）
import { clearRequestCache } from '@/api/core'
import JSEncrypt from 'jsencrypt'
import { authEvents } from '@/utils/auth-events'

/**
 * G2修复: Token存储安全增强
 * accessToken 已移至 sessionStorage（C6修复），关闭标签即失效
 * refreshToken 在 localStorage 中添加 Base64 编码层，防止直接明文暴露
 * 注意: 真正的安全方案应使用 httpOnly Cookie，需后端配合设置
 *
 * BUG-C修复: 替换已废弃的 escape()/unescape() 为现代 TextEncoder/TextDecoder
 * escape/unescape 已从 ECMAScript 规范中移除，未来浏览器可能不再支持。
 */

// BUG-C修复: 统一的 Base64 + UTF-8 编解码，替代废弃的 escape/unescape
function utf8ToBase64(str: string): string {
  try {
    const bytes = new TextEncoder().encode(str)
    let binary = ''
    bytes.forEach(b => { binary += String.fromCharCode(b) })
    return btoa(binary)
  } catch { return str }
}

function base64ToUtf8(b64: string): string | null {
  try {
    const binary = atob(b64)
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
    return new TextDecoder().decode(bytes)
  } catch { return null }
}

const encodeToken = (token: string): string => utf8ToBase64(token)
// FE-API-01修复: decodeToken 返回 null 而非原始字符串，避免非 Base64 编码的 token 被直接使用
const decodeToken = (encoded: string): string | null => base64ToUtf8(encoded)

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
  const userId = ref<string | null>(sessionStorage.getItem('admin_user_id') || localStorage.getItem('admin_user_id'))
  const username = ref<string | null>(localStorage.getItem('admin_user'))
  const schoolId = ref<number>(Number(sessionStorage.getItem('admin_school_id') || localStorage.getItem('admin_school_id')) || 1)
  const publicKey = ref<string>('')

  // RBAC: P0修复 — role 从 sessionStorage 读取（与 token 生命周期一致），不存 localStorage 防篡改
  const role = ref<string>(sessionStorage.getItem('admin_role') || '')

  // ===== Getters =====
  const isLoggedIn = computed(() => !!token.value)
  const adminInitial = computed(() => username.value?.charAt(0).toUpperCase() || 'A')
  const isAdmin = computed(() => role.value === 'admin' || role.value === 'super_admin')

  // #115修复: RSA公钥缓存增加TTL(1小时)和版本校验
  const PUBLIC_KEY_TTL = 60 * 60 * 1000 // 1小时
  const publicKeyCache = ref<{ key: string; timestamp: number } | null>(null)

  // ===== Actions =====
  async function loadPublicKey() {
    // 检查缓存是否有效
    if (publicKeyCache.value && publicKeyCache.value.key) {
      const elapsed = Date.now() - publicKeyCache.value.timestamp
      if (elapsed < PUBLIC_KEY_TTL) {
        publicKey.value = publicKeyCache.value.key
        return
      }
    }
    try {
      const key = await authApi.getPublicKey()
      publicKey.value = key
      publicKeyCache.value = { key, timestamp: Date.now() }
    } catch {
      // 缓存失效时尝试使用旧缓存
      if (publicKeyCache.value?.key) {
        publicKey.value = publicKeyCache.value.key
        console.warn('公钥刷新失败，使用缓存公钥')
      } else {
        console.warn('无法获取公钥')
      }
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
    // #209修复: userId/schoolId 也存 sessionStorage（与 token 生命周期一致）
    sessionStorage.setItem('admin_user_id', res.userId || '')
    sessionStorage.setItem('admin_school_id', String(res.schoolId || 1))
    // SEC-L01修复: 删除 localStorage.setItem('admin_role') 残留（已改为 sessionStorage 第85行）
    // BUG-5修复: 防御性清空登录前的任何 GET 缓存残留（缓存键不含用户身份）
    clearRequestCache()
  }

  async function refreshAccessToken(): Promise<string | null> {
    // Bug #10: 不在 auth store 中独立刷新 token，委托给 api/core.ts 的 ensureValidToken
    // 避免两套刷新逻辑并发执行导致 token 轮换冲突
    // 此方法保留用于路由守卫等外部调用，但实际刷新逻辑由 core.ts 处理
    // 如果 token 已存在，直接返回
    if (token.value) return token.value
    // token 不存在时，通过 authEvents 触发 core.ts 的刷新流程
    authEvents.emit({ reason: 'token_refresh_failed' })
    return null
  }

  function logout(): void {
    // BUG-5修复: 清空 core.ts 模块级 GET 请求缓存（缓存键不含用户身份，
    // 否则同一标签页换账号登录后 5 秒 TTL 内可读到上一账号的数据快照）
    clearRequestCache()
    token.value = null
    refreshToken.value = null
    userId.value = null
    username.value = null
    // #115修复: 清除公钥缓存
    publicKeyCache.value = null
    setToken(null)
    sessionStorage.removeItem('admin_token')
    sessionStorage.removeItem('admin_role')
    sessionStorage.removeItem('admin_user_id')
    sessionStorage.removeItem('admin_school_id')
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
  // BUG-L修复: 保存取消注册函数，HMR 时正确清理监听器，避免多次注册导致 logout 被重复调用
  const _unsubscribeAuthEvents = authEvents.on(() => {
    logout()
  })

  // BUG-L修复: HMR 时取消注册旧监听器
  if (import.meta.hot) {
    import.meta.hot.dispose(() => {
      _unsubscribeAuthEvents()
    })
  }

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
