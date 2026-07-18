import { defineStore } from 'pinia'
import Taro from '@tarojs/taro'

interface UserVO {
  id: string
  nickname: string
  avatarUrl: string | null
  gender: number
  score: number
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
        accessToken = data.accessToken
        refreshToken = data.refreshToken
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
      // 修复Bug#29: 新用户登录时清除上一个用户的请求缓存，防止跨用户数据泄漏
      Taro.eventCenter.trigger('auth:login')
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
      // 修复: 登出时清除请求缓存，防止下一个用户看到上一个用户的数据
      // requestCache 和 pendingRequests 在 api.ts 模块级定义，这里通过事件通知清除
      Taro.eventCenter.trigger('auth:logout')
    },

    setAccessToken(token: string) {
      this.accessToken = token
      this._persist()
    },

    _persist() {
      try {
        Taro.setStorageSync('feige-auth', JSON.stringify({
          user: this.user,
          accessToken: this.accessToken,
          refreshToken: this.refreshToken,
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
            accessToken: this.accessToken,
            refreshToken: this.refreshToken,
            schoolId: this.schoolId,
          }))
        } catch (retryErr) {
          console.error('Auth持久化重试也失败:', retryErr)
        }
      }
    },
  },
})
