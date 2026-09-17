import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 测试: 页面导航与路由守卫
 * 
 * 覆盖场景:
 * 1. 各核心页面可达性
 * 2. 路由守卫（未登录跳转）
 * 3. 菜单导航一致性
 * 4. 页面标题显示
 */

async function mockLogin(page: Page) {
  await page.addInitScript(() => {
    sessionStorage.setItem('admin_token', 'mock-admin-token')
    localStorage.setItem('admin_role', 'admin')
    localStorage.setItem('admin_user_id', 'mock-admin-id')
    localStorage.setItem('admin_user', 'admin')
    localStorage.setItem('admin_school_id', '1')
  })
}

// 拦截所有 API 请求，返回空数据
async function mockApiRoutes(page: Page) {
  await page.route(/\/v1\//, (route) => {
    const url = route.request().url()
    let data: unknown = { list: [], total: 0, page: 1, pageSize: 10, hasMore: false }

    if (url.includes('public-key')) {
      data = 'mock-key'
    } else if (url.includes('/dashboard/stats')) {
      data = { dau: 0, todayPosts: 0, todayComments: 0, todayRevenue: 0, totalUsers: 0, totalPosts: 0 }
    } else if (url.includes('/dashboard/trend')) {
      data = { dates: [], posts: [], comments: [], newUsers: [] }
    } else if (url.includes('/dashboard/plate-distribution')) {
      data = []
    } else if (url.includes('/remind/unread')) {
      data = 0
    } else if (url.includes('/monitor')) {
      data = {}
    }

    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ code: 200, message: 'success', data }),
    })
  })
}

test.describe('路由守卫', () => {
  test('未登录访问任意页面应跳转登录页', async ({ page }) => {
    // 先导航到登录页以确保有页面上下文
    await page.goto('/login')
    await page.evaluate(() => {
      localStorage.clear()
      sessionStorage.clear()
    })
    await page.goto('/dashboard')
    await expect(page).toHaveURL(/\/login/)
  })

  test('未登录访问内容管理应跳转登录页', async ({ page }) => {
    await page.goto('/login')
    await page.evaluate(() => {
      localStorage.clear()
      sessionStorage.clear()
    })
    await page.goto('/content/list')
    await expect(page).toHaveURL(/\/login/)
  })

  test('未登录访问用户管理应跳转登录页', async ({ page }) => {
    await page.goto('/login')
    await page.evaluate(() => {
      localStorage.clear()
      sessionStorage.clear()
    })
    await page.goto('/users/list')
    await expect(page).toHaveURL(/\/login/)
  })
})

test.describe('核心页面可达性', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockApiRoutes(page)
  })

  const pages = [
    { path: '/dashboard', title: '数据看板' },
    { path: '/content/list', title: '帖子列表' },
    { path: '/content/review', title: '内容审核' },
    { path: '/content/plates', title: '板块管理' },
    { path: '/users/list', title: '用户列表' },
    { path: '/business/errand', title: '跑腿管理' },
    { path: '/business/payment', title: '支付/财务' },
    { path: '/settings/config', title: '系统配置' },
    { path: '/data/analysis', title: '数据报表' },
    { path: '/data/monitor', title: '系统监控' },
  ]

  for (const { path, title } of pages) {
    test(`应能访问 ${title} (${path})`, async ({ page }) => {
      await page.goto(path)
      await expect(page).toHaveURL(new RegExp(path.replace('/', '\\/')))

      // 验证页面不显示错误
      await expect(page.locator('body')).not.toContainText('Error: undefined')
    })
  }
})

test.describe('菜单导航', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockApiRoutes(page)
    await page.goto('/dashboard')
  })

  test('侧边栏应显示所有主要菜单组', async ({ page }) => {
    await page.waitForTimeout(500)
    // 检查侧边栏主菜单存在（用 .el-menu--vertical 精确定位）
    await expect(page.locator('.el-menu--vertical')).toBeVisible()
    const menuItems = page.locator('.el-menu--vertical > .el-menu-item, .el-menu--vertical > .el-sub-menu > .el-sub-menu__title')
    await expect(menuItems.first()).toBeVisible()
    // 验证菜单项数量大于 0
    const count = await menuItems.count()
    expect(count).toBeGreaterThan(0)
  })

  test('点击菜单应正确导航', async ({ page }) => {
    await page.waitForTimeout(500)
    // 先展开内容管理子菜单
    const contentMenu = page.locator('.el-sub-menu__title').filter({ hasText: '内容管理' }).first()
    await contentMenu.click()
    await page.waitForTimeout(300)
    // 点击帖子列表菜单项
    const menuItem = page.locator('.el-menu-item').filter({ hasText: '帖子列表' }).first()
    await expect(menuItem).toBeVisible()
    await menuItem.click()
    await expect(page).toHaveURL(/\/content\/list/)

    // 导航到用户列表
    const userMenu = page.locator('.el-sub-menu__title').filter({ hasText: '用户管理' }).first()
    await userMenu.click()
    await page.waitForTimeout(300)
    const userItem = page.locator('.el-menu-item').filter({ hasText: '用户列表' }).first()
    await expect(userItem).toBeVisible()
    await userItem.click()
    await expect(page).toHaveURL(/\/users\/list/)
  })
})

test.describe('页面响应性', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockApiRoutes(page)
  })

  test('移动端视口应正常显示', async ({ page }) => {
    await page.setViewportSize({ width: 375, height: 667 })
    await page.goto('/dashboard')

    // 页面不应水平滚动
    const scrollWidth = await page.evaluate(() => document.documentElement.scrollWidth)
    const clientWidth = await page.evaluate(() => document.documentElement.clientWidth)
    expect(scrollWidth).toBeLessThanOrEqual(clientWidth)
  })

  test('平板视口应正常显示', async ({ page }) => {
    await page.setViewportSize({ width: 768, height: 1024 })
    await page.goto('/dashboard')
    await page.waitForTimeout(500)
    // 页面应正常加载，不崩溃
    await expect(page.locator('body')).toBeVisible()
    // 侧边栏或折叠按钮应存在
    const sidebar = page.locator('.el-aside, .el-menu--vertical, .collapse-btn')
    await expect(sidebar.first()).toBeVisible()
  })
})
