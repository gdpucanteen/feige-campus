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
    localStorage.setItem('token', 'mock-admin-token')
    localStorage.setItem('role', 'admin')
    localStorage.setItem('userId', 'mock-admin-id')
  })
}

async function mockDashboardApi(page: Page) {
  await page.route('**/api/v1/admin/dashboard/stats', (route) => {
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        code: 200,
        message: 'success',
        data: {
          dau: 1234,
          todayPosts: 56,
          todayComments: 234,
          todayRevenue: 888.5,
          totalUsers: 10000,
          totalPosts: 50000,
        },
      }),
    })
  })

  await page.route('**/api/v1/admin/dashboard/trend**', (route) => {
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        code: 200,
        message: 'success',
        data: {
          dates: ['07-16', '07-17', '07-18', '07-19', '07-20', '07-21', '07-22'],
          posts: [12, 34, 56, 23, 45, 67, 56],
          comments: [89, 123, 234, 156, 178, 234, 234],
          newUsers: [5, 10, 15, 8, 12, 20, 15],
        },
      }),
    })
  })

  await page.route('**/api/v1/admin/dashboard/plate-distribution', (route) => {
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        code: 200,
        message: 'success',
        data: [
          { plateId: '1', plateName: '校园生活', count: 1200 },
          { plateId: '2', plateName: '学习交流', count: 800 },
          { plateId: '3', plateName: '二手交易', count: 500 },
        ],
      }),
    })
  })

  // 拦截其他 API
  await page.route('**/api/**', (route) => {
    if (!route.request().url().includes('dashboard')) {
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ code: 200, message: 'success', data: {} }),
      })
    } else {
      route.continue()
    }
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

    // 验证 DAU 数据
    await expect(page.locator('text=1234').first()).toBeVisible()

    // 验证今日发帖数
    await expect(page.locator('text=56').first()).toBeVisible()
  })

  test('应显示趋势图表区域', async ({ page }) => {
    await page.waitForTimeout(1000)

    // 验证趋势区域存在（ECharts canvas 或容器）
    const chartContainer = page.locator('.el-card, [class*="chart"], [class*="trend"]')
    await expect(chartContainer.first()).toBeVisible()
  })

  test('应显示板块分布区域', async ({ page }) => {
    await page.waitForTimeout(1000)

    // 验证板块分布数据
    await expect(page.locator('text=校园生活').first()).toBeVisible()
  })
})

test.describe('Dashboard 空数据状态', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)

    // 模拟空数据
    await page.route('**/api/v1/admin/dashboard/stats', (route) => {
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          message: 'success',
          data: {
            dau: 0,
            todayPosts: 0,
            todayComments: 0,
            todayRevenue: 0,
            totalUsers: 0,
            totalPosts: 0,
          },
        }),
      })
    })

    await page.route('**/api/v1/admin/dashboard/**', (route) => {
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          message: 'success',
          data: { dates: [], posts: [], comments: [], newUsers: [] },
        }),
      })
    })

    await page.route('**/api/**', (route) => {
      if (!route.request().url().includes('dashboard')) {
        route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify({ code: 200, message: 'success', data: {} }),
        })
      } else {
        route.continue()
      }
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
