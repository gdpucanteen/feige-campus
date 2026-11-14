/**
 * 低代码文案语言键的唯一形态定义（组件 props 与 pageMeta 外壳共用）。
 *
 * 约定：`<prop名>I18nKey` 与 `<prop名>` 成对出现，字面值是运营兜底，键是有语言包的点路径；
 * 运行时优先取词，缺键/空串回退字面值。收窄成正则而非"任意字符串"，因为键最终会进
 * `t()` 动态查找——放任数组索引或空格进去只会在端上静默回退，运营却以为配好了。
 */
export const LOWCODE_I18N_KEY_PROP_SUFFIX = 'I18nKey'
export const LOWCODE_I18N_KEY_RE = /^(?=.{1,96}$)[a-zA-Z0-9_][a-zA-Z0-9_-]*(?:\.[a-zA-Z0-9_-]+)*$/
