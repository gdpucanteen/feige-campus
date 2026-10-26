/**
 * nav-config 页面注册表（V107）单测——钉子钉在数据事实上：
 * 注册表以小程序 app.config.ts 的 pages + subPackages 为准（可选子集）；
 * 排除项（auth/school-switch/editor-preview-v3/lowcode 宿主）不在表内；
 * tab 三页走 switchTab。
 */
import { describe, expect, it } from 'vitest'
import { NAV_PAGE_REGISTRY } from './page-registry'

describe('nav-config 页面注册表（V107）', () => {
  it('注册表 path 全部落在小程序 /v2/pages* 路径形态下（pages 与 pages-trade 子包）', () => {
    for (const entry of NAV_PAGE_REGISTRY) {
      expect(entry.path.startsWith('/v2/pages'),
        `注册表条目 ${entry.path} 不是小程序页面路径形态`).toBe(true)
    }
  })

  it('排除项不出现在注册表：auth/school-switch/编辑器预览宿主不可作为底栏跳转目标', () => {
    const paths = NAV_PAGE_REGISTRY.map((entry) => entry.path)
    expect(paths.some((path) => path.includes('/auth/'))).toBe(false)
    expect(paths.some((path) => path.includes('school-switch'))).toBe(false)
    expect(paths.some((path) => path.includes('editor-preview'))).toBe(false)
  })

  it('tab 三页（feed/dm-list/profile）在表内（底栏 switchTab 目标）', () => {
    const paths = NAV_PAGE_REGISTRY.map((entry) => entry.path)
    expect(paths).toContain('/v2/pages/feed/index')
    expect(paths).toContain('/v2/pages/dm-list/index')
    expect(paths).toContain('/v2/pages/profile/index')
  })

  it('每条都有 label 与 group：选择器按 group 分组渲染不能出空串', () => {
    for (const entry of NAV_PAGE_REGISTRY) {
      expect(entry.label.length).toBeGreaterThan(0)
      expect(entry.group.length).toBeGreaterThan(0)
    }
  })
})
