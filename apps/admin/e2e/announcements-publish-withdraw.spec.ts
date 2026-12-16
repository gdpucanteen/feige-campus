import { expect, test } from '@playwright/test'
import { installSession } from './support/browser'
import { readState } from './support/e2e-env'

/**
 * 14.3 发布与撤回（公告管理，真实写链路）：
 *  - 校管在弹窗填写标题/正文并点「发布」→ 二次确认（防误发全校）→ POST 200 返回 PUBLISHED；
 *  - 列表刷新后回显该公告，行上的「撤回」可用；
 *  - 点「撤回」→ 二次确认 → POST withdraw 200 返回 WITHDRAWN，列表回读状态为已撤回、撤回按钮被禁用。
 *
 * 作用域：只写甲校测试公告，标题带 runId，不触发外部通知渠道（dev 拓扑通知网关为拒绝式桩）。
 */
test('新建并发布公告 → 列表回显 → 撤回并回读 withdrawn', async ({ page }) => {
  const state = readState()
  const admin = state.accounts.adminA
  const title = `E2E公告-${state.runId}`
  const body = `这是自动化验收使用的合成公告正文（runId=${state.runId}），不面向真实用户。`

  await installSession(page, admin.accessToken)
  const initialList = page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/announcements' && res.status() === 200)
  await page.goto('/v2/announcements')
  await initialList
  await expect(page.getByRole('button', { name: '新建并发布' })).toBeVisible()

  // 1) 新建并发布：弹窗 → 填标题/正文 → 发布 → 二次确认。
  await page.getByRole('button', { name: '新建并发布' }).click()
  const dialog = page.locator('.el-dialog:visible')
  await expect(dialog).toBeVisible()
  await dialog.locator('input').first().fill(title)
  await dialog.locator('textarea').first().fill(body)

  const createResponse = page.waitForResponse(res =>
    res.request().method() === 'POST' && new URL(res.url()).pathname === '/api/v2/admin/announcements')
  await dialog.getByRole('button', { name: '发布', exact: true }).click()
  const confirmBox = page.locator('.el-message-box')
  await expect(confirmBox).toBeVisible()
  await expect(confirmBox).toContainText('发布全校公告')
  await expect(confirmBox).toContainText(title)
  const reloadAfterCreate = page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/announcements'
    && res.status() === 200 && res.url().includes('cursor=') === false && res.url().includes('limit='))
  await confirmBox.locator('.el-message-box__btns .el-button--primary').click()
  const created = await createResponse
  expect(created.status(), '发布公告应 2xx').toBeGreaterThanOrEqual(200)
  expect(created.status()).toBeLessThan(300)
  const createdBody = (await created.json()) as { id: string; state: string; title: string }
  expect(createdBody.title).toBe(title)
  expect(createdBody.state, '立即发布路径落库并回显 PUBLISHED').toBe('PUBLISHED')
  await reloadAfterCreate

  const row = page.locator('.el-table__row').filter({ hasText: title }).first()
  await expect(row, '列表刷新后应回显新公告').toBeVisible()
  const withdrawButton = row.getByRole('button', { name: '撤回', exact: true })
  await expect(withdrawButton).toBeEnabled()

  // 2) 撤回：二次确认 → 写请求 200 → 回读 WITHDRAWN 且撤回按钮禁用。
  const withdrawResponse = page.waitForResponse(res =>
    res.request().method() === 'POST'
    && new URL(res.url()).pathname === `/api/v2/admin/announcements/${createdBody.id}/withdraw`)
  const reloadAfterWithdraw = page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/announcements' && res.status() === 200)
  await withdrawButton.click()
  const withdrawConfirm = page.locator('.el-message-box')
  await expect(withdrawConfirm).toBeVisible()
  await expect(withdrawConfirm).toContainText('撤回后读者列表将立即不再显示这条公告')
  await withdrawConfirm.locator('.el-message-box__btns .el-button--primary').click()
  const withdrawn = await withdrawResponse
  expect(withdrawn.status()).toBe(200)
  const withdrawnBody = (await withdrawn.json()) as { id: string; state: string }
  expect(withdrawnBody.id).toBe(createdBody.id)
  expect(withdrawnBody.state, '撤回后状态必须是 WITHDRAWN').toBe('WITHDRAWN')
  await reloadAfterWithdraw

  const rowAfter = page.locator('.el-table__row').filter({ hasText: title }).first()
  await expect(rowAfter).toBeVisible()
  await expect(rowAfter.getByRole('button', { name: '撤回', exact: true })).toBeDisabled()
})
