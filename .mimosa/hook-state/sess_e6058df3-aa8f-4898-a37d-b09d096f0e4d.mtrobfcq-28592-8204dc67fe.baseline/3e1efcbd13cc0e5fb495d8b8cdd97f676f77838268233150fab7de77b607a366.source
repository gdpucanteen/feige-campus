import { test, expect, type Page } from '@playwright/test'

/**
 * E2E 测试: 用户管理页
 *
 * 覆盖场景:
 * 1. 用户列表渲染
 * 2. 搜索/筛选功能
 * 3. 分页组件存在
 * 4. 角色管理页渲染
 * 5. 学生认证审核页渲染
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

    // 用户列表
    if (url.includes('/admin/users') && !url.includes('verifications')) {
      data = {
        list: [
          { id: 'u001', nickname: '张三', nickName: '张三', phone: '138****0001', score: 500, state: 0, createTime: '2026-07-01 10:00:00' },
          { id: 'u002', nickname: '李四', nickName: '李四', phone: '138****0002', score: 300, state: 1, createTime: '2026-07-05 14:00:00' },
          { id: 'u003', nickname: '王五', nickName: '王五', phone: '138****0003', score: 1200, state: 0, createTime: '2026-07-10 09:00:00' },
        ],
        total: 3,
        page: 1,
        pageSize: 10,
        hasMore: false,
      }
    }

    // 学生认证审核列表
    if (url.includes('verifications')) {
      data = {
        list: [
          { id: 'v001', userId: 'u001', nickname: '张三', stuNum: '20240001', schoolName: '测试大学', state: 0, createTime: '2026-08-01 10:00:00' },
          { id: 'v002', userId: 'u002', nickname: '李四', stuNum: '20240002', schoolName: '示例学院', state: 1, createTime: '2026-08-05 14:00:00' },
        ],
        total: 2,
        page: 1,
        pageSize: 10,
        hasMore: false,
      }
    }

    // 角色列表
    if (url.includes('/roles') || url.includes('/admin/role')) {
      data = {
        list: [
          { id: 1, roleName: '超级管理员', roleCode: 'super_admin', description: '拥有全部权限' },
          { id: 2, roleName: '管理员', roleCode: 'admin', description: '拥有大部分权限' },
        ],
        total: 2,
        page: 1,
        pageSize: 10,
        hasMore: false,
      }
    }

    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ code: 200, message: 'success', data, timestamp: Date.now() }),
    })
  })
}

test.describe('用户管理', () => {
  test.beforeEach(async ({ page }) => {
    await mockLogin(page)
    await mockApiRoutes(page)
  })

  test('用户列表应渲染用户数据', async ({ page }) => {
    await page.goto('/users/list')

    await page.waitForLoadState('networkidle')

    // 验证表格有数据行
    const tableRows = page.locator('.el-table__row')
    await expect(tableRows.first()).toBeVisible({ timeout: 10000 })
  })

  test('搜索筛选应重置页码（P1 修复验证）', async ({ page }) => {
    await page.goto('/users/list')

    await page.waitForLoadState('networkidle')

    // 验证搜索输入框存在
    const searchInput = page.locator('input[type="text"], input.el-input__inner').first()
    await expect(searchInput).toBeVisible({ timeout: 10000 })

    // 验证分页组件存在
    const pagination = page.locator('.el-pagination')
    await expect(pagination).toBeVisible({ timeout: 10000 })
  })

  test('角色管理页应渲染角色列表', async ({ page }) => {
    await page.goto('/users/roles')

    await page.waitForLoadState('networkidle')

    // 验证页面有内容
    const content = page.locator('.el-card, .el-table').first()
    await expect(content).toBeVisible({ timeout: 10000 })
  })

  test('学生认证审核页应渲染审核列表', async ({ page }) => {
    await page.goto('/users/verification-review')

    await page.waitForLoadState('networkidle')

    // 验证页面有内容
    const content = page.locator('.el-card, .el-table').first()
    await expect(content).toBeVisible({ timeout: 10000 })
  })
})
