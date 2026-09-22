import { createI18n } from 'vue-i18n';
// I18N-002: 按模块拆分 locale 文件，首次仅加载 common 模块，其余按需加载
import zhCNCommon from './locales/zh-CN/common.json';
import enUSCommon from './locales/en-US/common.json';
import zhTWCommon from './locales/zh-TW/common.json';
import jaJPCommon from './locales/ja-JP/common.json';
/** 各 locale 的全部模块名列表（用于按需加载） */
const MODULE_NAMES = [
    'content', 'errand', 'user', 'trade', 'social', 'payment',
    'course', 'ai', 'validation', 'admin',
];
// Keep the eagerly loaded common bundle out of the dynamic import graph. An
// explicit map works in Vite and Webpack without ambiguous template imports.
const localeModuleLoaders = {
    'zh-CN': {
        content: () => import('./locales/zh-CN/content.json'),
        errand: () => import('./locales/zh-CN/errand.json'),
        user: () => import('./locales/zh-CN/user.json'),
        trade: () => import('./locales/zh-CN/trade.json'),
        social: () => import('./locales/zh-CN/social.json'),
        payment: () => import('./locales/zh-CN/payment.json'),
        course: () => import('./locales/zh-CN/course.json'),
        ai: () => import('./locales/zh-CN/ai.json'),
        validation: () => import('./locales/zh-CN/validation.json'),
        admin: () => import('./locales/zh-CN/admin.json'),
    },
    'en-US': {
        content: () => import('./locales/en-US/content.json'),
        errand: () => import('./locales/en-US/errand.json'),
        user: () => import('./locales/en-US/user.json'),
        trade: () => import('./locales/en-US/trade.json'),
        social: () => import('./locales/en-US/social.json'),
        payment: () => import('./locales/en-US/payment.json'),
        course: () => import('./locales/en-US/course.json'),
        ai: () => import('./locales/en-US/ai.json'),
        validation: () => import('./locales/en-US/validation.json'),
        admin: () => import('./locales/en-US/admin.json'),
    },
    'zh-TW': {
        content: () => import('./locales/zh-TW/content.json'),
        errand: () => import('./locales/zh-TW/errand.json'),
        user: () => import('./locales/zh-TW/user.json'),
        trade: () => import('./locales/zh-TW/trade.json'),
        social: () => import('./locales/zh-TW/social.json'),
        payment: () => import('./locales/zh-TW/payment.json'),
        course: () => import('./locales/zh-TW/course.json'),
        ai: () => import('./locales/zh-TW/ai.json'),
        validation: () => import('./locales/zh-TW/validation.json'),
        admin: () => import('./locales/zh-TW/admin.json'),
    },
    'ja-JP': {
        content: () => import('./locales/ja-JP/content.json'),
        errand: () => import('./locales/ja-JP/errand.json'),
        user: () => import('./locales/ja-JP/user.json'),
        trade: () => import('./locales/ja-JP/trade.json'),
        social: () => import('./locales/ja-JP/social.json'),
        payment: () => import('./locales/ja-JP/payment.json'),
        course: () => import('./locales/ja-JP/course.json'),
        ai: () => import('./locales/ja-JP/ai.json'),
        validation: () => import('./locales/ja-JP/validation.json'),
        admin: () => import('./locales/ja-JP/admin.json'),
    },
};
/** 已加载的模块缓存（避免重复加载） */
const loadedModules = new Set();
/**
 * 获取本地存储的语言 (兼容 Taro 小程序和 Web)
 */
function getStoredLocale() {
    // Web 环境
    if (typeof localStorage !== 'undefined') {
        return localStorage.getItem('lang') || 'zh-CN';
    }
    // Taro 小程序环境
    try {
        // eslint-disable-next-line @typescript-eslint/no-require-imports
        const Taro = require('@tarojs/taro');
        return Taro.getStorageSync('lang') || 'zh-CN';
    }
    catch {
        return 'zh-CN';
    }
}
/**
 * 存储语言设置
 */
export function setStoredLocale(locale) {
    if (typeof localStorage !== 'undefined') {
        localStorage.setItem('lang', locale);
    }
    try {
        // eslint-disable-next-line @typescript-eslint/no-require-imports
        const Taro = require('@tarojs/taro');
        Taro.setStorageSync('lang', locale);
    }
    catch {
        // 非 Taro 环境, 忽略
    }
}
const i18n = createI18n({
    legacy: false,
    locale: getStoredLocale(),
    fallbackLocale: 'zh-CN',
    messages: {
        'zh-CN': zhCNCommon,
        'en-US': enUSCommon,
        'zh-TW': zhTWCommon,
        'ja-JP': jaJPCommon,
    },
});
// ============ I18N-002: 按需加载 locale 模块 ============
/**
 * 动态加载指定 locale 的指定模块
 * 加载后通过 mergeLocaleMessage 合并到 i18n 实例
 */
export async function loadLocaleModule(locale, moduleName) {
    const cacheKey = `${locale}:${moduleName}`;
    if (loadedModules.has(cacheKey))
        return;
    try {
        // 使用动态 import 实现按需加载（Vite/Webpack/Taro 均支持）
        const loader = localeModuleLoaders[locale][moduleName];
        if (!loader)
            return;
        const messages = (await loader()).default;
        i18n.global.mergeLocaleMessage(locale, messages);
        loadedModules.add(cacheKey);
    }
    catch (err) {
        console.warn(`[i18n] 加载模块失败: ${locale}/${moduleName}`, err);
        // A business chunk may 404 after a deployment or fail on a weak network.
        // Load the stable Chinese bundle so the UI never falls back to raw message keys.
        if (locale !== 'zh-CN') {
            await loadLocaleModule('zh-CN', moduleName);
        }
    }
}
/**
 * 批量加载指定 locale 的全部模块
 */
