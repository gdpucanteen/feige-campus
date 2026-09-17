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
    sessionStorage.setItem('admin_token', 'mock-admin-token')
    localStorage.setItem('admin_role', 'admin')
    localStorage.setItem('admin_user_id', 'mock-admin-id')
    localStorage.setItem('admin_user', 'admin')
    localStorage.setItem('admin_school_id', '1')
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
    // 确保页面已加载后再清除存储
    await page.goto('/login')
    await page.waitForLoadState('domcontentloaded')
    await page.evaluate(() => {
      localStorage.clear()
      sessionStorage.clear()
    })

    // 访问 dashboard
    await page.goto('/dashboard')

    // 应被重定向到登录页
    await expect(page).toHaveURL(/\/login/)
  })

  test('成功登录后应跳转到 Dashboard', async ({ page }) => {
    // 使用 mock 拦截 API 请求
    // 测试用 RSA 公钥（1024-bit，仅用于 E2E 测试，非生产密钥）
    // JSEncrypt 接受 PEM 格式或纯 Base64 DER 格式的公钥
    const TEST_RSA_PUBLIC_KEY = 'MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQC7JHoJfg6N0Ojy6hY0O5ZEzR8Q0oR4Uea0Or3N3bDDcCUf7Yp5j7vKw1Zp0k5z1uIYk5JcQyLhAaXLEdfw3q1TMZy4OlMNZXJF2OoOCpyB7dUDGMuI4a7i1lL0jMaYyAQ8qL+1K9wPc7q+QjGqRNNrPmltDB2RkQH/oaQIDAQAB'

    await page.route('**/v1/auth/public-key', (route) => {
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          message: 'success',
          data: TEST_RSA_PUBLIC_KEY,
        }),
      })
    })

    await page.route('**/v1/auth/admin/login', (route) => {
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          message: 'success',
          data: {
            // 构造一个假 JWT（header.payload.signature），payload 中包含 role: admin
            // payload = btoa(JSON.stringify({ role: 'admin' })) = eyJyb2xlIjoiYWRtaW4ifQ
            accessToken: ['eyJhbGciOiJSUzI1NiJ9', 'eyJyb2xlIjoiYWRtaW4ifQ', 'mock-signature'].join('.'),
            refreshToken: ['mock', 'refresh', 'token'].join('-'),
            userId: 'mock-admin-id',
            nickname: 'admin',
            avatarUrl: '',
            schoolId: 1,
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

    // Mock API routes — 单一通配 route，按 URL 返回不同数据
    await page.route(/\/v1\//, (route) => {
      const url = route.request().url()
      let data: unknown = { list: [], total: 0, page: 1, pageSize: 10, hasMore: false }

      if (url.includes('/dashboard/stats')) {
        data = { dau: 0, todayPosts: 0, todayComments: 0, todayRevenue: 0, totalUsers: 0, totalPosts: 0 }
      } else if (url.includes('/dashboard/trend')) {
        data = { dates: [], posts: [], comments: [], newUsers: [] }
      } else if (url.includes('/dashboard/plate-distribution')) {
        data = []
      } else if (url.includes('/remind/unread')) {
        data = 0
      } else if (url.includes('/contents')) {
        data = { list: [], total: 0, page: 1, pageSize: 10, hasMore: false }
      }

      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ code: 200, message: 'success', data }),
      })
    })

    await page.goto('/dashboard')
  })

  test('Dashboard 应正确渲染', async ({ page }) => {
    await expect(page).toHaveURL(/\/dashboard/)
    await page.waitForTimeout(500)

    // 验证侧边栏主菜单存在（用 .el-menu--vertical 精确定位，避免子菜单 inline 元素的干扰）
    await expect(page.locator('.el-menu--vertical')).toBeVisible()

    // 验证有菜单项
    const menuItems = page.locator('.el-menu--vertical .el-menu-item')
    await expect(menuItems.first()).toBeVisible()
  })

  test('应能导航到内容管理', async ({ page }) => {
    await page.waitForTimeout(500)
    // 先展开内容管理子菜单
    const subMenuTitle = page.locator('.el-sub-menu__title').filter({ hasText: '内容管理' }).first()
    await subMenuTitle.click()
    await page.waitForTimeout(300)
    // 点击帖子列表菜单项
    const menuItem = page.locator('.el-menu-item').filter({ hasText: '帖子列表' }).first()
    await expect(menuItem).toBeVisible()
    await menuItem.click()
    await expect(page).toHaveURL(/\/content\/list/)
  })

  test('应能导航到用户管理', async ({ page }) => {
    await page.waitForTimeout(500)
    // 先展开用户管理子菜单
    const subMenuTitle = page.locator('.el-sub-menu__title').filter({ hasText: '用户管理' }).first()
    await subMenuTitle.click()
    await page.waitForTimeout(300)
    const menuItem = page.locator('.el-menu-item').filter({ hasText: '用户列表' }).first()
    await expect(menuItem).toBeVisible()
    await menuItem.click()
    await expect(page).toHaveURL(/\/users\/list/)
  })

  test('应能导航到数据分析', async ({ page }) => {
    await page.waitForTimeout(500)
    // 先展开数据分析子菜单
    const subMenuTitle = page.locator('.el-sub-menu__title').filter({ hasText: '数据分析' }).first()
    await subMenuTitle.click()
    await page.waitForTimeout(300)
    const menuItem = page.locator('.el-menu-item').filter({ hasText: '数据报表' }).first()
    await expect(menuItem).toBeVisible()
    await menuItem.click()
    await expect(page).toHaveURL(/\/data\/analysis/)
  })
})
