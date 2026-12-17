import { randomUUID } from 'node:crypto'
import { expect, test, type Page } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiSend, readState, type CursorPage } from './support/e2e-env'

interface AppealRow {
  id: string
  targetType: string
  targetId: string
  originalState: string
  reason: string
  status: string
  decisionReason?: string
  created?: boolean
}

interface AdminContentDetail {
  id: string
  moderationState: string
  collapsed: boolean
  title: string
  body: string
}

async function foldAsGovernedContent(
  adminToken: string,
  studentToken: string,
  runId: string,
  suffix: string,
): Promise<{ contentId: string; title: string; body: string }> {
  const title = `E2E申诉复核-${runId}-${suffix}`
  const body = `用于申诉复核浏览器验收的合成正文（${suffix}，${runId}）。`
  const created = await apiSend<{ id: string }>('POST', '/api/v2/contents', {
    token: studentToken,
    idempotencyKey: randomUUID(),
    body: { kind: 'POST', title, body, visibility: 'SCHOOL_ONLY' },
  })
  expect(created.status, '学生发帖应 201').toBe(201)
  const approved = await apiSend<{ state: string }>('POST', '/api/v2/admin/contents', {
    token: adminToken,
    idempotencyKey: randomUUID(),
    body: { contentId: created.body.id, action: 'APPROVE', reason: 'E2E 发布前审核通过' },
  })
  expect(approved.status, '校管审核通过应 200').toBe(200)
  expect(approved.body.state).toBe('APPLIED')
  // FOLD 把内容置为可申诉的治理态（折叠）；申诉成立时服务端执行 EXPAND 反转。
  const folded = await apiSend<{ action: string; state: string; auditLogId?: string }>('POST', '/api/v2/admin/contents', {
    token: adminToken,
    idempotencyKey: randomUUID(),
    body: { contentId: created.body.id, action: 'FOLD', reason: `E2E 折叠以进入申诉复核（${suffix}）`, notifyAuthor: false },
  })
  expect(folded.status, '折叠内容应 200').toBe(200)
  expect(folded.body).toMatchObject({ action: 'FOLD', state: 'APPLIED' })
  expect(folded.body.auditLogId, '治理动作必须返回审计行 ID').toMatch(/^[0-9a-f-]{36}$/)
  const detail = await apiGet<AdminContentDetail>(`/api/v2/admin/contents/${created.body.id}`, { token: adminToken })
  expect(detail.status).toBe(200)
  expect(detail.body.collapsed, 'FOLD 后内容应为 collapsed=true').toBe(true)
  return { contentId: created.body.id, title, body }
}

async function contentCollapsed(adminToken: string, contentId: string): Promise<boolean> {
  const detail = await apiGet<AdminContentDetail>(`/api/v2/admin/contents/${contentId}`, { token: adminToken })
  expect(detail.status).toBe(200)
  return detail.body.collapsed
}

async function waitList(page: Page): Promise<void> {
  await page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/appeals' && res.status() === 200)
}

/**
 * 14.3 内容治理申诉复核（真实接口 + 浏览器）：
 *  A. 申诉成立：学生发帖→校管审核通过→FOLD 折叠→学生提交申诉（OPEN/COLLAPSED）；
 *     重复提交同目标返回同单 created=false；学生不能裁决（403）、乙校校管读单 404、乙校队列不可见；
 *     校管在 `/v2/appeals` 查看目标正文→点「成立」→ 短理由前端拦截（不发请求）→ 填理由提交：
 *     200 / UPHELD / auditLogId，队列出队；内容 collapsed=true→false（恢复展示），学生 `mine` 可见 UPHELD。
 *  B. 维持原判：同一流程建第二帖→申诉；校管在 UI 点「维持」→ 200 / REJECTED，内容仍 collapsed=true。
 */
