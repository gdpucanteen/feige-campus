/**
 * P2-11修复: 统一认证事件管理 — 替代 window.dispatchEvent/CustomEvent 跨模块通信
 *
 * 问题: api/core.ts 中通过 window.dispatchEvent(new CustomEvent('auth:logout'))
 * 来通知 auth store 和 layout 组件，存在以下缺陷:
 * 1. 污染 window 全局命名空间
 * 2. 无类型安全 — detail 类型不明确
 * 3. 事件名魔法字符串散落各处
 *
 * 方案: 使用轻量 EventEmitter 集中管理，提供类型安全的事件注册和触发
 */

/** 认证事件类型 */
export interface AuthEventDetail {
  reason: 'token_refresh_failed' | 'unauthorized' | 'manual_logout'
}

type AuthListener = (detail: AuthEventDetail) => void

class AuthEventManager {
  private listeners = new Set<AuthListener>()

  /** 注册认证事件监听器 */
  on(listener: AuthListener): () => void {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  /** 触发认证事件 */
  emit(detail: AuthEventDetail): void {
    this.listeners.forEach((fn) => {
      try {
        fn(detail)
      } catch (err) {
        console.error('[auth-events] 监听器执行异常:', err)
      }
    })
  }

  /** 清除所有监听器（用于测试或热更新） */
  clear(): void {
    this.listeners.clear()
  }
}

/** 全局单例 — 认证事件管理器 */
export const authEvents = new AuthEventManager()
