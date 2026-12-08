import Taro from '@tarojs/taro'
import { computed, ref, watch } from 'vue'
import { applyPageSkinDom, pageSkinMetaStyle, refreshPageSkins } from './page-skin'
import {
  ACTIVE_PALETTE_STORAGE_KEY,
  ACTIVE_SKIN_STORAGE_KEY,
  SKINS,
  SKIN_CHROME_STORAGE_KEY,
  SKIN_PALETTES,
  SKIN_PALETTE_STORAGE_KEY,
  SKIN_STORAGE_KEY,
  readStoredSkinPalette,
  readStoredSkinPreference,
  resolvePalette,
  skinChrome,
  skinCssVar,
  skinDeclarations,
  skinRenderValue,
  skinTokens,
  type SkinId,
  type SkinPaletteId,
} from './ui-skins'
import {
  DEFAULT_SKIN_POLICY,
  readStoredSkinPolicy,
  type SkinPolicy,
  type SkinPolicyMode,
} from './skin-policy'

export type ThemeMode = 'light' | 'dark' | 'system'
const STORAGE_KEY = 'feige-theme-mode'

function readStoredMode(): ThemeMode {
  try {
    const stored = Taro.getStorageSync(STORAGE_KEY)
    return stored === 'light' || stored === 'dark' || stored === 'system' ? stored : 'system'
  } catch {
    return 'system'
  }
}

const mode = ref<ThemeMode>(readStoredMode())

/* 正文字号五档：全局 font-size 均以 calc(Nrpx * var(--feige-font-scale, 1)) 消费。
   H5 写 documentElement 内联变量；weapp 无全局 DOM，由每页 page-meta page-style 注入
   （见 useFontScale().pageMetaStyle），两通道写同一个令牌。 */
export type FontScale = 'sm' | 'md' | 'lg' | 'xl' | 'xxl'
export const FONT_SCALE_VALUE: Record<FontScale, number> = { sm: 0.9, md: 1, lg: 1.1, xl: 1.2, xxl: 1.3 }
const FONT_STORAGE_KEY = 'feige-font-scale'

function readStoredFontScale(): FontScale {
  try {
    const stored = Taro.getStorageSync(FONT_STORAGE_KEY)
    return stored && stored in FONT_SCALE_VALUE ? (stored as FontScale) : 'md'
  } catch {
    return 'md'
  }
}

const fontScale = ref<FontScale>(readStoredFontScale())

/**
 * 系统深色状态：H5 走 matchMedia，weapp 读系统主题（theme.json 的 darkmode 跟随系统）。
 * 做成响应式是为了让"皮肤取哪一套色"能跟着系统深色切换即时更新——
 * 皮肤是页面级内联变量，media query 覆盖不到它，必须由 JS 选色。
 */
function readSystemDark(): boolean {
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    return window.matchMedia('(prefers-color-scheme: dark)').matches
  }
  try {
    const info = typeof Taro.getSystemInfoSync === 'function'
      ? (Taro.getSystemInfoSync() as { theme?: string })
      : undefined
    return info?.theme === 'dark'
  } catch {
    return false
  }
}

const systemDark = ref(readSystemDark())

/* ─── 皮肤（界面风格）───
   与深浅模式正交：皮肤 × 深浅两条轴，共用一个 storage key。
   H5：documentElement 内联变量；weapp：并入页面 page-meta 的 page-style（所有页面都挂了这条通道）。

   2026-11-30 起叠加后台策略（skin-policy.ts）：
   - USER_CHOICE：adminSkin 只是"未选择用户的默认值"，本地 skinPref 优先；
   - FORCED：adminSkin 对所有人强制生效，端上设置页置灰（skinLocked）；
   - 生效结果写 ACTIVE_SKIN_STORAGE_KEY + 底栏色板，供原生 tabBar 读取。 */
const storedPolicy = readStoredSkinPolicy()
const skinPref = ref<SkinId | null>(readStoredSkinPreference())
const adminSkin = ref<SkinId>(storedPolicy.skin)
const skinMode = ref<SkinPolicyMode>(storedPolicy.policy)
const tabBarFollowSkin = ref(storedPolicy.tabBarFollowSkin)

const skinId = ref<SkinId>(resolveEffectiveSkin())
const skinLocked = computed(() => skinMode.value === 'FORCED')

/* 配色（第三条轴）：叠在皮肤之上的强调色。存的是用户偏好；
   经典黑白下 resolvePalette 恒定回落 honey，所以"切回黑白"= 配色自动失效、不留彩色。 */
const palettePref = ref<SkinPaletteId | null>(readStoredSkinPalette())
const paletteId = computed<SkinPaletteId>(() => resolvePalette(skinId.value, palettePref.value))

let appliedSkinVars: string[] = []
// 上一套真正染过导航栏的彩色皮肤；classic 只在它非空时恢复原生底色。
let nativeChromeSkin: SkinId | null = null

function resolveEffectiveSkin(): SkinId {
  // 强制统一优先；否则用户显式选择优先，没选过才落到后台默认皮肤。
  return skinMode.value === 'FORCED' ? adminSkin.value : (skinPref.value ?? adminSkin.value)
}

