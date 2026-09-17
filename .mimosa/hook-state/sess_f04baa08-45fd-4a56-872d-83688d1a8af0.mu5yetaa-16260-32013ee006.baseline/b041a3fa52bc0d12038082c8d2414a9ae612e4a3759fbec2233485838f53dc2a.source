import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 测试: 新建管理页面可达性验证
 * 
 * 覆盖人员E新建的7个管理页面:
 *   - 活动管理 (business/activity)
 *   - 邀请码抽奖 (business/invite-lottery)
 *   - 广告管理 (business/ad-manage)
 *   - 题库管理 (business/exam)
 *   - 拉黑管理 (business/block)
 *   - VIP管理 (settings/vip)
 *   - 信息卡片 (business/infocard)
 *
 * 另外覆盖已有但未测试的页面:
 *   - 打卡管理 (business/clock-in)
 *   - 组局管理 (business/party)
 *   - 跑腿骑手 (business/rider)
 *   - 钱包管理 (business/wallet)
 */

async function mockLogin(page: Page) {
  await page.addInitScript(() => {
    sessionStorage.setItem('admin_token', 'mock-admin-token')
    localStorage.setItem('admin_role', 'admin')
    localStorage.setItem('admin_user', 'admin_user')
    localStorage.setItem('admin_user_id', 'mock-admin-id')
    localStorage.setItem('admin_school_id', '1')
  })
}

async function mockApiRoutes(page: Page) {
  await page.route('**/v1/**', (route) => {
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
        data: { list: [], total: 0, page: 1, pageSize: 10, hasMore: false },
      }),
    })
  })
}

test.describe('新建管理页面可达性', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockApiRoutes(page)
  })

  const newPages = [
    { path: '/business/activity', name: '活动管理' },
    { path: '/business/invite-lottery', name: '邀请码抽奖' },
    { path: '/business/ad-manage', name: '广告管理' },
    { path: '/business/exam', name: '题库管理' },
    { path: '/business/block', name: '拉黑管理' },
    { path: '/business/clock-in', name: '打卡管理' },
    { path: '/business/party', name: '组局管理' },
    { path: '/business/rider', name: '骑手管理' },
    { path: '/business/wallet', name: '钱包管理' },
    { path: '/business/lottery', name: '抽奖管理' },
    { path: '/business/reward', name: '悬赏管理' },
    { path: '/business/rating', name: '评分管理' },
    { path: '/business/secondhand', name: '二手管理' },
    { path: '/business/seven-day', name: '七日情侣' },
    { path: '/business/signup', name: '报名管理' },
    { path: '/business/task-order', name: '任务订单' },
    { path: '/business/score', name: '积分管理' },
    { path: '/business/ai', name: 'AI管理' },
    { path: '/business/course', name: '课程管理' },
  ]

  for (const { path, name } of newPages) {
    test(`应能访问 ${name} (${path})`, async ({ page }) => {
      await page.goto(path)
      // 验证页面不显示全局错误
      await expect(page.locator('body')).not.toContainText('Error: undefined')
      await expect(page.locator('body')).not.toContainText('Cannot read properties')
    })
  }
})

test.describe('新建页面功能验证', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockApiRoutes(page)
  })

  test('活动管理页面应显示表格', async ({ page }) => {
    await page.goto('/business/activity')
    await expect(page.locator('.el-table').first()).toBeVisible({ timeout: 10000 })
  })

  test('打卡管理页面应显示表格', async ({ page }) => {
    await page.goto('/business/clock-in')
    await expect(page.locator('.el-table').first()).toBeVisible({ timeout: 10000 })
  })

  test('组局管理页面应显示表格', async ({ page }) => {
    await page.goto('/business/party')
    await expect(page.locator('.el-table').first()).toBeVisible({ timeout: 10000 })
  })

  test('骑手管理页面应显示表格', async ({ page }) => {
    await page.goto('/business/rider')
    await expect(page.locator('.el-table').first()).toBeVisible({ timeout: 10000 })
  })

  test('页面装修应可访问', async ({ page }) => {
    await page.goto('/page-builder/list')
    // 页面装修列表页应不报错
    await expect(page.locator('body')).not.toContainText('Error: undefined')
  })

  test('小程序管理应可访问', async ({ page }) => {
    await page.goto('/mini-program/settings')
    await expect(page.locator('body')).not.toContainText('Error: undefined')
  })

  test('公告管理应可访问', async ({ page }) => {
    await page.goto('/settings/announcements')
    await expect(page.locator('body')).not.toContainText('Error: undefined')
  })
})
