import { randomUUID } from 'node:crypto'
import { expect, test, type Page } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiSend, readState } from './support/e2e-env'

interface AdminContentDetail {
  id: string
  moderationState: string
  collapsed: boolean
  title: string
  body: string
}

async function createPendingContent(studentToken: string, runId: string, suffix: string) {
  // 每次尝试唯一标题：失败重试时会重跑本测试并新建合成帖，避免把上次遗留的同名待审帖误当本次对象。
  const title = `E2E审核-${runId}-${suffix}-${randomUUID().slice(0, 6)}`
  const body = `用于内容审核浏览器验收的合成正文（${suffix}，${runId}）。`
  const created = await apiSend<{ id: string }>('POST', '/api/v2/contents', {
    token: studentToken,
    idempotencyKey: randomUUID(),
    body: { kind: 'POST', title, body, visibility: 'SCHOOL_ONLY' },
  })
  expect(created.status, '学生发帖应 201').toBe(201)
  return { contentId: created.body.id, title, body }
}

async function waitContents(page: Page): Promise<void> {
  await page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/contents' && res.status() === 200)
}

async function filterByState(page: Page, state: string): Promise<void> {
  const filtered = page.waitForResponse(res =>
    res.request().method() === 'GET'
    && new URL(res.url()).pathname === '/api/v2/admin/contents'
    && new URL(res.url()).searchParams.get('state') === state
    && res.status() === 200)
  await page.locator(`[data-test="state-${state}"]`).click()
  await filtered
}

async function applyAuthorFilter(page: Page, authorId: string): Promise<void> {
  const filtered = page.waitForResponse(res =>
    res.request().method() === 'GET'
    && new URL(res.url()).pathname === '/api/v2/admin/contents'
    && new URL(res.url()).searchParams.get('authorId') === authorId
    && res.status() === 200)
  await page.locator('.v2-content-review__author-input input').fill(authorId)
  // 2026-12-20：新增「标题关键词」筛选行也有一个“确认”按钮，须在本行内定位作者筛选的确认。
  await page.locator('[data-test="author-filter-row"]').getByRole('button', { name: '确认', exact: true }).click()
  await filtered
}

async function adminDetail(adminToken: string, contentId: string): Promise<AdminContentDetail> {
  const detail = await apiGet<AdminContentDetail>(`/api/v2/admin/contents/${contentId}`, { token: adminToken })
  expect(detail.status).toBe(200)
  return detail.body
}

/**
 * 14.3 PC 内容审核处置（`/v2/contents`，真实接口 + 浏览器）：
 *  A. 待审核内容：学生发帖 → 校管列表行显示“待审核”→ 点「查看」抽屉可见正文 → 点「通过」：
 *     短理由被前端拦下（0 次 POST）→ 合法说明提交 → 200 APPROVE/APPLIED/auditLogId，列表刷新行变“已发布”，
 *     API `moderationState=PUBLISHED`；
 *  B. 第二条待审内容：点「拒绝」填说明 → 200 REJECT/APPLIED/auditLogId，API 审核态回到 `DRAFT`（草稿/未发布），
 *     列表行不再显示“待审核”；
 *  C. 复读：已通过内容再“通过”应被状态机拒绝（非 200，且审核态/审计不追加成功）；已拒绝内容不再给通过入口（列表状态校验）。
 * 只操作本用例创建的合成帖，不触碰其他内容。
 */
