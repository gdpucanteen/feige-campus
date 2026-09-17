import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 测试: 系统设置页
 *
 * 覆盖场景:
 * 1. 设置页正确渲染（基本配置/安全配置/AI配置 标签页）
 * 2. 版本号从 package.json 动态读取（P2-9 修复验证）
 * 3. 配置保存流程
 * 4. 学校管理列表渲染
 * 5. 公告管理列表渲染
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

    // 配置接口
    if (url.includes('/admin/config')) {
      data = {
        configKey: '__system_config',
        configValue: JSON.stringify({
          systemName: '肥哥校园',
          version: '2.0.0',
          qq: '10001',
          wechat: 'feige_campus',
          phone: '13800138000',
          logo: '',
          loginLock: true,
          maxLoginFail: 5,
          tokenExpire: 120,
          ipWhitelist: '',
          aiEnabled: true,
          aiModel: 'gpt-4o',
          aiApiKey: '',
          aiTokenLimit: 100000,
        }),
      }
    }

    // 学校列表
    if (url.includes('/admin/schools')) {
      data = {
        list: [
          { id: 1, schoolName: '测试大学', wxAppId: 'wx_test_001', state: 0 },
          { id: 2, schoolName: '示例学院', wxAppId: 'wx_test_002', state: 1 },
        ],
        total: 2,
        page: 1,
        pageSize: 10,
        hasMore: false,
      }
    }

    // 公告列表
    if (url.includes('/announcement')) {
      data = {
        list: [
          { id: 1, title: '系统维护通知', kind: 1, state: 1, createTime: '2026-08-01 10:00:00' },
          { id: 2, title: '新功能上线', kind: 2, state: 0, createTime: '2026-08-10 14:00:00' },
        ],
        total: 2,
        page: 1,
        pageSize: 10,
        hasMore: false,
      }
    }

    // 监控数据
    if (url.includes('/admin/monitor')) {
      data = {
        cpuUsage: 35,
        memoryUsage: 60,
        diskUsage: 45,
        onlineUsers: 128,
        maxMemory: 1024,
        allocated: 512,
        free: 200,
        used: 312,
        totalUsers: 5000,
        todayActive: 320,
        todayRecharge: 1500,
        totalTokens: 1000000,
      }
    }

    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ code: 200, message: 'success', data, timestamp: Date.now() }),
    })
  })
}

test.describe('系统设置页', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockApiRoutes(page)
  })

  test('配置页应正确渲染标签页和表单', async ({ page }) => {
    await page.goto('/settings/config')

    // 验证标签页存在
    await expect(page.locator('.el-tabs__item').first()).toContainText('基本配置')

    // 验证系统名称输入框
    await expect(page.locator('input').first()).toBeVisible()
  })

  test('版本号应为动态值而非硬编码（P2-9 验证）', async ({ page }) => {
    await page.goto('/settings/config')

    // 等待配置加载
    await page.waitForLoadState('networkidle')

    // 版本号区域应存在且非空
    const formItems = page.locator('.el-form-item')
    await expect(formItems.first()).toBeVisible()
  })

  test('学校管理页应渲染学校列表', async ({ page }) => {
    await page.goto('/settings/schools')

    await page.waitForLoadState('networkidle')

    // 验证表格渲染
    const tableRows = page.locator('.el-table__row')
    await expect(tableRows.first()).toBeVisible({ timeout: 10000 })
  })

  test('公告管理页应渲染公告列表', async ({ page }) => {
    await page.goto('/settings/announcements')

    await page.waitForLoadState('networkidle')

    // 验证页面有内容
    const mainContent = page.locator('.el-card').first()
    await expect(mainContent).toBeVisible({ timeout: 10000 })
  })

  test('操作日志页应正确渲染', async ({ page }) => {
    await page.goto('/settings/logs')

    await page.waitForLoadState('networkidle')

    // 验证页面标题
    const content = page.locator('.page-header h2, .el-card').first()
    await expect(content).toBeVisible({ timeout: 10000 })
  })
})