export async function loadAllModules(locale) {
    await Promise.all(MODULE_NAMES.map((m) => loadLocaleModule(locale, m)));
}
/**
 * 加载当前 locale 的全部模块（初始化时调用）
 */
export async function initLocaleModules() {
    const locale = localeRef().value;
    await loadAllModules(locale);
    // 同时加载 fallback locale 的模块
    if (locale !== 'zh-CN') {
        await loadAllModules('zh-CN');
    }
}
// ============ I18N-003: 登录时同步语言偏好到后端 ============
/**
 * Mini 端 feige-auth 存储中的 accessToken/refreshToken 是 hex 编码后的混淆值
 * （apps/mini-program/src/stores/auth.ts encodeToken）。此处与
 * services/api/auth-di.ts 的 _decodeHex 保持同一实现，恢复原始 token。
 */
function decodeHexToken(encoded) {
    try {
        let result = '';
        for (let i = 0; i < encoded.length; i += 2) {
            result += String.fromCharCode(parseInt(encoded.slice(i, i + 2), 16));
        }
        return result;
    }
    catch {
        return encoded;
    }
}
/**
 * 将语言偏好同步到后端 user 配置
 * 在登录成功后或切换语言时调用
 */
export async function syncLocaleToBackend(locale) {
    try {
        // 尝试从 localStorage / Taro Storage 获取 token 和 baseUrl
        let token = null;
        let baseUrl = '';
        if (typeof localStorage !== 'undefined') {
            // Web/Admin 环境
            token = localStorage.getItem('admin_token') || sessionStorage.getItem('admin_token');
            // I18N-003: 使用环境变量获取 API 基地址，不依赖应用内部模块
            baseUrl = import.meta?.env?.VITE_API_BASE || '';
        }
        else {
            // Taro 小程序环境
            try {
                // eslint-disable-next-line @typescript-eslint/no-require-imports
                const Taro = require('@tarojs/taro');
                const authData = Taro.getStorageSync('feige-auth');
                if (authData) {
                    const parsed = JSON.parse(authData);
                    // Bug修复: 存储层持久化的是 hex 编码后的 token（见 apps/mini-program/src/stores/auth.ts
                    // 的 encodeToken F8 编码层，services/api/auth-di.ts 降级读取同样先 _decodeHex），
                    // 直接把编码值放进 Authorization 会得到 401，语言偏好因此从未同步成功。
                    token = parsed.accessToken ? decodeHexToken(parsed.accessToken) : null;
                }
                // 使用 Taro 编译时注入的环境变量获取 BASE_URL，不直接依赖 core.ts
                baseUrl = process.env.TARO_APP_API || '';
            }
            catch {
                // 非 Taro 环境
            }
        }
        if (!token)
            return;
        // PKG-I18N-01注释: 此处使用 fetch 而非应用层 API client 是设计决策：
        // i18n 包是独立的共享包，不应依赖应用层的 core.ts/api 模块（避免循环依赖）。
        // 通过环境变量获取 baseUrl + 从 Storage 获取 token，自行构建请求。
        // 添加超时保护（5秒），防止网络问题阻塞主流程
        const controller = new AbortController();
        const timeoutId = setTimeout(() => controller.abort(), 5000);
        await fetch(`${baseUrl}/v1/user/locale`, {
            method: 'POST',
            headers: {
                'Content-Type': 'application/json',
                'Authorization': `Bearer ${token}`,
                'Accept-Language': locale,
            },
            body: JSON.stringify({ locale }),
            signal: controller.signal,
        }).catch(() => {
            // 后端可能未实现此接口，静默失败
        }).finally(() => {
            clearTimeout(timeoutId);
        });
    }
    catch {
        // 同步失败不影响主流程
    }
}
/**
 * 组合式模式（legacy:false）下 global.locale 是响应式引用，
 * 但 I18n 基础类型将其标为 string | WritableComputedRef 联合，此处安全收窄。
 */
function localeRef() {
    return i18n.global.locale;
}
/**
 * 获取当前语言标签
 */
export function getCurrentLocale() {
    return localeRef().value;
}
/**
 * 获取当前语言显示名
 */
export function getCurrentLocaleLabel() {
    const locale = localeRef().value;
    const labels = {
        'zh-CN': '简体中文',
        'en-US': 'English',
        'zh-TW': '繁體中文',
        'ja-JP': '日本語',
    };
    return labels[locale] || '简体中文';
}
/**
 * 切换语言
 * I18N-003: 切换时同步语言偏好到后端
 */
export async function changeLocale(locale) {
    localeRef().value = locale;
    setStoredLocale(locale);
    // I18N-003: 同步语言偏好到后端
    syncLocaleToBackend(locale);
    // I18N-002: 按需加载该 locale 的全部模块
    await loadAllModules(locale);
}
/**
 * 支持的语言列表
 * I18N-004: 日语标记为需母语审校
 */
export const supportedLocales = [
    { value: 'zh-CN', label: '简体中文' },
    { value: 'en-US', label: 'English' },
    { value: 'zh-TW', label: '繁體中文' },
    // I18N-004: 日语翻译可能为机器翻译，标记 needsReview 提示需母语审校
    { value: 'ja-JP', label: '日本語', needsReview: true },
];
export default i18n;
