import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiSend, readState, type CursorPage } from './support/e2e-env'

/**
 * 14.3 案件复核（举报裁决，真实写链路）：
 *  学生发帖 → 校管审核通过（发布）→ 学生提交举报 → 校管在 `/v2/reports` 队列看到该案 →
 *  打开目标/裁决弹窗、填必填理由 → 提交「认定成立」→ 后端 200 返回 REPORT_UPHELD/APPLIED →
 *  列表刷新后该案出队，API 队列也不再见该举报单。
 */
test.describe('14.3 PC 举报案件复核', () => {
  test('真实链路：发帖→审核→举报→队列裁决成立→出队与审计回执', async ({ page }) => {
    const state = readState()
    const admin = state.accounts.adminA
    const student = state.accounts.studentA
    const title = `E2E举报裁决-${state.runId}`

    // 1) 前置：走真实接口造“已发布内容 + 待处理举报”。
    const created = await apiSend<{ id: string }>('POST', '/api/v2/contents', {
      token: student.accessToken,
      idempotencyKey: randomUUID(),
      body: { kind: 'POST', title, body: `用于举报复核浏览器验收的合成正文（${state.runId}）。`, visibility: 'SCHOOL_ONLY' },
    })
    expect(created.status, '学生发帖应 201').toBe(201)
    const contentId = created.body.id
    expect(contentId).toMatch(/^[0-9a-f-]{36}$/)

    const approved = await apiSend<{ state: string }>('POST', '/api/v2/admin/contents', {
      token: admin.accessToken,
      idempotencyKey: randomUUID(),
      body: { contentId, action: 'APPROVE', reason: 'E2E 发布前审核通过' },
    })
    expect(approved.status, '校管审核通过应 200').toBe(200)
    expect(approved.body.state).toBe('APPLIED')

    const reported = await apiSend<{ reportId: string; status: string }>('POST', `/api/v2/contents/${contentId}/reports`, {
      token: student.accessToken,
      idempotencyKey: randomUUID(),
      body: { reason: 'ADVERTISEMENT', detail: `E2E 举报说明 ${state.runId}` },
    })
    expect(reported.status, '提交举报应 201').toBe(201)
    expect(reported.body.status).toBe('RECEIVED')
    const reportId = reported.body.reportId
    expect(reportId).toMatch(/^[0-9a-f-]{36}$/)

    // 2) 校管在举报裁决队列找到本案并「认定成立」。
    await installSession(page, admin.accessToken)
    const initialList = page.waitForResponse(res =>
      res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/reports' && res.status() === 200)
    await page.goto('/v2/reports')
    await initialList
    await expect(page.locator('.v2-report-review__table')).toBeVisible()
    const row = page.locator('.el-table__row').filter({ hasText: reportId }).first()
    await expect(row, '刚提交的同校举报必须出现在待裁决队列中').toBeVisible()
    await expect(row).toContainText('垃圾广告')
    await row.getByRole('button', { name: '认定成立', exact: true }).click()

    const dialog = page.locator('.el-dialog:visible')
    await expect(dialog).toBeVisible()
    await expect(dialog).toContainText(reportId)
    // 必填理由：少于 2 字符应被前端拦下且不发裁决请求。
    let decisionRequests = 0
    page.on('request', req => {
      if (req.method() === 'POST' && new URL(req.url()).pathname.endsWith(`/api/v2/admin/reports/${reportId}/decision`)) {
        decisionRequests += 1
      }
    })
    await dialog.locator('textarea').fill('x')
    await dialog.getByRole('button', { name: '确认裁决', exact: true }).click()
    await expect(page.locator('.el-message').last()).toContainText('裁决理由至少 2 个字符')
    expect(decisionRequests, '过短理由不得触达裁决接口').toBe(0)

    await dialog.locator('textarea').fill('E2E 裁决：广告引流成立，依据截图与正文')
    const decisionPromise = page.waitForResponse(res =>
      res.request().method() === 'POST'
      && new URL(res.url()).pathname === `/api/v2/admin/reports/${reportId}/decision`)
    const reloadPromise = page.waitForResponse(res =>
      res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/reports' && res.status() === 200)
    await dialog.getByRole('button', { name: '确认裁决', exact: true }).click()
    const decision = await decisionPromise
    expect(decision.status(), '裁决应 200').toBe(200)
    const receipt = (await decision.json()) as { action: string; state: string; auditLogId?: string }
    expect(receipt.action, '认定成立的动作码').toBe('REPORT_UPHELD')
    expect(receipt.state).toBe('APPLIED')
    expect(receipt.auditLogId, '裁决回执必须带审计行 ID').toMatch(/^[0-9a-f-]{36}$/)
    await reloadPromise

    // 3) 出队回读：表格里不再有本案；API 队列里也不再有这张待裁决单。
    await expect(page.locator('.el-table__row').filter({ hasText: reportId })).toHaveCount(0)
    await expect(page.locator('.v2-report-review__table')).not.toContainText(reportId)
    const queue = await apiGet<CursorPage<{ id: string }>>('/api/v2/admin/reports?limit=50', { token: admin.accessToken })
    expect(queue.status).toBe(200)
    expect(queue.body.items.map(item => item.id), '已裁决举报单不得留在待裁决队列').not.toContain(reportId)
  })
})
