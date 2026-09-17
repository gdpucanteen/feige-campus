import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 测试: 国际化（i18n）切换
 *
 * 覆盖场景:
 * 1. 默认中文渲染
 * 2. 切换到英文后 Dashboard 标题翻译
 * 3. 切换语言后页面无中文残留（P2-8 验证）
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

async function mockApiRoutes(page: Page) {
  await page.route(/\/v1\//, (route) => {
    const url = route.request().url()
    let data: unknown = { list: [], total: 0, page: 1, pageSize: 10, hasMore: false }

    if (url.includes('/dashboard/stats')) {
      data = { dau: 100, todayPosts: 50, todayComments: 30, todayRevenue: '1280.00' }
    }
    if (url.includes('/dashboard/trend')) {
      data = { dates: ['08-10', '08-11', '08-12', '08-13', '08-14', '08-15', '08-16'], posts: [10, 20, 15, 25, 30, 22, 18], comments: [5, 10, 8, 12, 15, 10, 7], newUsers: [2, 3, 1, 4, 5, 3, 2] }
    }
    if (url.includes('/plate') && url.includes('distribution')) {
      data = [{ plateId: '1', plateName: '校园生活', count: 50 }, { plateId: '2', plateName: '二手交易', count: 30 }]
    }
    if (url.includes('/content') && !url.includes('review')) {
      data = { list: [{ id: 1, title: '测试帖子', plateName: '校园生活', nickName: '张三', upNum: 10, commentNum: 5, contentState: 0, createTime: '2026-08-16 10:00:00' }], total: 1, page: 1, pageSize: 5, hasMore: false }
    }

    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ code: 200, message: 'success', data, timestamp: Date.now() }),
    })
  })
}

test.describe('国际化切换', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockApiRoutes(page)
  })

  test('默认中文应显示中文标题', async ({ page }) => {
    await page.goto('/dashboard')
    await page.waitForLoadState('networkidle')

    // Dashboard 标题应显示中文
    const heading = page.locator('h2').first()
    await expect(heading).toContainText('数据看板', { timeout: 10000 })
  })

  test('切换到英文后 Dashboard 标题应翻译', async ({ page }) => {
    // 设置语言为英文
    await page.addInitScript(() => {
      localStorage.setItem('lang', 'en-US')
    })

    await page.goto('/dashboard')
    await page.waitForLoadState('networkidle')

    // Dashboard 标题应显示英文
    const heading = page.locator('h2').first()
    await expect(heading).toContainText('Dashboard', { timeout: 10000 })
  })

  test('英文模式下 Dashboard 图表 legend 不应有中文残留', async ({ page }) => {
    await page.addInitScript(() => {
      localStorage.setItem('lang', 'en-US')
    })

    await page.goto('/dashboard')
    await page.waitForLoadState('networkidle')

    // 等待图表渲染
    await page.waitForTimeout(2000)

    // 页面不应出现 "数据加载失败" 这类未翻译的中文 key
    const bodyText = await page.locator('body').textContent()
    expect(bodyText).not.toContain('数据加载失败')
    expect(bodyText).not.toContain('日活用户')
    expect(bodyText).not.toContain('今日发帖')
  })
})
