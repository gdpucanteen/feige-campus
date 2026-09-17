/**
 * T7.2: 分享中心 composable
 *
 * 按 scene 拉 BbsConfig（configKey: share.config.post/secondhand/party/activity/default），
 * 命中 60s 配置缓存，返回插值后 {title, path, imageUrl}。
 *
 * 使用方式（详情页 setup 内）:
 *   const { shareInfo, ensureShare } = useShareCenter('post', { id: '123', title: 'xxx' })
 *   // onShareAppMessage 回调中返回 shareInfo.value
 *   onShareAppMessage(() => shareInfo.value)
 *
 * 接入规格:
 *   1. 详情页 setup 调用 useShareCenter(scene, interpolations)
 *   2. 页面 config 需声明 enableShareAppMessage: true（由 P5 在 app.config.ts 统一加）
 *   3. 可选: 在模板中放置 <ShareButton /> 组件提供转发按钮
 */
import { ref, type Ref } from 'vue'
import Taro from '@tarojs/taro'
import { commonApi } from '@/services/api'

// ============ 类型定义 ============

export type ShareScene = 'post' | 'secondhand' | 'party' | 'activity' | 'default'

export interface ShareInfo {
  title: string
  path: string
  imageUrl?: string
}

export interface ShareConfig {
  /** 标题模板，支持 {title} {author} 等占位符 */
  titleTemplate?: string
  /** 路径模板，支持 {id} {scene} 等占位符 */
  pathTemplate?: string
  /** 默认封面图 URL */
  defaultImageUrl?: string
  /** 是否启用分享 */
  enabled?: boolean
}

export interface ShareInterpolations {
  [key: string]: string | number | undefined
}

// ============ 配置缓存（60s TTL）============

const SHARE_CONFIG_CACHE_TTL = 60_000 // 60 秒
const shareConfigCache = new Map<string, { config: ShareConfig; timestamp: number }>()

/**
 * 获取分享配置（带 60s 缓存）
 */
async function fetchShareConfig(scene: ShareScene): Promise<ShareConfig> {
  const cacheKey = `share.config.${scene}`
  const cached = shareConfigCache.get(cacheKey)
  if (cached && Date.now() - cached.timestamp < SHARE_CONFIG_CACHE_TTL) {
    return cached.config
  }

  try {
    // 从 BbsConfig 拉取配置，configKey = share.config.<scene>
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
    const raw = await commonApi.getConfig(schoolId, cacheKey) as Record<string, unknown>
    let config: ShareConfig = { enabled: true }

    if (raw && typeof raw === 'object') {
      // configValue 可能是 JSON 字符串或直接对象
      const configValue = raw.configValue
      if (typeof configValue === 'string' && configValue.trim()) {
        // 后端返回 configValue 为 JSON 字符串
        try {
          config = JSON.parse(configValue)
        } catch {
          // 非 JSON，按简单模板处理
          config = { titleTemplate: configValue, enabled: true }
        }
      } else if (typeof configValue === 'object' && configValue !== null) {
        // 后端返回 configValue 为直接对象
        const cv = configValue as Record<string, unknown>
        config = {
          titleTemplate: cv.titleTemplate as string,
          pathTemplate: cv.pathTemplate as string,
          defaultImageUrl: cv.defaultImageUrl as string,
          enabled: cv.enabled !== false,
        }
      } else if (raw.titleTemplate || raw.pathTemplate || raw.defaultImageUrl) {
        // 后端直接返回扁平结构（无 configValue 包装）
        config = {
          titleTemplate: raw.titleTemplate as string,
          pathTemplate: raw.pathTemplate as string,
          defaultImageUrl: raw.defaultImageUrl as string,
          enabled: raw.enabled !== false,
        }
      }
    }

    shareConfigCache.set(cacheKey, { config, timestamp: Date.now() })
    return config
  } catch {
    // 拉取失败使用默认配置，不缓存错误
    return getDefaultShareConfig(scene)
  }
}

/**
 * 默认分享配置（BbsConfig 未命中时兜底）
 */
function getDefaultShareConfig(scene: ShareScene): ShareConfig {
  const defaults: Record<ShareScene, ShareConfig> = {
    post: {
      titleTemplate: '{title} - 肥哥校园',
      pathTemplate: 'pages/content-detail/index?id={id}',
      enabled: true,
    },
    secondhand: {
      titleTemplate: '{title} - 校园二手',
      pathTemplate: 'package_trade/pages/secondhand/detail?id={id}',
      enabled: true,
    },
    party: {
      titleTemplate: '{title} - 校园组局',
      pathTemplate: 'package_trade/pages/party-detail/index?id={id}',
      enabled: true,
    },
    activity: {
      titleTemplate: '{title} - 校园活动',
      pathTemplate: 'package_misc/pages/activity-list/index?id={id}',
      enabled: true,
    },
    default: {
      titleTemplate: '{title} - 肥哥校园',
      pathTemplate: 'pages/index/index',
      enabled: true,
    },
  }
  return defaults[scene] || defaults.default
}

