import { defineComponent, nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useEditorTheme } from './useEditorTheme'

function mountTheme() {
  let theme!: ReturnType<typeof useEditorTheme>
  const wrapper = mount(defineComponent({
    setup() {
      theme = useEditorTheme()
      return () => null
    },
  }))
  return { wrapper, theme }
}

beforeEach(() => {
  window.localStorage.clear()
  document.documentElement.removeAttribute('data-editor-theme')
  vi.restoreAllMocks()
})

describe('useEditorTheme', () => {
  it('defaults to system and resolves a light theme when matchMedia is unavailable', () => {
    const { wrapper, theme } = mountTheme()

    expect(theme.mode.value).toBe('system')
    expect(theme.resolvedTheme.value).toBe('light')
    expect(document.documentElement.dataset.editorTheme).toBe('light')

    wrapper.unmount()
  })

  it('persists an explicit theme and updates the root attribute', async () => {
    const { wrapper, theme } = mountTheme()

    theme.setTheme('dark')
    await nextTick()

    expect(theme.mode.value).toBe('dark')
    expect(theme.resolvedTheme.value).toBe('dark')
    expect(document.documentElement.dataset.editorTheme).toBe('dark')
    expect(window.localStorage.getItem('feige-admin-page-editor:theme')).toBe('dark')

    wrapper.unmount()
  })

  it('reacts to system theme changes and removes the media listener on unmount', async () => {
    let listener: ((event: MediaQueryListEvent) => void) | undefined
    const removeEventListener = vi.fn()
    vi.spyOn(window, 'matchMedia').mockImplementation(() => ({
      matches: true,
      media: '(prefers-color-scheme: dark)',
      onchange: null,
      addEventListener: (_type: string, callback: EventListenerOrEventListenerObject) => {
        listener = callback as (event: MediaQueryListEvent) => void
      },
      removeEventListener,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      dispatchEvent: vi.fn(),
    }) as MediaQueryList)

    const { wrapper, theme } = mountTheme()
    expect(theme.resolvedTheme.value).toBe('dark')

    theme.setTheme('system')
    expect(document.documentElement.dataset.editorTheme).toBe('dark')

    Object.defineProperty(window, 'matchMedia', { configurable: true, value: () => ({ matches: false, media: '(prefers-color-scheme: dark)' }) })
    listener?.({ matches: false } as MediaQueryListEvent)
    await nextTick()
    expect(theme.resolvedTheme.value).toBe('light')
    expect(document.documentElement.dataset.editorTheme).toBe('light')

    wrapper.unmount()
    expect(removeEventListener).toHaveBeenCalled()
  })
})
