// 确保应用级 Pinia 先被激活（模块级 setActivePinia），页面/单测直接 useLocaleStore() 即可。
import './pinia'
import { defineStore } from 'pinia'
import { computed } from 'vue'
import {
  MINI_LOCALES,
  locale as i18nLocale,
  setLocale as i18nSetLocale,
  type MiniLocale,
} from '../i18n'

export type { MiniLocale }

/**
 * 语言 store（R-15 第一刀，跨页场景：语言切换即时生效）。
 *
 * 单一状态源 = `v2/i18n/index.ts` 的 `locale` ref：
 * - store 不保存第二份 locale（`current` 是 computed，直接读 i18n ref）；
 * - 不写第二套 storage（持久化只在 `i18n.setLocale` 内单点写 `feige.mini.locale`）；
 * - 只接受 i18n 的 allowlist（`MINI_LOCALES`，非法值返回 false 且不写坏存储）。
 * 因此语言切换对所有页面/所有消费方即时生效，不产生双写与不同步。
 */
export const useLocaleStore = defineStore('locale', () => {
  const current = computed<MiniLocale>(() => i18nLocale.value)
  const locales: readonly MiniLocale[] = MINI_LOCALES

  function setLocale(next: MiniLocale): boolean {
    return i18nSetLocale(next)
  }

  return { current, locales, setLocale }
})
