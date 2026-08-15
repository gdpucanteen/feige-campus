/**
 * P3-12修复: Token & SchoolId 依赖注入 — 替代 core.ts 中的动态 import + Taro.eventCenter
 *
 * 问题:
 *   core.ts 使用 `await import('@/stores/auth')` 动态导入 auth store，
 *   并通过 Taro.eventCenter.on('auth:logout'/'auth:login') 监听缓存清理。
 *   这些是避免循环依赖的兼容代码 (COMPAT-002, COMPAT-003)。
 *
 * 方案:
 *   将 Token 和 SchoolId 的读取解耦为一个轻量的注入器模块。
 *   auth store 在初始化时调用 injectAuthState 注入 getter/setter，
 *   core.ts 直接从注入器读取，无需动态 import。
 *   登出/登录时的缓存清理也通过注入器回调通知。
 *
 * 优势:
 *   - 消除动态 import 的性能开销和类型不安全
 *   - 消除 Taro.eventCenter 的事件名魔法字符串
 *   - 类型安全的依赖注入
 */

/** 认证状态接口 — core.ts 只需这些信息 */
export interface AuthStateProvider {
  /** 获取当前 accessToken */
  getAccessToken(): string | null
  /** 获取当前 refreshToken */
  getRefreshToken(): string | null
  /** 获取当前 schoolId */
  getSchoolId(): number
  /** 设置新的 accessToken（token 刷新后调用） */
  setAccessToken(token: string): void
  /** 设置新的 refreshToken（轮换后调用） */
  setRefreshToken(token: string): void
  /** 登出 */
  logout(): void
}

/** 缓存清理回调类型 */
type CacheClearHandler = () => void

// ============ 依赖注入容器 ============

let _provider: AuthStateProvider | null = null
const _cacheClearHandlers = new Set<CacheClearHandler>()

/**
 * 注入认证状态提供者（由 auth store 初始化时调用）
 */
export function injectAuthState(provider: AuthStateProvider): void {
  _provider = provider
}

/**
 * 获取已注入的认证状态提供者
 * 如果未注入，返回一个默认的降级实现（从 Taro Storage 直接读取）
 */
export function getAuthProvider(): AuthStateProvider {
  if (_provider) return _provider

  // 降级实现：从 Taro Storage 直接读取（在 auth store 初始化前可能被调用）
  // eslint-disable-next-line @typescript-eslint/no-require-imports
  const Taro = require('@tarojs/taro')
  return {
    getAccessToken() {
      try {
        const saved = Taro.getStorageSync('feige-auth')
        if (saved) {
          const data = JSON.parse(saved)
          return data.accessToken ? _decodeHex(data.accessToken) : null
        }
      } catch { /* ignore */ }
      return null
    },
    getRefreshToken() {
      try {
        const saved = Taro.getStorageSync('feige-auth')
        if (saved) {
          const data = JSON.parse(saved)
          return data.refreshToken ? _decodeHex(data.refreshToken) : null
        }
      } catch { /* ignore */ }
      return null
    },
    getSchoolId() {
      try {
        const saved = Taro.getStorageSync('feige-auth')
        if (saved) {
          const data = JSON.parse(saved)
          return data.schoolId || 1
        }
      } catch { /* ignore */ }
      return 1
    },
    setAccessToken(_token: string) {
      // 降级模式下不支持写入
    },
    setRefreshToken(_token: string) {
      // 降级模式下不支持写入
    },
    logout() {
      try { Taro.removeStorageSync('feige-auth') } catch { /* ignore */ }
    },
  }
}

/**
 * 注册缓存清理回调（替代 Taro.eventCenter.on('auth:login'/'auth:logout')）
 * @returns 取消注册函数
 */
export function onCacheClear(handler: CacheClearHandler): () => void {
  _cacheClearHandlers.add(handler)
  return () => _cacheClearHandlers.delete(handler)
}

/**
 * 触发缓存清理（由 auth store 在 login/logout 时调用）
 */
export function notifyCacheClear(): void {
  _cacheClearHandlers.forEach((fn) => {
    try { fn() } catch (err) { console.error('[auth-di] 缓存清理回调异常:', err) }
  })
}

// ============ Token 编解码（与 auth store 保持一致）============

function _decodeHex(encoded: string): string {
  try {
    let result = ''
    for (let i = 0; i < encoded.length; i += 2) {
      result += String.fromCharCode(parseInt(encoded.substr(i, 2), 16))
    }
    return result
  } catch {
    return encoded
  }
}
