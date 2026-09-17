import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 测试: 内容审核流程
 *
 * 覆盖场景:
 * 1. 审核列表渲染
 * 2. 空数据状态
 * 3. 审核通过操作
 * 4. 审核驳回操作
 * 5. 确认框交互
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

async function mockContentReviewApi(page: Page, records: unknown[] = []) {
  // 单一通配 route，按 URL 返回不同数据（避免多 route 注册顺序问题）
  await page.route(/\/v1\//, (route) => {
    const url = route.request().url()
    let data: unknown = { list: [], total: 0, page: 1, pageSize: 10, hasMore: false }

    if (url.includes('/contents/') && url.includes('/state')) {
      // 内容状态更新 API — /v1/admin/contents/{id}/state
      data = true
    } else if (url.includes('/contents')) {
      // 内容列表 API — /v1/admin/contents?page=1&pageSize=20&state=3
      data = {
        list: records,
        total: records.length,
        page: 1,
        pageSize: 20,
        hasMore: false,
      }
    } else if (url.includes('/dashboard/stats')) {
      data = { dau: 0, todayPosts: 0, todayComments: 0, todayRevenue: 0, totalUsers: 0, totalPosts: 0 }
    } else if (url.includes('/dashboard/trend')) {
      data = { dates: [], posts: [], comments: [], newUsers: [] }
    } else if (url.includes('/dashboard/plate-distribution')) {
      data = []
    } else if (url.includes('/remind/unread')) {
      data = 0
    }

    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ code: 200, message: 'success', data }),
    })
  })
}

const mockReviewRecords = [
  {
    contentId: '1001',
    title: '测试帖子标题1 - 待审核',
    nickName: '用户A',
    informNum: 0,
    contentState: 3,
    createTime: '2024-07-20 10:30:00',
  },
  {
    contentId: '1002',
    title: '测试帖子标题2 - 被举报',
    nickName: '用户B',
    informNum: 3,
    contentState: 3,
    createTime: '2024-07-20 11:00:00',
  },
  {
    contentId: '1003',
    title: '测试帖子标题3 - 广告内容',
    nickName: '用户C',
    informNum: 5,
    contentState: 3,
    createTime: '2024-07-20 12:00:00',
  },
]

test.describe('内容审核列表', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockContentReviewApi(page, mockReviewRecords)
    await page.goto('/content/review')
  })

  test('应显示审核列表标题', async ({ page }) => {
    await expect(page.locator('h2')).toContainText('内容审核')
  })

  test('应正确渲染审核列表数据', async ({ page }) => {
    // 等待表格加载
    await page.waitForTimeout(500)

    // 验证表格有数据行
    const rows = page.locator('.el-table__body-wrapper .el-table__row')
    await expect(rows).toHaveCount(3)

    // 验证第一条数据标题
    await expect(page.locator('.el-table__body-wrapper .el-table__row').first()).toContainText('测试帖子标题1')

    // 验证状态标签显示"待审"
    await expect(page.locator('.el-tag').filter({ hasText: '待审' }).first()).toBeVisible()
  })

  test('应显示操作按钮（通过/驳回）', async ({ page }) => {
    await page.waitForTimeout(500)

    const firstRow = page.locator('.el-table__body-wrapper .el-table__row').first()
    await expect(firstRow.locator('button:has-text("通过")')).toBeVisible()
    await expect(firstRow.locator('button:has-text("驳回")')).toBeVisible()
  })

  test('点击通过应弹出确认框', async ({ page }) => {
    await page.waitForTimeout(500)

    // 点击通过按钮
    await page.locator('.el-table__body-wrapper .el-table__row').first()
      .locator('button:has-text("通过")').click()

    // 验证确认框出现
    await expect(page.locator('.el-message-box')).toBeVisible({ timeout: 5000 })
    await expect(page.locator('.el-message-box__message')).toContainText('确定通过')
  })

  test('确认通过后应显示成功消息', async ({ page }) => {
    await page.waitForTimeout(500)

    // 点击通过
    await page.locator('.el-table__body-wrapper .el-table__row').first()
      .locator('button:has-text("通过")').click()

    // 确认
    await page.locator('.el-message-box__btns button:has-text("确定")').click()

    // 验证成功提示
    await expect(page.locator('.el-message--success')).toBeVisible({ timeout: 5000 })
  })

  test('点击驳回应弹出确认框', async ({ page }) => {
    await page.waitForTimeout(500)

    // 点击驳回按钮
    await page.locator('.el-table__body-wrapper .el-table__row').first()
      .locator('button:has-text("驳回")').click()

    // 验证确认框出现
    await expect(page.locator('.el-message-box')).toBeVisible({ timeout: 5000 })
    await expect(page.locator('.el-message-box__message')).toContainText('确定驳回')
  })

  test('确认驳回后应显示成功消息', async ({ page }) => {
    await page.waitForTimeout(500)

    // 点击驳回
    await page.locator('.el-table__body-wrapper .el-table__row').first()
      .locator('button:has-text("驳回")').click()

    // 确认
    await page.locator('.el-message-box__btns button:has-text("确定")').click()

    // 验证成功提示
    await expect(page.locator('.el-message--success')).toBeVisible({ timeout: 5000 })
  })

  test('取消确认框不应执行操作', async ({ page }) => {
    await page.waitForTimeout(500)

    const initialRowCount = await page.locator('.el-table__body-wrapper .el-table__row').count()

    // 点击通过
    await page.locator('.el-table__body-wrapper .el-table__row').first()
      .locator('button:has-text("通过")').click()

    // 取消
    await page.locator('.el-message-box__btns button:has-text("取消")').click()

    // 等待确认框关闭
    await expect(page.locator('.el-message-box')).not.toBeVisible({ timeout: 5000 })

    // 行数不变
    await expect(page.locator('.el-table__body-wrapper .el-table__row')).toHaveCount(initialRowCount)
  })
})

test.describe('内容审核空数据', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockContentReviewApi(page, [])
    await page.goto('/content/review')
  })

  test('空数据应显示空状态提示', async ({ page }) => {
    await page.waitForTimeout(500)

    // 验证空状态
    await expect(page.locator('.el-empty')).toBeVisible()
    await expect(page.locator('.el-empty__description')).toContainText('暂无待审核内容')
  })

  test('空数据不应显示操作按钮', async ({ page }) => {
    await page.waitForTimeout(500)

    // 不应有通过/驳回按钮
    await expect(page.locator('button:has-text("通过")')).toHaveCount(0)
    await expect(page.locator('button:has-text("驳回")')).toHaveCount(0)
  })
})
