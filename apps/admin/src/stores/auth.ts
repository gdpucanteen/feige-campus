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

  async function login(user: string, password: string, captchaKey?: string, captchaCode?: string): Promise<void> {
    const encrypt = new JSEncrypt()
    encrypt.setPublicKey(publicKey.value)
    const encryptedPassword = encrypt.encrypt(password)
    if (!encryptedPassword) throw new Error('密码加密失败')

    // V58: 图形验证码仅在提供时携带（兼容既有调用方与测试）
    const res = captchaKey && captchaCode
      ? await authApi.adminLogin(user, encryptedPassword, captchaKey, captchaCode)
      : await authApi.adminLogin(user, encryptedPassword)
    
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

  /**
   * 登出并清理本地登录态
   *
   * E1修复: 主动登出时先调用服务端 /v1/auth/logout 吊销 access token 并删除 refresh token，
   * 失败不阻塞本地登出（本地清理照常执行）。
   *
   * @param revoke 是否调用服务端吊销。主动登出（用户点击/页面调用）保持默认 true；
   *               认证失效触发的被动登出（authEvents/401）必须传 false —— 此时 token 已失效，
   *               再调 logout 端点只会得到 401 并再次触发 authEvents 造成循环。
   */
  function logout(revoke = true): void {
    // E1修复: 服务端吊销（必须在清空本地 token 之前发起 —— request() 同步读取模块级 token 构建 Authorization 头）
    if (revoke && token.value) {
      authApi.logout().catch(() => {
        // 服务端登出失败不阻塞本地清理：本地已删除凭据，服务端 token 最多存活至自然过期
        console.warn('服务端登出失败，已保留本地登出')
      })
    }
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
  // E1修复: 被动登出传 revoke=false，避免"401 → 调登出接口 → 再 401"循环
  // BUG-L修复: 保存取消注册函数，HMR 时正确清理监听器，避免多次注册导致 logout 被重复调用
  const _unsubscribeAuthEvents = authEvents.on(() => {
    logout(false)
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
    logout,
  }
})
