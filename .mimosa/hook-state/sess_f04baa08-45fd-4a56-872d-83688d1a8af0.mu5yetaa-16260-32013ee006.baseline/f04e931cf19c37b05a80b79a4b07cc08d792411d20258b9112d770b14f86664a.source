/**
 * T7.4: BbsConfig theme.tokens 下发通道消费代码
 *
 * 从 BbsConfig 拉取 configKey = "theme.tokens" 的配置，
 * 解析 JSON 后将自定义 token 覆盖写入 :root CSS 变量。
 *
 * 使用方式（app.ts 或 app.vue setup 中调用一次）:
 *   import { applyThemeTokens } from '@/composables/useThemeTokens'
 *   applyThemeTokens()  // 异步，不阻塞渲染
 *
 * BbsConfig theme.tokens JSON 格式示例:
 *   {
 *     "accent": "#FF6B35",
 *     "accent-light": "#FF8C42",
 *     "accent-bg": "rgba(255, 107, 53, 0.08)",
 *     "secondary": "#2EC4B6",
 *     "radius-lg": "20rpx",
 *     "font-md": "30rpx"
 *   }
 */
import Taro from '@tarojs/taro'
import { commonApi } from '@/services/api'

// 缓存 key 与 TTL
const THEME_TOKENS_CACHE_KEY = 'theme_tokens_cache'
const THEME_TOKENS_TTL = 5 * 60 * 1000 // 5 分钟

/**
 * 从 BbsConfig 拉取 theme.tokens 配置
 */
async function fetchThemeTokens(): Promise<Record<string, string> | null> {
  try {
    // schoolId 存储在 feige-auth JSON 中
    let schoolId = 0
    try {
      const authData = Taro.getStorageSync('feige-auth')
      if (authData) {
        const parsed = JSON.parse(authData)
        schoolId = parsed.schoolId || 0
      }
    } catch {
      // storage 读取失败，使用 0（全站默认）
    }
    const raw = await commonApi.getConfig(schoolId, 'theme.tokens') as Record<string, unknown>

    if (!raw || typeof raw !== 'object') return null

    // configValue 可能是 JSON 字符串或直接对象
    let tokens: Record<string, string> | null = null
    const configValue = (raw.configValue as string) || ''

    if (typeof configValue === 'string' && configValue.trim()) {
      try {
        tokens = JSON.parse(configValue)
      } catch {
        // 非 JSON，忽略
        return null
      }
    } else if (raw.tokens && typeof raw.tokens === 'object') {
      tokens = raw.tokens as Record<string, string>
    }

    return tokens
  } catch {
    // 拉取失败静默返回 null，使用默认 token
    return null
  }
}

/**
 * 将 token 对象写入 :root CSS 变量
 * 仅在 H5/可访问 document 的环境下生效
 */
function applyCssVariables(tokens: Record<string, string>): void {
  // 小程序环境下无法直接操作 document
  // 通过 page wxss 内联样式或 Taro.setPageStyle 设置
  // H5 环境下直接操作 :root
  if (typeof document !== 'undefined' && document.documentElement) {
    const root = document.documentElement
    Object.entries(tokens).forEach(([key, value]) => {
      // 确保 key 格式合法（仅允许字母数字连字符）
      const safeKey = key.replace(/[^a-zA-Z0-9-]/g, '')
      if (safeKey && value) {
        root.style.setProperty(`--${safeKey}`, value)
      }
    })
  }

  // 小程序环境: 缓存到 storage，页面可通过 Taro.getStorageSync 读取并内联设置
  Taro.setStorageSync(THEME_TOKENS_CACHE_KEY, {
    tokens,
    timestamp: Date.now(),
  })
}

/**
 * 获取已缓存的主题 token（供页面在 setData 时使用）
 */
export function getCachedThemeTokens(): Record<string, string> | null {
  try {
    const cached = Taro.getStorageSync(THEME_TOKENS_CACHE_KEY)
    if (cached && typeof cached === 'object' && cached.timestamp) {
      if (Date.now() - cached.timestamp < THEME_TOKENS_TTL) {
        return cached.tokens || null
      }
    }
  } catch {
    // storage 读取失败
  }
  return null
}

/**
 * 应用 theme.tokens — 在 app 启动时调用一次
 * 异步执行，不阻塞首屏渲染
 */
export async function applyThemeTokens(): Promise<void> {
  // 先检查缓存
  const cached = getCachedThemeTokens()
  if (cached) {
    applyCssVariables(cached)
    return
  }

  // 拉取最新配置
  const tokens = await fetchThemeTokens()
  if (tokens && Object.keys(tokens).length > 0) {
    applyCssVariables(tokens)
  }
}

/**
 * 强制刷新 theme.tokens（admin 修改配置后调用）
 */
export async function refreshThemeTokens(): Promise<void> {
  // 清除缓存
  Taro.removeStorageSync(THEME_TOKENS_CACHE_KEY)
  // 重新拉取并应用
  await applyThemeTokens()
}