test('申诉裁决：成立恢复内容、维持保留折叠，权限/跨校/短理由与历史可核', async ({ page }) => {
  const state = readState()
  const admin = state.accounts.adminA
  const student = state.accounts.studentA
  const otherSchoolAdmin = state.accounts.adminB
  const runId = state.runId

  const first = await foldAsGovernedContent(admin.accessToken, student.accessToken, runId, '成立')
  const filed = await apiSend<AppealRow>('POST', '/api/v2/appeals', {
    token: student.accessToken,
    idempotencyKey: randomUUID(),
    body: { targetType: 'CONTENT', targetId: first.contentId, reason: 'E2E 申诉：帖子被误折叠，请复核恢复' },
  })
  expect(filed.status, '提交申诉应 201').toBe(201)
  expect(filed.body).toMatchObject({
    targetType: 'CONTENT',
    targetId: first.contentId,
    originalState: 'COLLAPSED',
    status: 'OPEN',
    created: true,
  })
  const appealId = filed.body.id
  expect(appealId).toMatch(/^[0-9a-f-]{36}$/)

  // 幂等/唯一 OPEN：同目标再提交（新 Idempotency-Key）读回原单，created=false。
  const duplicate = await apiSend<AppealRow>('POST', '/api/v2/appeals', {
    token: student.accessToken,
    idempotencyKey: randomUUID(),
    body: { targetType: 'CONTENT', targetId: first.contentId, reason: 'E2E 重复提交应读回原单' },
  })
  expect(duplicate.status).toBe(201)
  expect(duplicate.body.id, '同一目标只能有一张 OPEN 申诉单').toBe(appealId)
  expect(duplicate.body.created).toBe(false)

  const mine = await apiGet<{ items: AppealRow[] }>('/api/v2/appeals/mine?limit=20', { token: student.accessToken })
  expect(mine.status).toBe(200)
  expect(mine.body.items.some(item => item.id === appealId && item.status === 'OPEN'), '本人申诉列表应可追踪原单').toBe(true)

  // 越权/跨校：学生不能裁决（403）；乙校校管读单 404、队列不可见。
  const studentAttempt = await apiSend<unknown>('POST', `/api/v2/admin/appeals/${appealId}/decision`, {
    token: student.accessToken,
    idempotencyKey: randomUUID(),
    body: { upheld: true, reason: '学生不应能裁决申诉' },
  })
  expect(studentAttempt.status, '非管理员裁决应 403').toBe(403)
  const crossSchoolDetail = await apiGet<unknown>(`/api/v2/admin/appeals/${appealId}`, { token: otherSchoolAdmin.accessToken })
  expect(crossSchoolDetail.status, '乙校校管读甲校申诉单应 404').toBe(404)
  const crossQueue = await apiGet<CursorPage<AppealRow>>('/api/v2/admin/appeals?limit=50', { token: otherSchoolAdmin.accessToken })
  expect(crossQueue.status).toBe(200)
  expect(crossQueue.body.items.some(item => item.id === appealId), '乙校队列不得出现甲校申诉').toBe(false)

  // ── A. 成立 ──
  await installSession(page, admin.accessToken)
  const firstLoad = waitList(page)
  await page.goto('/v2/appeals')
  await firstLoad
  await expect(page.locator('.v2-appeals__title')).toContainText('申诉裁决')
  const row = page.locator('.el-table__row').filter({ hasText: appealId }).first()
  await expect(row, '新申诉单应出现在 OPEN 队列').toBeVisible()
  await expect(row).toContainText('已折叠')
  await expect(row).toContainText('帖子被误折叠')

  // 裁决前必须能查看被申诉对象正文（目标复核抽屉）。
  const targetDrawerResponse = page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === `/api/v2/admin/contents/${first.contentId}` && res.status() === 200)
  await row.getByRole('button', { name: /^内容 / }).click()
  await targetDrawerResponse
  const drawer = page.locator('.el-drawer:visible')
  await expect(drawer).toContainText('申诉目标复核')
  await expect(drawer).toContainText(first.title)
  await expect(drawer).toContainText(first.body)
  await page.keyboard.press('Escape')
  await expect(page.locator('.el-drawer:visible')).toHaveCount(0)

  await row.getByRole('button', { name: '成立', exact: true }).click()
  const dialog = page.locator('.el-dialog:visible')
  await expect(dialog).toBeVisible()
  await expect(dialog).toContainText('申诉单')
  await expect(dialog).toContainText(appealId)
  await expect(dialog).toContainText('帖子被误折叠')
  await expect(dialog).toContainText('成立后立即恢复展示/解除折叠')

  let decisionRequests = 0
  page.on('request', req => {
    if (req.method() === 'POST' && new URL(req.url()).pathname === `/api/v2/admin/appeals/${appealId}/decision`) {
      decisionRequests += 1
    }
  })
  await dialog.locator('textarea').fill('x')
  await dialog.getByRole('button', { name: '提交裁决', exact: true }).click()
  await expect(page.locator('.el-message').last()).toContainText('裁决理由至少 2 字')
  expect(decisionRequests, '过短裁决理由不得触发裁决接口').toBe(0)

  const upholdReason = 'E2E 申诉成立：原折叠依据不足，恢复展示并记录复核理由'
  await dialog.locator('textarea').fill(upholdReason)
  const decisionPost = page.waitForResponse(res =>
    res.request().method() === 'POST' && new URL(res.url()).pathname === `/api/v2/admin/appeals/${appealId}/decision`)
  const listAfterUphold = waitList(page)
  await dialog.getByRole('button', { name: '提交裁决', exact: true }).click()
  const decisionRes = await decisionPost
  expect(decisionRes.status(), '申诉裁决应 200').toBe(200)
  const receipt = (await decisionRes.json()) as { id: string; status: string; auditLogId?: string }
  expect(receipt.id).toBe(appealId)
  expect(receipt.status, '成立回执').toBe('UPHELD')
  expect(receipt.auditLogId, '裁决必须返回审计行 ID').toMatch(/^[0-9a-f-]{36}$/)
  await listAfterUphold
  await expect(page.locator('.el-table__row').filter({ hasText: appealId }), '已裁申诉单应出 OPEN 队列').toHaveCount(0)

  const upheldDetail = await apiGet<AppealRow>(`/api/v2/admin/appeals/${appealId}`, { token: admin.accessToken })
  expect(upheldDetail.status).toBe(200)
  expect(upheldDetail.body).toMatchObject({ status: 'UPHELD', decisionReason: upholdReason })
  expect(await contentCollapsed(admin.accessToken, first.contentId), '成立后内容应解除折叠').toBe(false)
  const mineAfter = await apiGet<{ items: AppealRow[] }>('/api/v2/appeals/mine?limit=20', { token: student.accessToken })
  expect(mineAfter.body.items.some(item => item.id === appealId && item.status === 'UPHELD'), '本人列表应读到 UPHELD 终态').toBe(true)
  // 裁决同时给申诉人下发 SYSTEM 通知（通知中心回查：目标=被申诉内容、route=我的帖子、未读）。
  const notices = await apiGet<{ items: Array<{ id: string; category: string; targetType?: string; targetId?: string; route?: string; read: boolean }> }>(
    '/api/v2/notifications?limit=50', { token: student.accessToken })
  expect(notices.status).toBe(200)
  const appealNotice = notices.body.items.find(item =>
    item.targetId === first.contentId && item.category === 'SYSTEM' && item.route === '/v2/pages/my-posts/index')
  expect(appealNotice, '申诉成立裁决应给申诉人一条可回查的 SYSTEM 通知').toBeTruthy()
  expect(appealNotice!.read, '新下发的申诉结果通知应未读').toBe(false)
  // 单条已读：PUT /notifications/{id}/read 成功，列表回读 read=true 且未读总数减少；重复标记仍幂等 2xx。
  const unreadBefore = await apiGet<{ total: number }>('/api/v2/notifications/unread-counts', { token: student.accessToken })
  expect(unreadBefore.status).toBe(200)
  expect(unreadBefore.body.total, '刚收到未读通知后未读总数应 >0').toBeGreaterThan(0)
  const readNotice = await apiSend<unknown>('PUT', `/api/v2/notifications/${appealNotice!.id}/read`, {
    token: student.accessToken, idempotencyKey: randomUUID(),
  })
  expect(readNotice.status, '单条通知标记已读应 2xx').toBeLessThan(300)
  const noticesAfterRead = await apiGet<{ items: Array<{ id: string; read: boolean }> }>(
    '/api/v2/notifications?limit=50', { token: student.accessToken })
  expect(noticesAfterRead.body.items.find(item => item.id === appealNotice!.id)?.read, '已读后列表应回读 read=true').toBe(true)
  const unreadAfter = await apiGet<{ total: number }>('/api/v2/notifications/unread-counts', { token: student.accessToken })
  expect(unreadAfter.body.total, '标记已读后未读总数应减少').toBeLessThan(unreadBefore.body.total)
  const readAgain = await apiSend<unknown>('PUT', `/api/v2/notifications/${appealNotice!.id}/read`, {
    token: student.accessToken, idempotencyKey: randomUUID(),
  })
  expect(readAgain.status, '已读通知再次标记应幂等 2xx').toBeLessThan(300)

  // ── B. 维持原判 ──
  const second = await foldAsGovernedContent(admin.accessToken, student.accessToken, runId, '维持')
  const filed2 = await apiSend<AppealRow>('POST', '/api/v2/appeals', {
    token: student.accessToken,
    idempotencyKey: randomUUID(),
    body: { targetType: 'CONTENT', targetId: second.contentId, reason: 'E2E 第二次申诉：请复核折叠' },
  })
  expect(filed2.status).toBe(201)
  const appeal2 = filed2.body.id
  await expect.poll(async () => {
    const queue = await apiGet<CursorPage<AppealRow>>('/api/v2/admin/appeals?limit=50', { token: admin.accessToken })
    return queue.body.items.some(item => item.id === appeal2)
  }, { message: '服务器复查队列应出现第二张申诉单' }).toBe(true)

  const reload2 = waitList(page)
  await page.reload()
  await reload2
  const row2 = page.locator('.el-table__row').filter({ hasText: appeal2 }).first()
  await expect(row2).toBeVisible()
  await row2.getByRole('button', { name: '维持', exact: true }).click()
  const dialog2 = page.locator('.el-dialog:visible')
  await expect(dialog2).toBeVisible()
  await expect(dialog2).not.toContainText('成立后立即恢复展示/解除折叠')
  await dialog2.locator('textarea').fill('E2E 维持原判：折叠依据充分，保留折叠处置')
  const rejectPost = page.waitForResponse(res =>
    res.request().method() === 'POST' && new URL(res.url()).pathname === `/api/v2/admin/appeals/${appeal2}/decision`)
  const listAfterReject = waitList(page)
  await dialog2.getByRole('button', { name: '提交裁决', exact: true }).click()
  const rejectRes = await rejectPost
  expect(rejectRes.status(), '维持裁决应 200').toBe(200)
  const rejectReceipt = (await rejectRes.json()) as { status: string; auditLogId?: string }
  expect(rejectReceipt.status).toBe('REJECTED')
  expect(rejectReceipt.auditLogId).toMatch(/^[0-9a-f-]{36}$/)
  await listAfterReject
  await expect(page.locator('.el-table__row').filter({ hasText: appeal2 })).toHaveCount(0)

  const rejectedDetail = await apiGet<AppealRow>(`/api/v2/admin/appeals/${appeal2}`, { token: admin.accessToken })
  expect(rejectedDetail.status).toBe(200)
  expect(rejectedDetail.body.status).toBe('REJECTED')
  expect(await contentCollapsed(admin.accessToken, second.contentId), '维持原判后内容应保持折叠').toBe(true)

  // 终态不可翻转：对已 REJECTED 的单再裁一次应 409 且不写第二张终态/审计。
  const again = await apiSend<unknown>('POST', `/api/v2/admin/appeals/${appeal2}/decision`, {
    token: admin.accessToken,
    idempotencyKey: randomUUID(),
    body: { upheld: true, reason: '终态后再次裁决应被拒绝' },
  })
  expect(again.status, '终态申诉再次裁决应 409').toBe(409)
  const afterAgain = await apiGet<AppealRow>(`/api/v2/admin/appeals/${appeal2}`, { token: admin.accessToken })
  expect(afterAgain.body.status).toBe('REJECTED')
})