const isDark = computed(() => mode.value === 'dark' || (mode.value === 'system' && systemDark.value))

function applyDomSkin(): void {
  if (typeof document === 'undefined') return
  const tokens = skinTokens(skinId.value, isDark.value, paletteId.value)
  const nextVars = Object.keys(tokens).map(skinCssVar)
  for (const name of appliedSkinVars) {
    if (!nextVars.includes(name)) document.documentElement.style.removeProperty(name)
  }
  for (const [token, raw] of Object.entries(tokens)) {
    document.documentElement.style.setProperty(skinCssVar(token), skinRenderValue(token, raw, 'px'))
  }
  appliedSkinVars = nextVars
  document.documentElement.dataset.skin = skinId.value
  document.documentElement.dataset.palette = paletteId.value
}

function applyDomTheme(): void {
  if (typeof document === 'undefined') return
  document.documentElement.dataset.theme = isDark.value ? 'dark' : 'light'
}

function applyDomFontScale(next: FontScale): void {
  if (typeof document === 'undefined') return
  document.documentElement.style.setProperty('--feige-font-scale', String(FONT_SCALE_VALUE[next]))
  // H5 没有原生 rpx；动态内联样式统一用 calc(N * var(--feige-rpx))。1rpx = 100vw / 750。
  document.documentElement.style.setProperty('--feige-rpx', 'calc(100vw / 750)')
}

function applyTheme(next: ThemeMode): void {
  mode.value = next
  try {
    Taro.setStorageSync(STORAGE_KEY, next)
  } catch {
    // Storage may be unavailable during SSR or isolated tests; the in-memory mode remains usable.
  }
  applyDomTheme()
  // 深浅切换会换一套皮肤色：内联变量要重算，否则浅色皮肤会一直压在深色基线上。
  applyDomSkin()
}

function applyFontScale(next: FontScale): void {
  fontScale.value = next
  try {
    Taro.setStorageSync(FONT_STORAGE_KEY, next)
  } catch {
    // 同主题：存储不可用时保留内存值，本次会话内仍然生效。
  }
  applyDomFontScale(next)
}

function applySkin(next: SkinId): void {
  // 记录的是"用户偏好"：后台切默认不影响已选择用户；后台强制时生效值仍由策略决定。
  skinPref.value = next
  try {
    Taro.setStorageSync(SKIN_STORAGE_KEY, next)
  } catch {
    // 存储不可用时至少本次会话生效。
  }
  syncEffectiveSkin()
}

function persistActivePalette(id: SkinPaletteId): void {
  try {
    Taro.setStorageSync(ACTIVE_PALETTE_STORAGE_KEY, id)
  } catch {
    // 存储不可用：仅影响跨启动恢复，本次会话已生效。
  }
}

/** 选配色：只写用户偏好，不动皮肤；经典黑白下会被 resolvePalette 忽略。 */
function applyPalette(next: SkinPaletteId): void {
  palettePref.value = next
  try {
    Taro.setStorageSync(SKIN_PALETTE_STORAGE_KEY, next)
  } catch {
    // 同上
  }
  persistActivePalette(paletteId.value)
}

/**
 * 应用后台下发/本地缓存的皮肤策略。管理端保存后下一次拉取即调用；
 * 强制模式下立即覆盖为管理员皮肤，解除强制后回到用户自己的选择。
 */
export function applySkinPolicy(policy: SkinPolicy): void {
  const safe = policy ?? DEFAULT_SKIN_POLICY
  adminSkin.value = safe.skin
  skinMode.value = safe.policy
  tabBarFollowSkin.value = safe.tabBarFollowSkin
  syncEffectiveSkin()
}

/** 生效皮肤 = 强制模式取管理员皮肤，否则取用户偏好；同时落 active/chrome 供原生底栏读取。 */
function syncEffectiveSkin(): void {
  const next = resolveEffectiveSkin()
  const changed = next !== skinId.value
  skinId.value = next
  persistActiveSkin(next)
  persistActivePalette(paletteId.value)
  // skinId 变化时由 watch 统一刷新 DOM/底栏；未变化（如只改了"底栏跟随"）也要立即同步一次。
  if (!changed) syncTabBarChrome()
}

function persistActiveSkin(id: SkinId): void {
  try {
    Taro.setStorageSync(ACTIVE_SKIN_STORAGE_KEY, id)
  } catch {
    // 存储不可用：原生底栏读不到新值，页面内皮肤仍然生效。
  }
}

/**
 * 把生效皮肤折算成底栏色板写进 storage（weapp 原生组件只读不推导），
 * 并在 H5 广播事件让外壳重绘。浅/深两套一起写，系统深浅切换时原生组件自己选。
 */
function syncTabBarChrome(): void {
  const payload = {
    skin: skinId.value,
    palette: paletteId.value,
    light: skinChrome(skinId.value, false, paletteId.value),
    dark: skinChrome(skinId.value, true, paletteId.value),
  }
  try {
    Taro.setStorageSync(SKIN_CHROME_STORAGE_KEY, payload)
  } catch {
    // 同上：原生底栏保底用底栏自身配色。
  }
  if (typeof window !== 'undefined' && typeof window.dispatchEvent === 'function'
    && typeof CustomEvent === 'function') {
    window.dispatchEvent(new CustomEvent('feige:skin-changed', {
      detail: {
        skin: skinId.value,
        palette: paletteId.value,
        dark: isDark.value,
        tabBarFollowSkin: tabBarFollowSkin.value,
      },
    }))
  }
}

