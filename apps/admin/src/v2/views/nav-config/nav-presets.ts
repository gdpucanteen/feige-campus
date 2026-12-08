/**
 * 底部导航「入口预设」（2026-11-11）。
 *
 * <p>运营反馈：加槽位只能自己编一个 key（`slot-5`）+ 自己挑图标和路径，等于"没地方选择"。
 * 这里把产品真实存在的底栏入口收成预设——一次点选就把 key / 显示名 / 图标 / 跳转页 /
 * 凸起 / 红点全部填好，剩下的只是微调颜色与尺寸。
 *
 * <p>约束：`icon` 只能取 `nav-icons.ts` 的内置白名单 key（服务端 NavConfigService.BUILTIN_ICONS
 * 校验）或 `media:<uuid>`；`path` 必须出现在 `page-registry.ts`。内置库目前只有 6 个官方形状
 * （home/dm/create/notifications(心形)/profile/errand），所以「收藏」借用心形图标并在此注明。
 *
 * <p>`label` / `note` 是导航项数据（渲染到小程序底栏的内容），不是后台 UI 文案，不进 i18n。
 */
export interface NavItemPreset {
  key: string
  /** 底栏显示名；空串 = Threads 式无字凸起键 */
  label: string
  icon: string
  path: string
  raised?: boolean
  badge?: '' | 'unread'
  /** 预设说明（管理端选择器里的一行小字） */
  note: string
}

export const NAV_ITEM_PRESETS: NavItemPreset[] = [
  // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
  { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index', note: '广场信息流' }, // bug4-ignore: 导航项数据
  { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index', note: '私信会话列表' }, // bug4-ignore: 导航项数据
  { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true, note: '凸起发布键（无文字）' }, // bug4-ignore: 导航项数据
  { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index', badge: 'unread', note: '通知中心 + 未读红点' }, // bug4-ignore: 导航项数据
  { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index', note: '个人主页入口' }, // bug4-ignore: 导航项数据
  { key: 'favorites', label: '收藏', icon: 'notifications', path: '/v2/pages-trade/favorites/index', note: '我的收藏（借用心形图标）' }, // bug4-ignore: 导航项数据
  { key: 'errand', label: '跑腿', icon: 'errand', path: '/v2/pages-trade/errand-publish/index', note: '校园跑腿发布' }, // bug4-ignore: 导航项数据
  { key: 'listing', label: '闲置', icon: 'create', path: '/v2/pages-trade/listing-publish/index', note: '发布二手闲置（借发布键图标）' }, // bug4-ignore: 导航项数据
]

export const NAV_ITEM_PRESET_KEYS = NAV_ITEM_PRESETS.map((p) => p.key)

export function findNavItemPreset(key: string): NavItemPreset | undefined {
  return NAV_ITEM_PRESETS.find((p) => p.key === key)
}
