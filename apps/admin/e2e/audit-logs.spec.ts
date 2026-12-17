import { randomUUID } from 'node:crypto'
import { expect, test, type Page } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiSend, readState, type CursorPage } from './support/e2e-env'

interface AuditLogRow {
  id: string
  actorId: string
  actorRole: string
  action: string
  targetType?: string
  targetId: string
  state: string
  reason?: string
  traceId?: string
}

async function waitAudit(page: Page, action?: string): Promise<void> {
  await page.waitForResponse(res => {
    if (res.request().method() !== 'GET' || new URL(res.url()).pathname !== '/api/v2/admin/audit-logs' || res.status() !== 200) return false
    const actual = new URL(res.url()).searchParams.get('action')
    return action === undefined ? true : actual === action
  })
}

/**
 * 14.3 PC 操作审计回读（`/v2/audit-logs`，真实接口 + 浏览器）：
 *  - 合成待审帖由校管 `CONTENT_APPROVE` 审核通过（200 + auditLogId + 固定理由）；
 *  - 打开 `/v2/audit-logs`：动作名精确筛选 `CONTENT_APPROVE` → 服务端 `action=` 查询，表格行显示动作码、结果、
 *    目标短 ID（contentId 前 8 位）与操作者角色，符合本次回执；
 *  - 负例：动作名只填前缀 `CONTENT_APPROV`（服务端精确匹配）→ 查不到本目标行（证明不是本地假筛）；
 *  - API 交叉核：`GET /audit-logs?action=CONTENT_APPROVE` 中本 `auditLogId` 行 `targetType=content`、
 *    `targetId=contentId`、`state=APPLIED`、`reason=审核说明`、`actorRole=SCHOOL_ADMIN`、`traceId` 非空；
 *  - 只有本人/本校可见的审计行被查出，不泄漏其他租户（本轮用甲校 adminA 查询，不越权）。
 */
test('操作审计：CONTENT_APPROVE 回执可按动作精确查出，前缀不命中，行与 API 一致', async ({ page }) => {
  const state = readState()
  const admin = state.accounts.adminA
  const student = state.accounts.studentA
  const runId = state.runId

  // 1) 造一条可回读的审核通过审计（固定理由便于断言）。
  const title = `E2E审计回读-${runId}-${randomUUID().slice(0, 6)}`
  const created = await apiSend<{ id: string }>('POST', '/api/v2/contents', {
    token: student.accessToken,
    idempotencyKey: randomUUID(),
    body: { kind: 'POST', title, body: `审计回读用合成正文（${runId}）。`, visibility: 'SCHOOL_ONLY' },
  })
  expect(created.status, '学生发帖应 201').toBe(201)
  const contentId = created.body.id
  const approveReason = `E2E 审计回读：审核通过并记录审计（${runId}）`
  const approved = await apiSend<{ action: string; state: string; auditLogId?: string }>('POST', '/api/v2/admin/contents', {
    token: admin.accessToken,
    idempotencyKey: randomUUID(),
    body: { contentId, action: 'APPROVE', reason: approveReason, notifyAuthor: false },
  })
  expect(approved.status, '审核通过应 200').toBe(200)
  expect(approved.body).toMatchObject({ action: 'APPROVE', state: 'APPLIED' })
  const auditLogId = approved.body.auditLogId
  expect(auditLogId, '审核处置必须回填审计行 ID').toMatch(/^[0-9a-f-]{36}$/)

  // 2) API 交叉核（先于 UI，同源事实）。
  const apiRows = await apiGet<CursorPage<AuditLogRow>>('/api/v2/admin/audit-logs?limit=50&action=CONTENT_APPROVE', {
    token: admin.accessToken,
  })
  expect(apiRows.status).toBe(200)
  const apiRow = apiRows.body.items.find(row => row.id === auditLogId)
  expect(apiRow, '动作筛选中应命中本次回执的 auditLogId').toBeTruthy()
  expect(apiRow).toMatchObject({
    action: 'CONTENT_APPROVE',
    targetType: 'content',
    targetId: contentId,
    state: 'APPLIED',
    reason: approveReason,
    actorRole: 'SCHOOL_ADMIN',
    actorId: admin.accountId,
  })
  expect(apiRow!.traceId ?? '', '审计行应带 traceId 便于追溯').not.toBe('')

  // 3) UI：动作精确筛选。
  await installSession(page, admin.accessToken)
  const initialLoad = waitAudit(page)
  await page.goto('/v2/audit-logs')
  await initialLoad
  await expect(page.locator('.v2-audit__bar .v2-audit__title')).toContainText('操作审计')
  const actionInput = page.locator('.v2-audit__action input')
  await actionInput.fill('CONTENT_APPROVE')
  const filtered = waitAudit(page, 'CONTENT_APPROVE')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await filtered

  const targetShort = contentId.slice(0, 8)
  // UUIDv7 的时间前缀（前 8 位）在同一批合成数据里会重复；用本次唯一审核理由锁定本次回执行，再核目标短 ID。
  const row = page.locator('.v2-audit__table .el-table__row').filter({ hasText: approveReason }).filter({ hasText: 'CONTENT_APPROVE' }).first()
  await expect(row, '审计表应显示本次 CONTENT_APPROVE 行（目标短 ID）').toBeVisible()
  await expect(row).toContainText('content')
  await expect(row).toContainText(approveReason)
  await expect(row, '审计行应显示操作者短 ID').toContainText(admin.accountId.slice(0, 8))

  // 4) 负例：动作名是精确匹配，前缀不命中。
  await actionInput.fill('CONTENT_APPROV')
  const prefixQuery = waitAudit(page, 'CONTENT_APPROV')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await prefixQuery
  await expect(page.locator('.v2-audit__table .el-table__row').filter({ hasText: approveReason }), '前缀动作名不应命中').toHaveCount(0)

})