/**
 * weapp 原生导航栏跟着皮肤走：经典黑白皮肤回到 theme.json 的深浅底色（避免从彩色皮肤
 * 切回黑白后导航栏仍留着上一套颜色），其它皮肤按 当前皮肤 × 深浅 取页底色。
 * frontColor 只接受 #ffffff/#000000。
 */
function syncNativeChrome(): void {
  if (process.env.TARO_ENV !== 'weapp') return
  if (typeof Taro.setNavigationBarColor !== 'function') return
  const colored = skinId.value !== 'threads'
  // 没染过色就不要再碰导航栏：保持 theme.json / 页面 config 的原生配色。
  if (!colored && nativeChromeSkin === null) return
  const background = colored
    ? skinTokens(skinId.value, isDark.value, paletteId.value).bg
    : (isDark.value ? '#101010' : '#ffffff')
  nativeChromeSkin = colored ? skinId.value : null
  try {
    const pending = Taro.setNavigationBarColor({
      frontColor: isDark.value ? '#ffffff' : '#000000',
      backgroundColor: background,
      animation: { duration: 0, timingFunc: 'linear' },
    })
    ;(pending as unknown as Promise<unknown> | undefined)?.catch?.(() => undefined)
  } catch {
    // 导航栏染色属增强项：部分端/部分页面不允许时静默降级，不影响页面内容配色。
  }
}

export function useTheme() {
  return {
    mode,
    isDark,
    setTheme: applyTheme,
    /** 当前界面皮肤（经典黑白 / 明亮黄 / 薄荷绿 / 海盐蓝…），已是"策略合成后的生效值" */
    skinId,
    setSkin: applySkin,
    /** 后台强制锁定：设置页据此置灰并说明由管理员统一设置 */
    skinLocked,
    applySkinPolicy,
    skins: SKINS,
    /** 当前配色（叠加在皮肤上的强调色）；经典黑白恒为 honey */
    paletteId,
    setPalette: applyPalette,
    palettes: SKIN_PALETTES,
  }
}

export function useFontScale() {
  const scaleValue = computed(() => FONT_SCALE_VALUE[fontScale.value])
  // H5 无 page-meta：每个页面 setup 时把当前页皮肤写到 documentElement（weapp 走 page-meta）。
  // 同时触发一次目录刷新（60s TTL 内 dedupe）→ 管理端保存后下一次进页即可见。
  if (process.env.TARO_ENV !== 'weapp') applyPageSkinDom()
  // weapp 页面进入时把导航栏染成当前皮肤色（默认皮肤不改，保持 theme.json 行为）。
  if (process.env.TARO_ENV === 'weapp') syncNativeChrome()
  void refreshPageSkins()
  const pageMetaStyle = computed(() => {
    const font = process.env.TARO_ENV === 'weapp' ? `--feige-font-scale: ${FONT_SCALE_VALUE[fontScale.value]}` : ''
    // 界面皮肤：与字号、页面皮肤共用同一条 page-style 注入通道；页面皮肤放最后，优先级最高。
    const skin = process.env.TARO_ENV === 'weapp' ? skinDeclarations(skinId.value, isDark.value, 'rpx', paletteId.value) : ''
    const pageSkin = pageSkinMetaStyle()
    return [font, skin, pageSkin].filter(Boolean).join('; ')
  })
  return { fontScale, scaleValue, pageMetaStyle, setFontScale: applyFontScale }
}

/** 系统深浅变化时重算：H5 由 matchMedia、weapp 由 onThemeChange 驱动。 */
function listenSystemTheme(): void {
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    const query = window.matchMedia('(prefers-color-scheme: dark)')
    query.addEventListener?.('change', (event) => {
      systemDark.value = event.matches
      applyDomTheme()
      applyDomSkin()
    })
  }
  if (process.env.TARO_ENV === 'weapp' && typeof Taro.onThemeChange === 'function') {
    Taro.onThemeChange((res) => {
      systemDark.value = res.theme === 'dark'
    })
  }
}

// 切皮肤 / 切配色 / 切深浅 / 切"底栏跟随"都在 H5 内联变量层重算一次；
// weapp 由 pageMetaStyle 的 computed 依赖 skinId/paletteId/isDark 自动更新。
watch([skinId, paletteId, isDark, tabBarFollowSkin], () => {
  applyDomSkin()
  syncTabBarChrome()
  syncNativeChrome()
})

export function initTheme(): void {
  applyTheme(mode.value)
  applyDomTheme()
  applyDomSkin()
  persistActiveSkin(skinId.value)
  persistActivePalette(paletteId.value)
  syncTabBarChrome()
  listenSystemTheme()
}

export function initFontScale(): void {
  applyDomFontScale(fontScale.value)
}
