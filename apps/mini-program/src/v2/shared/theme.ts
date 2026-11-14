import Taro from '@tarojs/taro'
import { computed, ref } from 'vue'
import { applyPageSkinDom, pageSkinMetaStyle, refreshPageSkins } from './page-skin'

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

function prefersDark(): boolean {
  return typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(prefers-color-scheme: dark)').matches
    : false
}

function applyDomTheme(next: ThemeMode): void {
  if (typeof document === 'undefined') return
  const dark = next === 'dark' || (next === 'system' && prefersDark())
  document.documentElement.dataset.theme = dark ? 'dark' : 'light'
}

function applyDomFontScale(next: FontScale): void {
  if (typeof document === 'undefined') return
  document.documentElement.style.setProperty('--feige-font-scale', String(FONT_SCALE_VALUE[next]))
}

function applyTheme(next: ThemeMode): void {
  mode.value = next
  try {
    Taro.setStorageSync(STORAGE_KEY, next)
  } catch {
    // Storage may be unavailable during SSR or isolated tests; the in-memory mode remains usable.
  }
  applyDomTheme(next)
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

export function useTheme() {
  const isDark = computed(() => mode.value === 'dark' || (mode.value === 'system' && prefersDark()))
  return { mode, isDark, setTheme: applyTheme }
}

export function useFontScale() {
  const scaleValue = computed(() => FONT_SCALE_VALUE[fontScale.value])
  // H5 无 page-meta：每个页面 setup 时把当前页皮肤写到 documentElement（weapp 走 page-meta）。
  // 同时触发一次目录刷新（60s TTL 内 dedupe）→ 管理端保存后下一次进页即可见。
  if (process.env.TARO_ENV !== 'weapp') applyPageSkinDom()
  void refreshPageSkins()
  const pageMetaStyle = computed(() => {
    const font = process.env.TARO_ENV === 'weapp' ? `--feige-font-scale: ${FONT_SCALE_VALUE[fontScale.value]}` : ''
    // V159 原生页皮肤：与字号共用一条 page-style 注入通道；目录更新时 computed 自动重算。
    const skin = pageSkinMetaStyle()
    return [font, skin].filter(Boolean).join('; ')
  })
  return { fontScale, scaleValue, pageMetaStyle, setFontScale: applyFontScale }
}

export function initTheme(): void {
  applyTheme(mode.value)
}

export function initFontScale(): void {
  applyDomFontScale(fontScale.value)
}
