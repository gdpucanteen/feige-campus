import { defineStore } from 'pinia'
import Taro from '@tarojs/taro'

/**
 * P1-4修复: 全局主题 Store
 *
 * 替代原来 settings/index.vue 中仅写 storage 的局部方案，
 * 实现暗色模式和字号设置在全局即时生效。
 *
 * 暗色模式策略:
 *   1. 微信小程序: 通过 theme.json + Taro.setNavigationBarColor/setTabBarStyle 原生 API
 *   2. H5: 通过 document.documentElement.classList 切换 .dark/.light
 *   3. CSS 变量在 app.scss 中通过 .theme-dark / .theme-light class 覆盖
 *
 * 字号策略:
 *   1. H5: 通过 --font-scale CSS 变量全局缩放
 *   2. 小程序: 存储 scale 值，各页面通过 storeToRefs 读取并应用内联样式
 */

export type DarkModePreference = 'auto' | 'light' | 'dark'
export type FontSize = 'small' | 'medium' | 'large' | 'xlarge'

const FONT_SCALE_MAP: Record<FontSize, number> = {
  small: 0.875,
  medium: 1,
  large: 1.125,
  xlarge: 1.25,
}

/** 暗色模式下的原生导航栏/TabBar 配色 */
const DARK_NAV_BG = '#1a1a1a'
const LIGHT_NAV_BG = '#ffffff'
const DARK_TAB_BG = '#1a1a1a'
const LIGHT_TAB_BG = '#ffffff'

/** 标记系统主题监听是否已注册，避免重复注册 */
let systemThemeListenerRegistered = false

export const useThemeStore = defineStore('theme', {
  state: () => ({
    /** 暗色模式偏好: auto=跟随系统, light=强制亮色, dark=强制暗色 */
    darkPreference: (Taro.getStorageSync('theme_darkPreference') as DarkModePreference) || 'auto',
    /** 字号设置 */
    fontSize: (Taro.getStorageSync('theme_fontSize') as FontSize) || 'medium',
    /** 当前实际是否暗色（auto 模式下跟随系统） */
    isDark: false,
  }),

  getters: {
    /** 字号缩放比例 */
    fontScale: (state) => FONT_SCALE_MAP[state.fontSize] ?? 1,
    /** 暗色模式 class，用于根 view 绑定 */
    themeClass: (state) => state.isDark ? 'theme-dark' : 'theme-light',
  },

  actions: {
    /** 初始化: 从 storage 恢复并检测系统暗色模式，注册系统主题变化监听 */
    init() {
      this.applyDarkPreference()
      this.applyFontSize()
      this.registerSystemThemeListener()
    },

    /** 注册系统主题变化监听（仅注册一次） */
    registerSystemThemeListener() {
      if (systemThemeListenerRegistered) return
      systemThemeListenerRegistered = true

      // 微信小程序: 监听系统主题切换
      if (typeof Taro.onThemeChange === 'function') {
        try {
          Taro.onThemeChange(() => {
            this.onSystemThemeChange()
          })
        } catch {
          // 静默失败
        }
      }
    },

    /** 设置暗色模式偏好 */
    setDarkPreference(pref: DarkModePreference) {
      this.darkPreference = pref
      Taro.setStorageSync('theme_darkPreference', pref)
      this.applyDarkPreference()
    },

    /** 切换暗色模式 (auto -> dark -> light -> auto 循环) */
    toggleDarkMode() {
      if (this.darkPreference === 'auto') this.setDarkPreference('dark')
      else if (this.darkPreference === 'dark') this.setDarkPreference('light')
      else this.setDarkPreference('auto')
    },

    /** 设置字号 */
    setFontSize(size: FontSize) {
      this.fontSize = size
      Taro.setStorageSync('theme_fontSize', size)
      this.applyFontSize()
    },

    /** 应用暗色模式偏好 — 多端统一处理 */
    applyDarkPreference() {
      let dark = false
      if (this.darkPreference === 'dark') {
        dark = true
      } else if (this.darkPreference === 'auto') {
        // 跟随系统: 尝试获取系统信息
        try {
          const sysInfo = Taro.getSystemInfoSync()
          dark = sysInfo.theme === 'dark'
        } catch {
          dark = false
        }
      }

      const changed = this.isDark !== dark
      this.isDark = dark

      // H5 环境: 直接操作 document
      if (typeof document !== 'undefined' && document.documentElement) {
        document.documentElement.classList.toggle('dark', dark)
        document.documentElement.classList.toggle('light', !dark)
      }

      // 小程序环境: 通过原生 API 设置导航栏和 TabBar 配色
      if (changed) {
        this.applyNativeTheme(dark)
      }

      // 持久化当前状态
      try {
        Taro.setStorageSync('theme_isDark', dark)
      } catch {
        // 静默失败
      }
    },

    /** 应用原生导航栏和 TabBar 暗色样式（微信小程序） */
    applyNativeTheme(dark: boolean) {
      const navBg = dark ? DARK_NAV_BG : LIGHT_NAV_BG
      const tabBg = dark ? DARK_TAB_BG : LIGHT_TAB_BG
      const navStyle: 'black' | 'white' = dark ? 'white' : 'black'
      const tabBorderStyle: 'black' | 'white' = dark ? 'black' : 'white'

      // 设置导航栏颜色
      try {
        Taro.setNavigationBarColor({
          frontColor: navStyle === 'white' ? '#ffffff' : '#000000',
          backgroundColor: navBg,
        })
      } catch {
        // 静默失败（非微信小程序环境）
      }

      // 设置 TabBar 样式
      try {
        Taro.setTabBarStyle({
          backgroundColor: tabBg,
          borderStyle: tabBorderStyle,
          color: dark ? '#666666' : '#999999',
          selectedColor: dark ? '#6366F1' : '#4F46E5',
        })
      } catch {
        // 静默失败（非微信小程序环境或无 TabBar）
      }
    },

    /** 应用字号 — 通过全局 CSS 变量 --font-scale 缩放 */
    applyFontSize() {
      const scale = this.fontScale

      // H5 环境直接操作 document
      if (typeof document !== 'undefined' && document.documentElement) {
        document.documentElement.style.setProperty('--font-scale', String(scale))
      }

      // 小程序环境: 存储 scale 值，页面可通过 storeToRefs 读取
      try {
        Taro.setStorageSync('theme_fontScale', scale)
      } catch {
        // 静默失败
      }
    },

    /** 系统主题变化时重新计算（auto 模式下生效） */
    onSystemThemeChange() {
      if (this.darkPreference === 'auto') {
        this.applyDarkPreference()
      }
    },
  },
})
