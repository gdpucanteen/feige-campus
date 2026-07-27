import { createI18n } from 'vue-i18n';
import type { I18n } from 'vue-i18n';

import zhCN from './locales/zh-CN.json';
import enUS from './locales/en-US.json';
import zhTW from './locales/zh-TW.json';
import jaJP from './locales/ja-JP.json';

export type AppLocale = 'zh-CN' | 'en-US' | 'zh-TW' | 'ja-JP';

/**
 * 获取本地存储的语言 (兼容 Taro 小程序和 Web)
 */
function getStoredLocale(): string {
  // Web 环境
  if (typeof localStorage !== 'undefined') {
    return localStorage.getItem('lang') || 'zh-CN';
  }
  // Taro 小程序环境
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const Taro = require('@tarojs/taro');
    return Taro.getStorageSync('lang') || 'zh-CN';
  } catch {
    return 'zh-CN';
  }
}

/**
 * 存储语言设置
 */
export function setStoredLocale(locale: string): void {
  if (typeof localStorage !== 'undefined') {
    localStorage.setItem('lang', locale);
  }
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const Taro = require('@tarojs/taro');
    Taro.setStorageSync('lang', locale);
  } catch {
    // 非 Taro 环境, 忽略
  }
}

const i18n: I18n = createI18n({
  legacy: false,
  locale: getStoredLocale(),
  fallbackLocale: 'zh-CN',
  messages: {
    'zh-CN': zhCN,
    'en-US': enUS,
    'zh-TW': zhTW,
    'ja-JP': jaJP,
  },
});

export default i18n;

/**
 * 组合式模式（legacy:false）下 global.locale 是响应式引用，
 * 但 I18n 基础类型将其标为 string | WritableComputedRef 联合，此处安全收窄。
 */
function localeRef(): { value: string } {
  return i18n.global.locale as unknown as { value: string };
}

/**
 * 获取当前语言标签
 */
export function getCurrentLocaleLabel(): string {
  const locale = localeRef().value;
  const labels: Record<string, string> = {
    'zh-CN': '简体中文',
    'en-US': 'English',
    'zh-TW': '繁體中文',
    'ja-JP': '日本語',
  };
  return labels[locale] || '简体中文';
}

/**
 * 切换语言
 */
export function changeLocale(locale: AppLocale): void {
  localeRef().value = locale;
  setStoredLocale(locale);
}

/**
 * 支持的语言列表
 */
export const supportedLocales: Array<{ value: AppLocale; label: string }> = [
  { value: 'zh-CN', label: '简体中文' },
  { value: 'en-US', label: 'English' },
  { value: 'zh-TW', label: '繁體中文' },
  { value: 'ja-JP', label: '日本語' },
];
