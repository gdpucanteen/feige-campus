/**
 * 语言包供给 —— H5 口径（Taro 多端文件，构建 H5 时覆盖同名的 `packs.ts`）。
 *
 * H5 入口 `app.js` 原本把四语 614KB 全打进去，其中三份对中文用户是纯死重。
 * 这里只静态中文，其余三语在**第一次切到该语言时**动态加载；加载失败继续走 zh-CN 回退，
 * 不会出现整块 key。
 *
 * 与 `packs.ts` 保持同一份导出形状：`STATIC_PACKS` + `loadPack`。
 */
import zhCNMini from '../../../../../packages/i18n/src/locales/zh-CN/mini.json'

export type LocalePackModules = Readonly<Record<string, unknown>>

export const STATIC_PACKS: LocalePackModules = {
  'zh-CN': zhCNMini,
}

type JsonModule = { default?: unknown }

const LOADERS: Record<string, () => Promise<JsonModule>> = {
  'zh-TW': () => import('../../../../../packages/i18n/src/locales/zh-TW/mini.json'),
  'en-US': () => import('../../../../../packages/i18n/src/locales/en-US/mini.json'),
  'ja-JP': () => import('../../../../../packages/i18n/src/locales/ja-JP/mini.json'),
}

export async function loadPack(locale: string): Promise<unknown | null> {
  const loader = LOADERS[locale]
  if (!loader) return null
  const mod = await loader()
  return mod?.default ?? mod ?? null
}
