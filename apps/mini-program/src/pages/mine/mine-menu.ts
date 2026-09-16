/**
 * mine 页菜单分组 + 资产格式化纯逻辑（P1-16）。
 *
 * 分组仅调整信息架构：22 项菜单的 text/icon/url 与原平铺版完全一致，
 * 不新增/删除/改路由，保证既有深链与埋点不受影响。
 * text 为 i18n key（中文原文即 key），页面渲染时经 t() 翻译。
 */
export interface MineMenuItem {
  icon: string
  text: string
  url: string
}

export interface MineMenuGroup {
  title: string
  items: MineMenuItem[]
}

/** 四组菜单：内容管理 / 交易订单 / 社区互动 / 设置支持 */
export const MENU_GROUPS: MineMenuGroup[] = [
  {
    title: '内容管理',
    items: [
      { icon: '📊', text: '创作中心', url: '/package_misc/pages/creator-center/index' },
      { icon: '🎁', text: '邀请好友', url: '/package_misc/pages/invite/index' },
      { icon: '📋', text: '我的发布', url: '/pages/my-posts/index' },
      { icon: '📮', text: '收货地址', url: '/package_misc/pages/address/index' },
      { icon: '🗂️', text: '收藏夹', url: '/package_misc/pages/collect-folders/index' },
      { icon: '❤️', text: '我的关注', url: '/pages/my-follow/index' },
      { icon: '👥', text: '我的粉丝', url: '/pages/my-fans/index' },
      { icon: '🌐', text: '跨校广场', url: '/package_cross/pages/square/index' },
      { icon: '🔥', text: '热帖榜', url: '/package_misc/pages/hot-posts/index' },
      { icon: '🏷️', text: '板块广场', url: '/package_misc/pages/plate-list/index' },
    ],
  },
  {
    title: '交易订单',
    items: [
      { icon: '🛍️', text: '二手交易', url: '/package_trade/pages/secondhand/index' },
      { icon: '📦', text: '交易中心', url: '/package_trade/pages/secondhand/my-center' },
      { icon: '🛵', text: '跑腿大厅', url: '/package_errand/pages/errand-list/index' },
      { icon: '🎉', text: '组局', url: '/package_trade/pages/party-list/index' },
      { icon: '💰', text: '悬赏大厅', url: '/package_misc/pages/reward/index' },
      { icon: '🎁', text: '积分兑换', url: '/package_misc/pages/exchange-center/index' },
      { icon: '💳', text: '增值服务', url: '/package_misc/pages/recharge/index' },
    ],
  },
  {
    title: '社区互动',
    items: [
      { icon: '🎯', text: '每日任务', url: '/package_misc/pages/task-center/index' },
      { icon: '⏰', text: '打卡活动', url: '/package_misc/pages/clock-in/index' },
      { icon: '🎉', text: '活动中心', url: '/package_misc/pages/activity-list/index' },
      { icon: '🤖', text: 'AI助手', url: '/package_ai/pages/ai-chat/index' },
      { icon: '📅', text: '课程表', url: '/package_schedule/pages/schedule/index' },
      { icon: '📊', text: '评分系统', url: '/package_rating/pages/category-list/index' },
    ],
  },
  {
    title: '设置支持',
    items: [
      { icon: '🎓', text: '校友认证', url: '/package_misc/pages/verify/index' },
      { icon: '🏫', text: '切换学校', url: '/package_misc/pages/change-school/index' },
      { icon: '⚙️', text: '设置', url: '/pages/settings/index' },
      { icon: 'ℹ️', text: '关于我们', url: '/package_misc/pages/about/index' },
    ],
  },
]

/** 资产聚合条三卡的目标页（与分组菜单路由一致） */
export const ASSET_ROUTES = {
  wallet: '/package_trade/pages/secondhand/my-center',
  score: '/package_misc/pages/exchange-center/index',
  ai: '/package_misc/pages/recharge/index',
} as const

/**
 * 资产数值展示：接口失败/未返回（null/undefined/NaN）显示 "—"，
 * 其余按字符串渲染（钱包余额由调用方先格式化为两位小数）。
 */
export const formatAssetValue = (value: number | null | undefined, formatter?: (v: number) => string): string => {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return formatter ? formatter(value) : String(value)
}