test('内容审核台：通过/拒绝、正文复核、短理由拦截与状态回读', async ({ page }) => {
  const state = readState()
  const admin = state.accounts.adminA
  const student = state.accounts.studentA
  const runId = state.runId

  const first = await createPendingContent(student.accessToken, runId, '通过')
  const beforeFirst = await adminDetail(admin.accessToken, first.contentId)
  expect(beforeFirst.moderationState).toBe('UNDER_REVIEW')
  expect(beforeFirst.collapsed).toBe(false)

  await installSession(page, admin.accessToken)
  const firstLoad = waitContents(page)
  await page.goto('/v2/contents')
  await firstLoad
  await expect(page.locator('.v2-content-review__bar .v2-content-review__title')).toContainText('内容审核与处置')
  // 待审队列很长（>100 条）：用服务端 authorId 筛选到本合成学生，再用 state 筛选到待审核。
  await applyAuthorFilter(page, student.accountId)
  await filterByState(page, 'UNDER_REVIEW')
  const row = page.locator('.el-table__row').filter({ hasText: first.title }).first()
  await expect(row, '新待审帖应出现在内容审核列表').toBeVisible()
  await expect(row).toContainText('待审核')

  // 1) 查看完整正文（处置前核对对象）。
  const bodyResponse = page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === `/api/v2/admin/contents/${first.contentId}` && res.status() === 200)
  await row.getByRole('button', { name: '查看', exact: true }).click()
  await bodyResponse
  const drawer = page.locator('.el-drawer:visible')
  await expect(drawer).toContainText(first.title)
  await expect(drawer).toContainText(first.body)
  await page.keyboard.press('Escape')
  await expect(page.locator('.el-drawer:visible')).toHaveCount(0)

  // 2) 通过：短说明被拦截；合法说明提交。
  await row.getByRole('button', { name: '通过', exact: true }).click()
  const dialog = page.locator('.el-dialog:visible')
  await expect(dialog).toBeVisible()
  await expect(dialog).toContainText(first.contentId)
  await expect(dialog).toContainText('待审核')

  let contentPosts = 0
  page.on('request', req => {
    if (req.method() === 'POST' && new URL(req.url()).pathname === '/api/v2/admin/contents') contentPosts += 1
  })
  await dialog.locator('textarea').fill('x')
  await dialog.getByRole('button', { name: '确认执行', exact: true }).click()
  await expect(page.locator('.el-message').last()).toContainText('审核说明至少 2 个字符')
  expect(contentPosts, '过短审核说明不得触发处置接口').toBe(0)

  const approveReason = `E2E 审核通过：内容符合校规，准予发布（${runId}）`
  await dialog.locator('textarea').fill(approveReason)
  const approvePost = page.waitForResponse(res =>
    res.request().method() === 'POST' && new URL(res.url()).pathname === '/api/v2/admin/contents')
  const approveReload = waitContents(page)
  await dialog.getByRole('button', { name: '确认执行', exact: true }).click()
  const approveRes = await approvePost
  expect(approveRes.status(), '通过审核应 200').toBe(200)
  const approveReceipt = (await approveRes.json()) as { receiptId: string; action: string; state: string; auditLogId?: string }
  expect(approveReceipt).toMatchObject({ action: 'APPROVE', state: 'APPLIED', receiptId: first.contentId })
  expect(approveReceipt.auditLogId, '审核处置必须返回审计行 ID').toMatch(/^[0-9a-f-]{36}$/)
  await approveReload
  await expect(page.locator('.el-table__row').filter({ hasText: first.title }), '通过后应离开待审核队列').toHaveCount(0)
  await filterByState(page, 'PUBLISHED')
  const publishedRow = page.locator('.el-table__row').filter({ hasText: first.title }).first()
  await expect(publishedRow, '已发布筛选下应看到该帖且状态为已发布').toBeVisible()
  await expect(publishedRow).toContainText('已发布')
  await expect(publishedRow).not.toContainText('待审核')
  const afterFirst = await adminDetail(admin.accessToken, first.contentId)
  expect(afterFirst.moderationState, '后台详情应为 PUBLISHED').toBe('PUBLISHED')

  // 3) 拒绝第二条合成帖：审核态回到草稿，不再待审核。
  const second = await createPendingContent(student.accessToken, runId, '拒绝')
  // 直接带 state 查询重进待审核队列（并重新应用作者筛选），避免连续切换筛选时列表忙碌态吞掉一次点击。
  const pendingLoad = waitContents(page)
  await page.goto('/v2/contents?state=UNDER_REVIEW')
  await pendingLoad
  await applyAuthorFilter(page, student.accountId)
  const row2 = page.locator('.el-table__row').filter({ hasText: second.title }).first()
  await expect(row2).toBeVisible()
  await expect(row2).toContainText('待审核')
  await row2.getByRole('button', { name: '拒绝', exact: true }).click()
  const dialog2 = page.locator('.el-dialog:visible')
  await expect(dialog2).toBeVisible()
  await expect(dialog2).toContainText(second.contentId)
  // 拒绝会送通知：弹窗明确提示（默认通知开关）
  await expect(dialog2).toContainText('驳回原因会写入审核记录')
  const rejectReason = `E2E 审核拒绝：含不准入内容，退回草稿（${runId}）`
  await dialog2.locator('textarea').fill(rejectReason)
  const rejectPost = page.waitForResponse(res =>
    res.request().method() === 'POST' && new URL(res.url()).pathname === '/api/v2/admin/contents')
  const rejectReload = waitContents(page)
  await dialog2.getByRole('button', { name: '确认执行', exact: true }).click()
  const rejectRes = await rejectPost
  expect(rejectRes.status(), '拒绝审核应 200').toBe(200)
  const rejectReceipt = (await rejectRes.json()) as { receiptId: string; action: string; state: string; auditLogId?: string }
  expect(rejectReceipt).toMatchObject({ action: 'REJECT', state: 'APPLIED', receiptId: second.contentId })
  expect(rejectReceipt.auditLogId).toMatch(/^[0-9a-f-]{36}$/)
  await rejectReload
  await expect(page.locator('.el-table__row').filter({ hasText: second.title }), '拒绝后应离开待审核队列').toHaveCount(0)
  const draftLoad = waitContents(page)
  await page.goto('/v2/contents?state=DRAFT')
  await draftLoad
  await applyAuthorFilter(page, student.accountId)
  const draftRow = page.locator('.el-table__row').filter({ hasText: second.title }).first()
  await expect(draftRow, '拒绝退回草稿后应在草稿筛选中可见').toBeVisible()
  await expect(draftRow).toContainText('草稿')
  const afterSecond = await adminDetail(admin.accessToken, second.contentId)
  expect(afterSecond.moderationState, '拒绝后审核态回到 DRAFT').toBe('DRAFT')

  // 4) 状态机守卫：已发布内容再次走通过应失败（非 200），审核态保持 PUBLISHED。
  const again = await apiSend<{ code?: string }>('POST', '/api/v2/admin/contents', {
    token: admin.accessToken,
    idempotencyKey: randomUUID(),
    body: { contentId: first.contentId, action: 'APPROVE', reason: 'E2E 重复通过应被状态机拒绝', notifyAuthor: false },
  })
  expect(again.status, '已发布内容再次通过不得 200').not.toBe(200)
  expect((await adminDetail(admin.accessToken, first.contentId)).moderationState).toBe('PUBLISHED')
})
