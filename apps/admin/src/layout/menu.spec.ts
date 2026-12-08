/**
 * 菜单 ↔ 路由一致性门禁。
 *
 * menu.ts 是侧边栏的唯一事实源，路由表是可跳转目标的唯一事实源；两者一旦漂移，
 * 管理员就会点进空白页，或者新页面永远没有入口。这里用真实路由表（非 mock）
 * 把两件事钉死：菜单不指向不存在的路由；非 hidden 业务路由必须有菜单入口。
 */
import { describe, expect, it } from 'vitest'
import { routes } from '@/router'
import { MENU_GROUPS, MENU_ROOT_ITEMS, allMenuLeaves, groupKeyOf } from './menu'

const v2 = routes.find(r => r.path === '/v2')
if (!v2?.children) throw new Error('路由表必须包含 /v2 及其 children')

/** 全部可跳转路径：/v2 子路由 + 顶层路由（/v2/session 是独立全屏登录页，不在 /v2 children 里）。 */
const allRoutePaths = new Set([
  ...routes.map(r => r.path),
  ...v2.children.map(child => `/v2/${child.path}`),
])

describe('layout/menu 与路由表的一致性', () => {
  it('每条菜单路径都必须落在真实路由上', () => {
    const missing = allMenuLeaves().filter(leaf => !allRoutePaths.has(leaf.path))
    expect(missing.map(leaf => leaf.path), '菜单指向了不存在的路由').toEqual([])
  })

  it('每个分组至少一个子项，且子项路径互不重复', () => {
    expect(MENU_GROUPS.length).toBeGreaterThanOrEqual(5)
    const seen = new Set<string>()
    for (const group of MENU_GROUPS) {
      expect(group.children.length, `分组 ${group.key} 不能为空`).toBeGreaterThan(0)
      for (const leaf of group.children) {
        expect(seen.has(leaf.path), `菜单路径重复：${leaf.path}`).toBe(false)
        seen.add(leaf.path)
      }
    }
  })

  it('非 hidden 业务路由必须有菜单入口（防"加了页面忘了挂菜单"）', () => {
    const menuPaths = new Set(allMenuLeaves().map(leaf => leaf.path))
    const orphans = v2.children.filter(child => !child.meta?.hidden && !menuPaths.has(`/v2/${child.path}`))
    expect(orphans.map(child => child.path), '这些路由在侧边栏没有任何入口').toEqual([])
  })

  it('运营概况必须是第一个菜单入口（登录落地页）', () => {
    expect(MENU_ROOT_ITEMS[0]?.path).toBe('/v2/overview')
    expect(v2.redirect).toBe('/v2/overview')
  })

  it('跑腿履约设置与二手重量价目入口分别由各自配置权限守护', () => {
    const leaves = allMenuLeaves()
    expect(leaves.find((leaf) => leaf.path === '/v2/errand-settings')?.permission).toBe('errand.settings')
    expect(leaves.find((leaf) => leaf.path === '/v2/secondhand-settings')?.permission).toBe('secondhand.settings')
  })

  it('groupKeyOf 返回路径所属分组，组外路径返回 undefined', () => {
    expect(groupKeyOf('/v2/contents')).toBe('forum')
    expect(groupKeyOf('/v2/settings/payment')).toBe('settings')
    expect(groupKeyOf('/v2/overview')).toBeUndefined()
    expect(groupKeyOf('/v2/not-a-route')).toBeUndefined()
  })
})
