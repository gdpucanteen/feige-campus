/**
 * 底栏「基础模板库」（2026-11-30，v2）。
 *
 * <p>只保留两套基础：原生白底、原生夜间。其他颜色、液态参数、选中态形状和图标
 * 一律由运营自定义，不再给花哨的整栏模板。每套模板 = 一个整栏风格 +
 * 一组 5 个入口（NAV_MENU_PRESETS）。
 *
 * <p>名称/描述属于导航配置内容，与 nav-presets.ts 同口径，不进 i18n。
 */
export interface NavBaseTemplate {
  key: string
  name: string
  description: string
  /** NAV_STYLE_PRESETS.key */
  styleKey: string
  /** NAV_MENU_PRESETS.key */
  menuKey: string
}

export const NAV_BASE_TEMPLATES: NavBaseTemplate[] = [
  {
    key: 'native-community',
    name: '原生白底',
    description: '白底细线 + 首页/消息/发布/通知/我的，贴底通栏',
    styleKey: 'paper-white',
    menuKey: 'classic-community',
  },
  {
    key: 'night-campus',
    name: '原生夜间',
    description: '近黑通栏 + 白字选中 + 经典五栏，夜间不发光、不透明',
    styleKey: 'solid-dark',
    menuKey: 'classic-community',
  },
]
