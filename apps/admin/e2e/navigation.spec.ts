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
    localStorage.setItem('token', 'mock-admin-token')
    localStorage.setItem('role', 'admin')
    localStorage.setItem('userId', 'mock-admin-id')
  })
}

// 拦截所有 API 请求，返回空数据
async function mockApiRoutes(page: Page) {
  await page.route('**/api/**', (route) => {
    const url = route.request().url()

    if (url.includes('public-key')) {
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ code: 200, message: 'success', data: 'mock-key' }),
      })
      return
    }

    // 默认返回空列表
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        code: 200,
        message: 'success',
        data: { records: [], total: 0, current: 1, size: 10 },
      }),
    })
  })
}

test.describe('路由守卫', () => {
  test('未登录访问任意页面应跳转登录页', async ({ page }) => {
    await page.evaluate(() => localStorage.clear())
    await page.goto('/dashboard')
    await expect(page).toHaveURL(/\/login/)
  })

  test('未登录访问内容管理应跳转登录页', async ({ page }) => {
    await page.evaluate(() => localStorage.clear())
    await page.goto('/content/list')
    await expect(page).toHaveURL(/\/login/)
  })

  test('未登录访问用户管理应跳转登录页', async ({ page }) => {
    await page.evaluate(() => localStorage.clear())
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
    const menuTexts = ['内容管理', '用户管理', '业务管理', '数据分析']
    for (const text of menuTexts) {
      await expect(page.locator(`text=${text}`).first()).toBeVisible()
    }
  })

  test('点击菜单应正确导航', async ({ page }) => {
    // 展开内容管理
    await page.locator('text=帖子列表').click()
    await expect(page).toHaveURL(/\/content\/list/)

    // 导航到用户列表
    await page.locator('text=用户列表').click()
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
    await expect(page.locator('.el-menu')).toBeVisible()
  })
})
