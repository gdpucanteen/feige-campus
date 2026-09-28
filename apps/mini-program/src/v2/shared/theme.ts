import Taro from '@tarojs/taro'
import { computed, ref } from 'vue'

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

function applyTheme(next: ThemeMode): void {
  mode.value = next
  try {
    Taro.setStorageSync(STORAGE_KEY, next)
  } catch {
    // Storage may be unavailable during SSR or isolated tests; the in-memory mode remains usable.
  }
  applyDomTheme(next)
}

export function useTheme() {
  const isDark = computed(() => mode.value === 'dark' || (mode.value === 'system' && prefersDark()))
  return { mode, isDark, setTheme: applyTheme }
}

export function initTheme(): void {
  applyTheme(mode.value)
}
