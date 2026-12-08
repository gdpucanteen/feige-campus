/**
 * 底部导航「整栏风格」预设（2026-11-30，v2）。
 *
 * <p>运营明确要求收掉花哨配色：基础风格只保留黑白两套，其他颜色、材质参数、
 * 选中态形状都由运营在后台自定义。液态玻璃不再是独立预设，仍由材质总开关
 * `liquidEnabled` + 液态参数控制；想用液态就从当前配置打开开关再调。
 *
 * <p>名称/描述是导航配置内容（不是后台 UI 文案），和 nav-presets.ts 同口径不进 i18n。
 * 所有颜色都是 #RRGGBB，服务端 NavConfigService 的校验口径一致。
 */
export interface NavStylePreset {
  key: string
  name: string
  description: string
  /** 材质：普通实底 / 液态玻璃。 */
  mode: 'solid' | 'glass'
  backgroundColor: string
  color: string
  selectedColor: string
  height: number
  borderStyle: 'black' | 'white' | 'none'
  borderWidth: number
  borderColor: string
  borderLineStyle: 'solid' | 'dashed' | 'dotted'
  /** 玻璃材质覆盖项；未写的字段沿用 GLASS_DEFAULTS。 */
  glass: Record<string, string | number | boolean>
}

export const NAV_STYLE_PRESETS: NavStylePreset[] = [
  {
    key: 'paper-white',
    name: '原生白底',
    description: '白底细线、贴底通栏，最像原生 tabBar；其他颜色自己改',
    mode: 'solid',
    backgroundColor: '#FFFFFF',
    color: '#7A7A7A',
    selectedColor: '#111111',
    height: 104,
    borderStyle: 'black',
    borderWidth: 1,
    borderColor: '#E5E7EB',
    borderLineStyle: 'solid',
    glass: { enabled: false, sideMargin: 0, bottomGap: 0, radius: 0, shadowOpacity: 0, activeFillOpacity: 0, activeBorderOpacity: 0, highlightOpacity: 0, borderWidth: 0, labelFontSize: 22 },
  },
  {
    key: 'solid-dark',
    name: '原生夜间',
    description: '近黑通栏 + 白色选中，夜间不发光、不透明；其他颜色自己改',
    mode: 'solid',
    backgroundColor: '#17181A',
    color: '#8C8F96',
    selectedColor: '#FFFFFF',
    height: 108,
    borderStyle: 'white',
    borderWidth: 1,
    borderColor: '#2A2C31',
    borderLineStyle: 'solid',
    glass: { enabled: false, sideMargin: 0, bottomGap: 0, radius: 0, shadowOpacity: 0, activeFillOpacity: 0, activeBorderOpacity: 0, highlightOpacity: 0, borderWidth: 0, labelFontSize: 22 },
  },
]

/**
 * 整栏菜单组合：只换 5 个槽位的入口（key/名称/图标/路径/凸起/红点），
 * 全局风格与颜色由上面的 NAV_STYLE_PRESETS 管，两者可以自由搭配。
 */
export interface NavMenuPreset {
  key: string
  name: string
  description: string
  /** 取 NAV_ITEM_PRESETS 的 key，保证图标和页面都经过 registry 校验。 */
  itemKeys: string[]
}

export const NAV_MENU_PRESETS: NavMenuPreset[] = [
  {
    key: 'classic-community',
    name: '经典社区',
    description: '首页 · 消息 · 发布 · 通知 · 我的，最稳的默认五栏',
    itemKeys: ['home', 'dm', 'create', 'notifications', 'profile'],
  },
  {
    key: 'campus-service',
    name: '校园服务',
    description: '把「跑腿」提到第二栏，适合开学季/代取快递',
    itemKeys: ['home', 'errand', 'create', 'notifications', 'profile'],
  },
  {
    key: 'content-favorites',
    name: '内容收藏',
    description: '消息之后直接给「收藏」，适合内容型校园社区',
    itemKeys: ['home', 'dm', 'create', 'favorites', 'profile'],
  },
  {
    key: 'secondhand-first',
    name: '二手优先',
    description: '首页 · 消息 · 闲置发布 · 收藏 · 我的，适合二手交易为主的校区',
    itemKeys: ['home', 'dm', 'listing', 'favorites', 'profile'],
  },
]