/**
 * 模板插值：将 {key} 替换为 interpolations 中对应的值
 */
function interpolate(template: string, data: ShareInterpolations): string {
  return template.replace(/\{(\w+)\}/g, (_, key: string) => {
    const val = data[key]
    return val !== undefined && val !== null ? String(val) : ''
  })
}

// ============ 分享图 5:4 裁切兜底 ============

const FALLBACK_SHARE_IMAGE = '' // 空字符串让微信自动截图

/**
 * 对分享图做 5:4 中心裁切兜底
 * 微信分享卡片推荐比例为 5:4，若原图比例不符则裁切
 * 失败时回退 fallbackImage
 *
 * @param imageUrl 原始图片 URL
 * @returns 裁切后的临时文件路径或原始 URL
 */
export async function cropShareImage5x4(imageUrl: string): Promise<string> {
  if (!imageUrl) return FALLBACK_SHARE_IMAGE

  return new Promise((resolve) => {
    Taro.getImageInfo({
      src: imageUrl,
      success: (imgInfo) => {
        const { width, height } = imgInfo
        const targetRatio = 5 / 4
        const currentRatio = width / height

        // 比例接近 5:4 时直接返回原图
        if (Math.abs(currentRatio - targetRatio) < 0.05) {
          resolve(imageUrl)
          return
        }

        // 使用 canvas 中心裁切
        const canvasId = `_share_crop_${Date.now()}`
        const ctx = Taro.createCanvasContext(canvasId)

        let cropW: number
        let cropH: number
        let dx = 0
        let dy = 0

        if (currentRatio > targetRatio) {
          // 图太宽，按高度裁切宽度
          cropH = height
          cropW = Math.floor(height * targetRatio)
          dx = Math.floor((width - cropW) / 2)
        } else {
          // 图太高，按宽度裁切高度
          cropW = width
          cropH = Math.floor(width / targetRatio)
          dy = Math.floor((height - cropH) / 2)
        }

        const canvasW = 500
        const canvasH = Math.floor(canvasW / targetRatio)

        ctx.drawImage(imageUrl, dx, dy, cropW, cropH, 0, 0, canvasW, canvasH)
        ctx.draw(false, () => {
          Taro.canvasToTempFilePath({
            canvasId,
            width: canvasW,
            height: canvasH,
            destWidth: 500,
            destHeight: 400,
            success: (res) => resolve(res.tempFilePath),
            fail: () => resolve(imageUrl), // 裁切失败返回原图
          })
        })
      },
      fail: () => {
        // 获取图片信息失败，返回原图让微信处理
        resolve(imageUrl)
      },
    })
  })
}

// ============ 主 composable ============

export interface UseShareCenterResult {
  /** 分享信息（传给 onShareAppMessage 的返回值） */
  shareInfo: Ref<ShareInfo>
  /** 确保分享配置已加载（页面 onLoad 时调用） */
  ensureShare: () => Promise<void>
  /** 手动更新插值数据 */
  updateInterpolations: (data: ShareInterpolations) => void
}

/**
 * 分享中心 composable
 *
 * @param scene 分享场景
 * @param interpolations 插值数据（如 { id: '123', title: '帖子标题' }）
 */
export function useShareCenter(
  scene: ShareScene,
  interpolations: ShareInterpolations = {},
): UseShareCenterResult {
  const shareInfo = ref<ShareInfo>({
    title: '肥哥校园',
    path: 'pages/index/index',
  }) as Ref<ShareInfo>

  let currentInterpolations: ShareInterpolations = { ...interpolations }

  /**
   * 加载分享配置并生成 shareInfo
   */
  async function ensureShare(): Promise<void> {
    const config = await fetchShareConfig(scene)

    if (config.enabled === false) {
      // 分享被禁用，返回最小信息
      shareInfo.value = {
        title: '肥哥校园',
        path: 'pages/index/index',
      }
      return
    }

    const title = config.titleTemplate
      ? interpolate(config.titleTemplate, currentInterpolations)
      : '肥哥校园'

    const path = config.pathTemplate
      ? interpolate(config.pathTemplate, currentInterpolations)
      : 'pages/index/index'

    // 分享图裁切兜底
    let imageUrl = config.defaultImageUrl || ''
    if (imageUrl) {
      imageUrl = await cropShareImage5x4(imageUrl)
    }

    shareInfo.value = { title, path, imageUrl: imageUrl || undefined }
  }

  /**
   * 更新插值数据并重新生成 shareInfo
   */
  function updateInterpolations(data: ShareInterpolations): void {
    currentInterpolations = { ...currentInterpolations, ...data }
    ensureShare()
  }

  return { shareInfo, ensureShare, updateInterpolations }
}
