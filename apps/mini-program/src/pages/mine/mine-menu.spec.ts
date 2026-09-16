/**
 * mine 页菜单分组测试 — P1-16
 * 约束: 四组（内容管理/交易订单/社区互动/设置支持）共 23 项
 * （P1-16 重构时 22 项 + P1-5 新增"每日任务"），
 * 每项的 url 必须与重构前平铺菜单完全一致（深链零破坏），且 url 唯一。
 */
import { describe, it, expect } from 'vitest'
import { MENU_GROUPS, ASSET_ROUTES, formatAssetValue } from './mine-menu'

/** 重构前平铺 22 项菜单的路由（逐字对照，防深链破坏） */
const LEGACY_URLS = [
  '/package_errand/pages/errand-list/index', // 跑腿大厅
  '/package_trade/pages/secondhand/index', // 二手交易
  '/package_trade/pages/secondhand/my-center', // 交易中心
  '/package_trade/pages/party-list/index', // 组局
  '/package_ai/pages/ai-chat/index', // AI助手
  '/package_schedule/pages/schedule/index', // 课程表
  '/package_rating/pages/category-list/index', // 评分系统
  '/package_cross/pages/square/index', // 跨校广场
  '/package_misc/pages/reward/index', // 悬赏大厅
  '/package_misc/pages/hot-posts/index', // 热帖榜
  '/package_misc/pages/plate-list/index', // 板块广场
  '/package_misc/pages/clock-in/index', // 打卡活动
  '/package_misc/pages/exchange-center/index', // 积分兑换
  '/package_misc/pages/activity-list/index', // 活动中心
  '/pages/my-posts/index', // 我的发布
  '/pages/my-follow/index', // 我的关注
  '/pages/my-fans/index', // 我的粉丝
  '/package_misc/pages/verify/index', // 校友认证
  '/package_misc/pages/recharge/index', // 增值服务
  '/package_misc/pages/change-school/index', // 切换学校
  '/pages/settings/index', // 设置
  '/package_misc/pages/about/index', // 关于我们
]

/** P1-5/P1-8/P2-3/P2-7/P2-9.2 新增 */
const NEW_URLS = [
  '/package_misc/pages/task-center/index', // 每日任务
  '/package_misc/pages/collect-folders/index', // 收藏夹
  '/package_misc/pages/creator-center/index', // 创作中心
  '/package_misc/pages/invite/index', // 邀请好友
  '/package_misc/pages/address/index', // 收货地址
]

describe('MENU_GROUPS 菜单分组', () => {
  const items = MENU_GROUPS.flatMap((g) => g.items)

  it('恰好四组：内容管理/交易订单/社区互动/设置支持', () => {
    expect(MENU_GROUPS.map((g) => g.title)).toEqual(['内容管理', '交易订单', '社区互动', '设置支持'])
  })

  it('27 项菜单：旧 22 项全部保留 + 新增任务/收藏夹/创作中心/邀请/地址', () => {
    expect(items).toHaveLength(27)
  })

  it('深链零破坏：所有 url 与重构前平铺菜单逐字一致（含新增项）', () => {
    const urls = items.map((i) => i.url).sort()
    expect(urls).toEqual([...LEGACY_URLS, ...NEW_URLS].sort())
  })

  it('每项结构完整且 url 唯一、均为站内绝对路径', () => {
    for (const item of items) {
      expect(item.icon).toBeTruthy()
      expect(item.text).toBeTruthy()
      expect(item.url.startsWith('/')).toBe(true)
    }
    expect(new Set(items.map((i) => i.url)).size).toBe(items.length)
  })
})

describe('ASSET_ROUTES 资产卡跳转', () => {
  it('钱包→交易中心、积分→积分兑换、AI 资源点→增值服务充值页', () => {
    expect(ASSET_ROUTES.wallet).toBe('/package_trade/pages/secondhand/my-center')
    expect(ASSET_ROUTES.score).toBe('/package_misc/pages/exchange-center/index')
    expect(ASSET_ROUTES.ai).toBe('/package_misc/pages/recharge/index')
  })
})

describe('formatAssetValue 资产展示（失败显示 —）', () => {
  it('接口失败/未加载（null/undefined/NaN）显示 —', () => {
    expect(formatAssetValue(null)).toBe('—')
    expect(formatAssetValue(undefined)).toBe('—')
    expect(formatAssetValue(Number.NaN)).toBe('—')
  })

  it('正常数值按字符串渲染，支持自定义格式化（钱包两位小数）', () => {
    expect(formatAssetValue(88)).toBe('88')
    expect(formatAssetValue(12.5, (v) => v.toFixed(2))).toBe('12.50')
  })
})
