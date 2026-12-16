import { expect, test, type Page } from '@playwright/test'
import { installSession } from './support/browser'
import { readState, type AdminUserRow, type CursorPage } from './support/e2e-env'

/**
 * 14.3 搜索与分页（用户管理页，真实服务端 keyword + 游标分页）：
 *  - 关键字回车走服务端（不是只过滤已加载行）；
 *  - 第一页 20 条且 `hasMore=true`；点「加载更多」带 cursor 取回余下 2 条，两页并集 = 本次 22 个批量用户；
 *  - 无命中关键字返回空页并展示空态，不把上一批行留在表里。
 */
function isUsersList(response: { request(): { method(): string }; url(): string }): boolean {
  return response.request().method() === 'GET' && new URL(response.url()).pathname === '/api/v2/admin/users'
}

async function waitUsersList(page: Page, predicate: (url: URL) => boolean): Promise<CursorPage<AdminUserRow>> {
  const response = await page.waitForResponse(res => isUsersList(res) && res.status() === 200 && predicate(new URL(res.url())))
  return (await response.json()) as CursorPage<AdminUserRow>
}

test.describe('14.3 PC 用户搜索与游标分页', () => {
  test('服务端搜索 + 加载更多：20 + 2 条两页并集完整，无命中时展示空态', async ({ page }) => {
    const state = readState()
    const admin = state.accounts.adminA
    const keyword = state.bulkKeyword
    expect(state.bulkCount).toBeGreaterThan(20)

    await installSession(page, admin.accessToken)
    const initialUrl = page.url()
    const initialResponse = page.waitForResponse(res => isUsersList(res) && res.status() === 200)
    await page.goto('/v2/users')
    await initialResponse
    await expect(page.locator('.v2-users__table')).toBeVisible()

    // 1) 关键字回车 → 服务端过滤（带 keyword 参数，不带 cursor）。
    const searchPromise = waitUsersList(page, url =>
      url.searchParams.get('keyword') === keyword && url.searchParams.get('cursor') === null)
    const input = page.locator('.v2-users__keyword input')
    await input.fill(keyword)
    await input.press('Enter')
    const firstPage = await searchPromise
    expect(firstPage.items).toHaveLength(20)
    expect(firstPage.hasMore, '22 个命中用户分页后第一页必须 hasMore=true').toBe(true)
    expect(firstPage.nextCursor, 'hasMore=true 时必须带 nextCursor').toBeTruthy()
    expect(
      firstPage.items.every(row => row.nickname.startsWith(keyword)),
      '服务端搜索必须只返回命中关键字的昵称',
    ).toBe(true)

    // 第一页里没出现的那 2 个昵称，在点「加载更多」之前不应出现在表格里。
    const firstPageNames = new Set(firstPage.items.map(row => row.nickname))
    const notYetVisible = state.bulkNicknames.filter(name => !firstPageNames.has(name))
    expect(notYetVisible, '第一页应有 2 个本次批量用户留到第二页').toHaveLength(state.bulkCount - 20)
    await expect(page.locator('.v2-users__table')).toContainText(firstPage.items[0]!.nickname)
    for (const name of notYetVisible) {
      await expect(page.locator('.v2-users__table')).not.toContainText(name)
    }

    // 2) 点「加载更多」→ 带 cursor 取第二页；两页并集覆盖全部 22 个批量用户，且按钮随 hasMore=false 消失。
    await expect(page.locator('.v2-users__more button')).toBeVisible()
    const morePromise = waitUsersList(page, url =>
      url.searchParams.get('keyword') === keyword && (url.searchParams.get('cursor') ?? '') !== '')
    await page.locator('.v2-users__more button').click()
    const secondPage = await morePromise
    expect(secondPage.items.length).toBe(state.bulkCount - 20)
    expect(secondPage.hasMore).toBe(false)
    const union = new Set([...firstPage.items, ...secondPage.items].map(row => row.nickname))
    expect([...union].sort()).toEqual([...state.bulkNicknames].sort())
    for (const name of notYetVisible) {
      await expect(page.locator('.v2-users__table')).toContainText(name)
    }
    await expect(page.locator('.v2-users__more')).toHaveCount(0)

    // 3) 无命中关键字：服务端返回空页，表格清空并落到空态（不显示上一批行）。
    const noMatch = `NoSuch-${state.runId}`
    const emptyPromise = waitUsersList(page, url => url.searchParams.get('keyword') === noMatch)
    await input.fill(noMatch)
    await input.press('Enter')
    const empty = await emptyPromise
    expect(empty.items).toHaveLength(0)
    expect(empty.hasMore).toBe(false)
    await expect(page.locator('.el-empty')).toBeVisible()
    await expect(page.locator('.v2-users__table')).toHaveCount(0)

    // 初始页确实不是空校（否则上面的搜索断言可能被 mock 数据掩盖）。
    expect(initialUrl).not.toMatch(/keyword=/)
  })
})
