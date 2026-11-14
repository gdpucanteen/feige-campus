/**
 * 语言包供给 —— weapp / 单测口径（`packs.h5.ts` 不存在时的默认解析目标）。
 *
 * 微信端四语**全量静态**：小程序没有可靠的运行时按需加载手段（全仓无生产级 `import()`），
 * 宁可占体积也不能让 en / zh-TW / ja 用户拿到 key 而不是文案。
 *
 * H5 端由 `packs.h5.ts` 覆盖同名导出（Taro 多端文件解析），只静态中文、其余按需。
 * 两个文件必须保持**同一份导出形状**：`STATIC_PACKS` + `loadPack`。
 */
import zhCNMini from '../../../../../packages/i18n/src/locales/zh-CN/mini.json'
import enUSMini from '../../../../../packages/i18n/src/locales/en-US/mini.json'
import zhTWMini from '../../../../../packages/i18n/src/locales/zh-TW/mini.json'
import jaJPMini from '../../../../../packages/i18n/src/locales/ja-JP/mini.json'

export type LocalePackModules = Readonly<Record<string, unknown>>

export const STATIC_PACKS: LocalePackModules = {
  'zh-CN': zhCNMini,
  'en-US': enUSMini,
  'zh-TW': zhTWMini,
  'ja-JP': jaJPMini,
}

/** weapp/测试已是全量静态，没有可补的包。签名与 H5 版保持一致。 */
export async function loadPack(_locale: string): Promise<unknown | null> {
  return null
}
