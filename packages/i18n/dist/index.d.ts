import type { I18n } from 'vue-i18n';
export type AppLocale = 'zh-CN' | 'en-US' | 'zh-TW' | 'ja-JP';
/**
 * 存储语言设置
 */
export declare function setStoredLocale(locale: string): void;
declare const i18n: I18n;
/**
 * 动态加载指定 locale 的指定模块
 * 加载后通过 mergeLocaleMessage 合并到 i18n 实例
 */
export declare function loadLocaleModule(locale: AppLocale, moduleName: string): Promise<void>;
/**
 * 批量加载指定 locale 的全部模块
 */
export declare function loadAllModules(locale: AppLocale): Promise<void>;
/**
 * 加载当前 locale 的全部模块（初始化时调用）
 */
export declare function initLocaleModules(): Promise<void>;
/** V2 当前没有语言偏好写入接口；保留异步兼容钩子但不发起网络请求。 */
export declare function syncLocaleToBackend(_locale: string): Promise<void>;
/**
 * 获取当前语言标签
 */
export declare function getCurrentLocale(): string;
/**
 * 获取当前语言显示名
 */
export declare function getCurrentLocaleLabel(): string;
/**
 * 切换语言
 * V2 未提供语言偏好接口，当前仅在客户端本地保存。
 */
export declare function changeLocale(locale: AppLocale): Promise<void>;
/**
 * 支持的语言列表
 * I18N-004: 日语标记为需母语审校
 */
export declare const supportedLocales: Array<{
    value: AppLocale;
    label: string;
    needsReview?: boolean;
}>;
export default i18n;
