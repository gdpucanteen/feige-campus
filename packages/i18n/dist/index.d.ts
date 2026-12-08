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
 *
 * 启动只同步加载首屏壳层真正会用到 `admin` / `validation` 两包，其余域包排到浏览器空闲；
 * 之前 10 个模块 + zh-CN fallback 共 20 个 JSON chunk 会在 `app.mount` 后立刻并发抢占带宽，
 * 把首个路由页的 JS 下载挤到后面（2026-11-29 低代码编辑器 LCP 实测 5.2–5.8s 的组成之一）。
 * 未进首屏的域包晚一点合并，页面切过去时通常已就绪；万一未就绪也只是短暂显示 key，不阻塞渲染。
 */
export declare function initLocaleModules(routePath?: string): Promise<void>;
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
