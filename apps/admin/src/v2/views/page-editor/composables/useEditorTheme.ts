import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

export type EditorTheme = 'light' | 'dark' | 'system'

const STORAGE_KEY = 'feige-admin-page-editor:theme'
const ROOT_ATTRIBUTE = 'data-editor-theme'
const MEDIA_QUERY = '(prefers-color-scheme: dark)'

function isTheme(value: unknown): value is EditorTheme {
  return value === 'light' || value === 'dark' || value === 'system'
}

function readStoredTheme(): EditorTheme {
  if (typeof window === 'undefined') return 'system'
  try {
    const stored = window.localStorage.getItem(STORAGE_KEY)
    return isTheme(stored) ? stored : 'system'
  } catch {
    return 'system'
  }
}

function getSystemDark(): boolean {
  return typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia(MEDIA_QUERY).matches
}

function applyRootTheme(theme: 'light' | 'dark'): void {
  if (typeof document === 'undefined') return
  document.documentElement.setAttribute(ROOT_ATTRIBUTE, theme)
}

export function useEditorTheme() {
  const mode = ref<EditorTheme>(readStoredTheme())
  const systemDark = ref(getSystemDark())
  let mediaQuery: MediaQueryList | null = null

  const resolvedTheme = computed<'light' | 'dark'>(() => {
    if (mode.value === 'dark') return 'dark'
    if (mode.value === 'light') return 'light'
    return systemDark.value ? 'dark' : 'light'
  })

  function apply(): void {
    applyRootTheme(resolvedTheme.value)
  }

  function persist(next: EditorTheme): void {
    if (typeof window === 'undefined') return
    try {
      window.localStorage.setItem(STORAGE_KEY, next)
    } catch {
      // The in-memory preference remains usable when storage is unavailable.
    }
  }

  function setTheme(next: EditorTheme): void {
    mode.value = next
    persist(next)
    apply()
  }

  function handleSystemThemeChange(event: MediaQueryListEvent): void {
    systemDark.value = event.matches
    if (mode.value === 'system') apply()
  }

  onMounted(() => {
    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      mediaQuery = window.matchMedia(MEDIA_QUERY)
      systemDark.value = mediaQuery.matches
      if (typeof mediaQuery.addEventListener === 'function') mediaQuery.addEventListener('change', handleSystemThemeChange)
      else mediaQuery.addListener(handleSystemThemeChange)
    }
    apply()
  })

  onBeforeUnmount(() => {
    if (!mediaQuery) return
    if (typeof mediaQuery.removeEventListener === 'function') mediaQuery.removeEventListener('change', handleSystemThemeChange)
    else mediaQuery.removeListener(handleSystemThemeChange)
    mediaQuery = null
  })

  apply()

  return {
    mode,
    resolvedTheme,
    setTheme,
  }
}
