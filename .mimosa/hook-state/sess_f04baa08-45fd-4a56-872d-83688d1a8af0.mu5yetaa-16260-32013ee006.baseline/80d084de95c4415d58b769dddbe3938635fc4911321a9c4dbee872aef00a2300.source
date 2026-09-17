import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 测试: Dashboard 数据展示
 * 
 * 覆盖场景:
 * 1. Dashboard 统计卡片渲染
 * 2. 趋势图表渲染
 * 3. 板块分布渲染
 * 4. 数据加载状态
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

async function mockDashboardApi(page: Page) {
  // 单一通配 route，按 URL 返回不同数据（避免多 route 注册顺序问题）
  await page.route(/\/v1\//, (route) => {
    const url = route.request().url()
    let data: unknown = { list: [], total: 0, page: 1, pageSize: 10, hasMore: false }

    if (url.includes('/dashboard/stats')) {
      data = {
        dau: 1234,
        todayPosts: 56,
        todayComments: 234,
        todayRevenue: 888.5,
        totalUsers: 10000,
        totalPosts: 50000,
      }
    } else if (url.includes('/dashboard/trend')) {
      data = {
        dates: ['07-16', '07-17', '07-18', '07-19', '07-20', '07-21', '07-22'],
        posts: [12, 34, 56, 23, 45, 67, 56],
        comments: [89, 123, 234, 156, 178, 234, 234],
        newUsers: [5, 10, 15, 8, 12, 20, 15],
      }
    } else if (url.includes('/dashboard/plate-distribution')) {
      data = [
        { plateId: '1', plateName: '校园生活', count: 1200 },
        { plateId: '2', plateName: '学习交流', count: 800 },
        { plateId: '3', plateName: '二手交易', count: 500 },
      ]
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
}

test.describe('Dashboard 数据展示', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockDashboardApi(page)
    await page.goto('/dashboard')
  })

  test('应显示统计卡片', async ({ page }) => {
    // 等待页面加载
    await page.waitForTimeout(1000)

    // 验证统计卡片区域存在
    const statCards = page.locator('.stat-card')
    await expect(statCards.first()).toBeVisible({ timeout: 10_000 })

    // 验证 DAU 数据在卡片中显示
    await expect(statCards.first()).toContainText('1234')
  })

  test('应显示趋势图表区域', async ({ page }) => {
    await page.waitForTimeout(1000)

    // 验证趋势区域存在（ECharts canvas 或容器）
    const chartContainer = page.locator('.el-card, [class*="chart"], [class*="trend"]')
    await expect(chartContainer.first()).toBeVisible()
  })

  test('应显示板块分布区域', async ({ page }) => {
    await page.waitForTimeout(1000)

    // 验证板块分布 el-card 存在（饼图通过 ECharts canvas 渲染，文本不在 DOM 中）
    const cards = page.locator('.el-card')
    await expect(cards.first()).toBeVisible({ timeout: 10_000 })
    // 验证板块分布区域 header 存在
    await expect(page.locator('.el-card').filter({ hasText: '板块分布' })).toBeVisible()
  })
})

test.describe('Dashboard 空数据状态', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)

    // 单一通配 route，返回空数据
    await page.route(/\/v1\//, (route) => {
      const url = route.request().url()
      let data: unknown = {}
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

  test('空数据应显示零值不崩溃', async ({ page }) => {
    await page.waitForTimeout(1000)
    // 页面应正常渲染，不崩溃
    await expect(page.locator('body')).toBeVisible()
    await expect(page.locator('text=0').first()).toBeVisible()
  })
})
