/**
 * 语言包供给 —— H5 口径（Taro 多端文件，构建 H5 时覆盖同名的 `packs.ts`）。
 *
 * H5 入口 `app.js` 原本把四语 614KB 全打进去，其中三份对中文用户是纯死重。
 * 这里四语全部按需加载：HTML 解析阶段由 `build-h5-brotli.mjs` 按用户语言预加载
 * 对应 chunk，既不让英文用户白下中文，也不让中文用户等 key（chunk 在首屏渲染前到达）。
 * 加载失败继续走 zh-CN 回退，不会出现整块 key。
 *
 * 与 `packs.ts` 保持同一份导出形状：`STATIC_PACKS` + `loadPack`。
 */
export type LocalePackModules = Readonly<Record<string, unknown>>

export const STATIC_PACKS: LocalePackModules = {}

type JsonModule = { default?: unknown }

const LOADERS: Record<string, () => Promise<JsonModule>> = {
  'zh-CN': () =>
    import(/* webpackChunkName: "locale-zh-cn" */ '../../../../../packages/i18n/src/locales/zh-CN/mini.json'),
  'zh-TW': () =>
    import(/* webpackChunkName: "locale-zh-tw" */ '../../../../../packages/i18n/src/locales/zh-TW/mini.json'),
  'en-US': () =>
    import(/* webpackChunkName: "locale-en-us" */ '../../../../../packages/i18n/src/locales/en-US/mini.json'),
  'ja-JP': () =>
    import(/* webpackChunkName: "locale-ja-jp" */ '../../../../../packages/i18n/src/locales/ja-JP/mini.json'),
}

export async function loadPack(locale: string): Promise<unknown | null> {
  const loader = LOADERS[locale]
  if (!loader) return null
  const mod = await loader()
  return mod?.default ?? mod ?? null
}
