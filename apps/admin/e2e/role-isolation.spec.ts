import { expect, test, type Page, type Response } from '@playwright/test'
import { installSession } from './support/browser'
import { API_VERSION, apiGet, readState, type AdminUserRow, type CursorPage } from './support/e2e-env'

/**
 * 14.3 PC 角色隔离与跨校可见性：
 *  - 甲校校管：侧边栏出现管理入口，用户队列可读（真实 200 + 表格回显）；
 *  - 甲校学生：侧边栏不出现管理入口，直接进入 `/v2/users` 被服务端 403，页面落错误态而不是数据；
 *  - 乙校校管：用户队列只含乙校（tenantId=2）的记录，按甲校昵称检索 0 命中。
 */
async function waitUsersResponse(page: Page, expectedStatus: number): Promise<Response> {
  return page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/users' && res.status() === expectedStatus)
}

test.describe('14.3 PC 角色隔离与跨校可见性', () => {
  test('甲校校管能看到管理菜单并读到本校用户；甲校学生看不到管理菜单且被 403 拦住', async ({ page, context }) => {
    const state = readState()
    const admin = state.accounts.adminA
    const student = state.accounts.studentA

    // —— 校管视角 ——
    await installSession(page, admin.accessToken)
    const adminUsersResponse = waitUsersResponse(page, 200)
    await page.goto('/v2/users')
    const adminList = (await (await adminUsersResponse).json()) as CursorPage<AdminUserRow>
    expect(adminList.items.length).toBeGreaterThan(0)
    expect(adminList.items.every(row => row.tenantId === '1'), '甲校校管只能读到 tenantId=1 的用户').toBe(true)
    await expect(page.locator('.sider-menu')).toContainText('用户管理')
    await expect(page.locator('.sider-menu')).toContainText('内容审核')
    await expect(page.locator('.v2-users__table')).toBeVisible()

    // 服务端搜索回显：按甲校校管昵称检索，命中本人行。
    const searchResponse = page.waitForResponse(res =>
      res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/users'
      && new URL(res.url()).searchParams.get('keyword') === admin.nickname)
    await page.locator('.v2-users__keyword input').fill(admin.nickname)
    await page.locator('.v2-users__keyword input').press('Enter')
    const searched = (await (await searchResponse).json()) as CursorPage<AdminUserRow>
    expect(searched.items.map(row => row.nickname)).toContain(admin.nickname)
    await expect(page.locator('.v2-users__table')).toContainText(admin.nickname)

    // —— 学生视角（同一浏览器新上下文，独立会话）——
    const studentContext = await context.browser()!.newContext({
      baseURL: process.env.E2E_PREVIEW_ORIGIN ?? 'http://localhost:3100',
      locale: 'zh-CN',
      timezoneId: 'Asia/Shanghai',
    })
    const studentPage = await studentContext.newPage()
    try {
      await installSession(studentPage, student.accessToken)
      const permissionsLoaded = studentPage.waitForResponse(res =>
        res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/auth/permissions')
      await studentPage.goto('/v2/users')
      await permissionsLoaded
      // 路由守卫不把学生留在管理页：无权限的直达被重定向回运营概况，用户页根本没挂载。
      await expect(studentPage).toHaveURL(/\/v2\/overview$/)
      await expect(studentPage.locator('.v2-users__phase')).toHaveCount(0)
      await expect(studentPage.locator('.v2-users__table')).toHaveCount(0)
      // 权限加载完成后，侧边栏不应再出现校管入口（fail-open 只存在于未加载完的瞬间）。
      await expect(studentPage.locator('.sider-menu')).not.toContainText('用户管理')
      await expect(studentPage.locator('.sider-menu')).not.toContainText('内容审核')

      // 学生用同一令牌直接打管理端 API：403，不是靠前端藏菜单。
      const direct = await apiGet<unknown>('/api/v2/admin/users', { token: student.accessToken })
      expect(direct.status).toBe(403)
    } finally {
      await studentContext.close()
    }
  })

  test('乙校校管的用户队列只含乙校记录，按甲校昵称检索 0 命中（跨校不越权）', async ({ page }) => {
    const state = readState()
    const adminA = state.accounts.adminA
    const adminB = state.accounts.adminB

    await installSession(page, adminB.accessToken)
    const listResponse = waitUsersResponse(page, 200)
    await page.goto('/v2/users')
    const list = (await (await listResponse).json()) as CursorPage<AdminUserRow>
    expect(list.items.length, '乙校至少应有自己的账号').toBeGreaterThan(0)
    expect(
      list.items.every(row => row.tenantId === '2'),
      `乙校校管读到了非乙校记录：${JSON.stringify(list.items.filter(row => row.tenantId !== '2').map(row => row.tenantId))}`,
    ).toBe(true)
    expect(list.items.map(row => row.userId)).not.toContain(adminA.accountId)
    await expect(page.locator('.v2-users__table')).not.toContainText(adminA.nickname)

    // 带甲校昵称关键字去查：服务端 tenant scope 下没有任何命中，而不是把甲校用户回给乙校。
    const crossSearch = await apiGet<CursorPage<AdminUserRow>>(
      `/api/v2/admin/users?keyword=${encodeURIComponent(adminA.nickname)}&limit=20`,
      { token: adminB.accessToken },
    )
    expect(crossSearch.status).toBe(200)
    expect(crossSearch.body.items, '乙校校管按甲校昵称检索不得命中甲校账号').toHaveLength(0)
    expect(crossSearch.body.hasMore).toBe(false)

    // 同一令牌在请求体/查询里夹带甲校 tenantId 也不应生效：查询确实仍限定在本校。
    const spoofed = await apiGet<CursorPage<AdminUserRow>>(
      `/api/v2/admin/users?tenantId=1&limit=20`,
      { token: adminB.accessToken, headers: { 'X-Client-Version': API_VERSION } },
    )
    expect(spoofed.status).toBe(200)
    expect(spoofed.body.items.every(row => row.tenantId === '2')).toBe(true)
  })
})
