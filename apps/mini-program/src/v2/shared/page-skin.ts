import Taro from '@tarojs/taro'
import { ref, watch } from 'vue'
import { getPageSkins } from '../services/api/page-skin'

/** pageKey → token → 值（颜色 #RRGGBB 或 rpx 整数字符串）。 */
type SkinMap = Record<string, Record<string, string>>

const catalog = ref<SkinMap>({})
const loaded = ref(false)
const version = ref(0)
const loadedAt = ref(0)

// 10s：后台发布后最多 10 秒端上就能看到新皮肤，同时避免每次切页都打接口。
const CACHE_TTL_MILLIS = 10_000
let inflight: Promise<void> | null = null

/**
 * 令牌 → CSS 变量名（camelCase → kebab-case，统一 `--feige-` 前缀）。
 * 必须与 packages/api-contract/src/page-skin-spec.ts 的 cssVar 一一对应；
 * scripts/v2/check-ui-tokens.mjs 之外由单测钉住。
 */
export function skinCssVar(token: string): string {
  return `--feige-${token.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}`
}

/** 长度类令牌：rpx 整数；H5 需要折算 px（1rpx = 0.5px）。 */
const LENGTH_TOKENS = new Set([
  'radiusSm', 'radiusMd', 'radiusLg', 'btnRadius', 'cardRadius', 'inputRadius',
  'btnBorderWidth', 'cardBorderWidth', 'inputBorderWidth', 'dividerWidth',
  'btnGhostBorderWidth', 'btnDangerBorderWidth', 'btnGhostDangerBorderWidth',
])

/**
 * 把一套令牌渲染成 CSS 变量声明串。
 * @param unit weapp 用 'rpx' 直接注入 page-meta；H5 用 'px' 写 documentElement
 */
export function skinDeclarations(tokens: Record<string, string> | undefined, unit: 'rpx' | 'px'): string {
  if (!tokens) return ''
  const parts: string[] = []
  for (const [token, raw] of Object.entries(tokens)) {
    const value = LENGTH_TOKENS.has(token) ? `${unit === 'px' ? Number(raw) / 2 : Number(raw)}${unit}` : raw
    parts.push(`${skinCssVar(token)}: ${value}`)
  }
  return parts.join('; ')
}

/** 当前页面 pageKey：`/v2/pages/feed/index` → feed；低代码宿主取 query.pageKey。 */
export function pageKeyForRoute(path: string | undefined, query?: Record<string, string | undefined>): string | undefined {
  if (!path) return undefined
  if (path.includes('/pages/lowcode/index')) {
    const key = query?.pageKey
    return key && /^[a-z0-9][a-z0-9-]{0,63}$/.test(key) ? key : 'home'
  }
  const match = path.match(/\/([a-z0-9-]+)\/index(?:\.html)?$/)
  return match?.[1]
}

function currentRoute(): { routePath?: string; query?: Record<string, string | undefined> } {
  // 单测/非 Taro 宿主里 getCurrentInstance 可能不存在或返回 undefined：取不到路由就当"无页面皮肤"。
  const instance = typeof Taro.getCurrentInstance === 'function' ? Taro.getCurrentInstance() : undefined
  const router = instance?.router
  return { routePath: router?.path, query: router?.params as Record<string, string | undefined> | undefined }
}

/** 当前页命中的令牌（未配置返回空对象）。 */
export function currentPageSkin(): Record<string, string> {
  const { routePath, query } = currentRoute()
  const key = pageKeyForRoute(routePath, query)
  return (key && catalog.value[key]) || {}
}

/** weapp：并入 page-meta 的 page-style（与字号同一条注入通道）。 */
export function pageSkinMetaStyle(): string {
  return process.env.TARO_ENV === 'weapp' ? skinDeclarations(currentPageSkin(), 'rpx') : ''
}

let appliedVars: string[] = []

function applyDomSkin(): void {
  if (typeof document === 'undefined') return
  const tokens = currentPageSkin()
  const nextVars = Object.keys(tokens).map(skinCssVar)
  for (const name of appliedVars) {
    if (!nextVars.includes(name)) document.documentElement.style.removeProperty(name)
  }
  for (const [token, raw] of Object.entries(tokens)) {
    const value = LENGTH_TOKENS.has(token) ? `${Number(raw) / 2}px` : raw
    document.documentElement.style.setProperty(skinCssVar(token), value)
  }
  appliedVars = nextVars
}

/** H5 页面 setup 时调用一次：把当前页皮肤写到根元素。 */
export function applyPageSkinDom(): void {
  applyDomSkin()
}

/** 拉取全量目录（401/网络失败静默保留本地值；同一时刻只发一个请求）。 */
export function refreshPageSkins(force = false): Promise<void> {
  if (!force && loaded.value && Date.now() - loadedAt.value < CACHE_TTL_MILLIS) return Promise.resolve()
  if (inflight) return inflight
  // getPageSkins 在宿主/单测替身不完整时可能同步抛错；包进 Promise 链，
  // 与网络失败同走 catch 降级，绝不让页面 setup/模块导入因皮肤请求崩掉。
  inflight = Promise.resolve()
    .then(() => getPageSkins())
    .then((res) => {
      catalog.value = (res.skins ?? {}) as SkinMap
      version.value = res.version ?? 0
      loaded.value = true
      loadedAt.value = Date.now()
      applyDomSkin()
    })
    .catch(() => {
      // 未登录/网络失败：保留缺省令牌，不阻塞页面
    })
    .finally(() => {
      inflight = null
    })
  return inflight
}

watch(catalog, () => applyDomSkin())

/** 测试用：读取/重置内存目录。 */
export function __setPageSkinsForTest(skins: SkinMap, ver = 1): void {
  catalog.value = skins
  version.value = ver
  loaded.value = true
  loadedAt.value = Date.now()
  applyDomSkin()
}
