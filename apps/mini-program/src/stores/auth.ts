import { defineStore } from 'pinia'
import Taro from '@tarojs/taro'
import { injectAuthState, notifyCacheClear, type AuthStateProvider } from '@/services/api/auth-di'

/**
 * F8修复: Token存储安全增强
 * 小程序环境无 btoa/atob，使用简单的 hex 编码层防止 Token 明文存储
 * 注意: 这不是加密，只是混淆层，真正的安全需要后端 httpOnly Cookie
 */
const encodeToken = (token: string): string => {
  try {
    // 将每个字符转为 hex 编码，防止明文直接暴露
    return Array.from(token)
      .map(c => c.charCodeAt(0).toString(16).padStart(2, '0'))
      .join('')
  } catch {
    return token
  }
}
const decodeToken = (encoded: string): string => {
  try {
    // hex 解码
    let result = ''
    for (let i = 0; i < encoded.length; i += 2) {
      result += String.fromCharCode(parseInt(encoded.slice(i, i + 2), 16))
    }
    return result
  } catch {
    return encoded
  }
}

interface UserVO {
  id: string
  nickname: string
  nickName?: string
  avatarUrl: string | null
  headimgUrl?: string
  gender: number
  sex?: number
  score: number
  introduction?: string
  city?: string
  stuNum?: string
}

interface AuthState {
  user: UserVO | null
  accessToken: string | null
  refreshToken: string | null
  isAuthenticated: boolean
  schoolId: number
}

export const useAuthStore = defineStore('auth', {
  state: (): AuthState => {
    // 从 Taro Storage 恢复
    let user: UserVO | null = null
    let accessToken: string | null = null
    let refreshToken: string | null = null
    let schoolId = 1
    try {
      const saved = Taro.getStorageSync('feige-auth')
      if (saved) {
        const data = JSON.parse(saved)
        user = data.user
        // F8修复: 解码存储中的 Token
        accessToken = data.accessToken ? decodeToken(data.accessToken) : null
        refreshToken = data.refreshToken ? decodeToken(data.refreshToken) : null
        schoolId = data.schoolId || 1
      }
    } catch (e) {
      // M20修复: 不再静默吞掉异常，记录错误以便排查存储损坏问题
      console.error('[Auth] Storage 恢复失败，可能是数据损坏:', e)
      // 清除损坏的存储数据
      try { Taro.removeStorageSync('feige-auth') } catch (e) { console.warn('清除存储失败', e) }
    }
    return { user, accessToken, refreshToken, isAuthenticated: !!accessToken, schoolId }
  },

  actions: {
    login(data: { user: UserVO; accessToken: string; refreshToken: string; schoolId?: number }) {
      this.user = data.user
      this.accessToken = data.accessToken
      this.refreshToken = data.refreshToken
      this.isAuthenticated = true
      if (data.schoolId) this.schoolId = data.schoolId
      this._persist()
      // P3-12修复: 通过 auth-di 通知缓存清理（替代 Taro.eventCenter.trigger('auth:login')）
      notifyCacheClear()
    },

    setSchoolId(schoolId: number) {
      this.schoolId = schoolId
      this._persist()
    },

    logout() {
      this.user = null
      this.accessToken = null
      this.refreshToken = null
      this.isAuthenticated = false
      Taro.removeStorageSync('feige-auth')
      Taro.removeTabBarBadge({ index: 1 })
      // P3-12修复: 通过 auth-di 通知缓存清理（替代 Taro.eventCenter.trigger('auth:logout')）
      notifyCacheClear()
    },

    setAccessToken(token: string) {
      this.accessToken = token
      this._persist()
    },

    setRefreshToken(token: string) {
      this.refreshToken = token
      this._persist()
    },

    _persist() {
      try {
        // F8修复: Token 编码后存储，防止明文暴露
        Taro.setStorageSync('feige-auth', JSON.stringify({
          user: this.user,
          accessToken: this.accessToken ? encodeToken(this.accessToken) : null,
          refreshToken: this.refreshToken ? encodeToken(this.refreshToken) : null,
          schoolId: this.schoolId,
        }))
      } catch (err) {
        // 修复 C10: 持久化失败不再静默，记录错误并重试
        console.error('Auth持久化失败:', err)
        // 重试一次
        // 修复Bug#28: 重试时必须包含user字段，否则首次失败后重试成功会丢失用户信息
        try {
          Taro.setStorageSync('feige-auth', JSON.stringify({
            user: this.user,
            accessToken: this.accessToken ? encodeToken(this.accessToken) : null,
            refreshToken: this.refreshToken ? encodeToken(this.refreshToken) : null,
            schoolId: this.schoolId,
          }))
        } catch (retryErr) {
          console.error('Auth持久化重试也失败:', retryErr)
        }
      }
    },
  },
})

// P3-12修复: 注入认证状态提供者到 core.ts 的依赖注入容器
// 延迟注入：在首次 useAuthStore() 调用后执行
let _injected = false
const _originalUseAuthStore = useAuthStore
export function useAuthStoreInjected() {
  const store = _originalUseAuthStore()
  if (!_injected) {
    _injected = true
    injectAuthState({
      getAccessToken: () => store.accessToken,
      getRefreshToken: () => store.refreshToken,
      getSchoolId: () => store.schoolId,
      setAccessToken: (token: string) => store.setAccessToken(token),
      setRefreshToken: (token: string) => store.setRefreshToken(token),
      logout: () => store.logout(),
    } satisfies AuthStateProvider)
  }
  return store
}
