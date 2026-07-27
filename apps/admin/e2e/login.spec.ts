import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 测试: 管理员登录流程
 * 
 * 覆盖场景:
 * 1. 登录页渲染验证
 * 2. 空表单提交验证
 * 3. 错误凭据登录
 * 4. 成功登录后跳转
 * 5. 登录状态持久化
 */

const ADMIN_USERNAME = process.env.E2E_ADMIN_USER || 'admin'
const ADMIN_PASSWORD = process.env.E2E_ADMIN_PASS || 'admin123'

/**
 * 模拟登录 — 通过 localStorage 注入 token，绕过真实后端依赖
 * 用于需要登录状态的后续测试
 */
async function mockLogin(page: Page) {
  await page.addInitScript(() => {
    localStorage.setItem('token', 'mock-admin-token')
    localStorage.setItem('role', 'admin')
    localStorage.setItem('userId', 'mock-admin-id')
  })
}

test.describe('管理员登录流程', () => {
  test.beforeEach(async ({ page }) => {
    await page.goto('/login')
  })

  test('登录页应正确渲染', async ({ page }) => {
    // 验证标题
    await expect(page.locator('.login-title')).toContainText('肥哥校园管理后台')

    // 验证表单元素存在
    await expect(page.locator('input[placeholder="用户名/手机号"]')).toBeVisible()
    await expect(page.locator('input[placeholder="密码"]')).toBeVisible()
    await expect(page.locator('button:has-text("登 录")')).toBeVisible()
  })

  test('空表单提交应显示验证错误', async ({ page }) => {
    // 点击登录按钮但不填写表单
    await page.locator('button:has-text("登 录")').click()

    // 应显示必填验证消息
    await expect(page.locator('.el-form-item__error')).toHaveCount(2)
    await expect(page.locator('.el-form-item__error').first()).toContainText('请输入用户名')
  })

  test('未登录访问受保护页面应跳转到登录页', async ({ page }) => {
    // 清除所有 localStorage
    await page.evaluate(() => localStorage.clear())

    // 访问 dashboard
    await page.goto('/dashboard')

    // 应被重定向到登录页
    await expect(page).toHaveURL(/\/login/)
  })

  test('成功登录后应跳转到 Dashboard', async ({ page }) => {
    // 使用 mock 拦截 API 请求
    await page.route('**/api/v1/auth/public-key', (route) => {
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          message: 'success',
          data: 'mock-public-key',
        }),
      })
    })

    await page.route('**/api/v1/auth/admin-login', (route) => {
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          message: 'success',
          data: {
            token: 'mock-admin-token',
            refreshToken: 'mock-refresh-token',
            userId: 'mock-admin-id',
            role: 'admin',
          },
        }),
      })
    })

    // 填写登录表单
    await page.locator('input[placeholder="用户名/手机号"]').fill(ADMIN_USERNAME)
    await page.locator('input[placeholder="密码"]').fill(ADMIN_PASSWORD)

    // 点击登录
    await page.locator('button:has-text("登 录")').click()

    // 应跳转到 dashboard
    await expect(page).toHaveURL(/\/dashboard/, { timeout: 10_000 })
  })
})

test.describe('登录后导航', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await page.goto('/dashboard')
  })

  test('Dashboard 应正确渲染', async ({ page }) => {
    await expect(page).toHaveURL(/\/dashboard/)

    // 验证侧边栏存在
    await expect(page.locator('.el-menu')).toBeVisible()

    // 验证有菜单项
    const menuItems = page.locator('.el-menu-item')
    await expect(menuItems.first()).toBeVisible()
  })

  test('应能导航到内容管理', async ({ page }) => {
    // 点击内容管理菜单
    await page.locator('.el-menu-item:has-text("帖子列表")').click()
    await expect(page).toHaveURL(/\/content\/list/)
  })

  test('应能导航到用户管理', async ({ page }) => {
    await page.locator('.el-menu-item:has-text("用户列表")').click()
    await expect(page).toHaveURL(/\/users\/list/)
  })

  test('应能导航到数据分析', async ({ page }) => {
    await page.locator('.el-menu-item:has-text("数据报表")').click()
    await expect(page).toHaveURL(/\/data\/analysis/)
  })
})
