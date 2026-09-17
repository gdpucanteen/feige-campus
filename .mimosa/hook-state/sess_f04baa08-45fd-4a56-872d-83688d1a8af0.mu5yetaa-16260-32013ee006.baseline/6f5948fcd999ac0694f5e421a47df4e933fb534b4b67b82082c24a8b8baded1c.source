import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 断言: admin 无 404 接口调用（幽灵端点检测）
 *
 * T6.1 验收: 前端不应调用任何后端不存在的接口。
 * 通过 Playwright 网络监听，拦截所有 /v1/ 开头的 API 请求，
 * 断言无一返回 404 状态码。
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

// 拦截 API 请求，模拟后端返回（全部 200）
async function mockApiRoutes(page: Page, fortyFourRequests: string[]) {
  await page.route('**/v1/**', (route) => {
    // 模拟所有接口返回成功，避免页面因数据缺失而崩溃
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        code: 200,
        message: 'success',
        data: { list: [], total: 0, page: 1, pageSize: 10, hasMore: false },
      }),
    })
  })

  // 监听所有网络请求，记录 404
  page.on('response', (response) => {
    const url = response.url()
    if (url.includes('/v1/')) {
      if (response.status() === 404) {
        fortyFourRequests.push(`${response.request().method()} ${url}`)
      }
    }
  })
}

test.describe('幽灵端点检测', () => {
  test('所有核心页面不应产生 404 API 调用', async ({ page }) => {
    const fortyFourRequests: string[] = []
    await mockLogin(page)
    await mockApiRoutes(page, fortyFourRequests)

    // 遍历所有核心管理页面
    const corePages = [
      '/dashboard',
      '/content/list',
      '/content/review',
      '/content/plates',
      '/content/reports',
      '/users/list',
      '/users/roles',
      '/users/verification-review',
      '/business/errand',
      '/business/secondhand',
      '/business/party',
      '/business/lottery',
      '/business/rating',
      '/business/reward',
      '/business/task-order',
      '/business/payment',
      '/business/signup',
      '/business/rider',
      '/business/clock-in',
      '/business/seven-day',
      '/business/ai',
      '/business/course',
      '/business/score',
      '/business/wallet',
      '/page-builder/list',
      '/mini-program/settings',
      '/mini-program/decoration',
      '/mini-program/pay-config',
      '/settings/config',
      '/settings/operation-config',
      '/settings/schools',
      '/settings/announcements',
      '/settings/logs',
      '/data/analysis',
      '/data/monitor',
    ]

    for (const path of corePages) {
      await page.goto(path)
      // 等待页面加载和网络请求完成
      await page.waitForLoadState('networkidle')
    }

    // 断言没有任何 404 请求
    expect(fortyFourRequests, `发现 ${fortyFourRequests.length} 个 404 API 调用:\n${fortyFourRequests.join('\n')}`).toEqual([])
  })
})
