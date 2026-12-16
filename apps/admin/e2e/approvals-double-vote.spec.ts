import { randomUUID } from 'node:crypto'
import { expect, test, type Browser, type Page } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiLogin, apiSend, readState, uuidv7 } from './support/e2e-env'

interface ApprovalView {
  id: string
  state: string
  requiredApprovals: number
  approvedCount: number
  decisions: Array<{ actorId: string; decision: string }>
}

async function openApprovalsAs(browser: Browser, baseURL: string, accessToken: string) {
  const context = await browser.newContext({ baseURL, locale: 'zh-CN', timezoneId: 'Asia/Shanghai' })
  const page = await context.newPage()
  await installSession(page, accessToken)
  const listReady = page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/approvals' && res.status() === 200)
  await page.goto('/v2/approvals')
  await listReady
  await expect(page.locator('.v2-approvals__table')).toBeVisible()
  return { context, page }
}

async function createApproval(token: string, targetId: string, amountMinor: number, reason: string): Promise<ApprovalView> {
  const created = await apiSend<ApprovalView>('POST', '/api/v2/admin/approvals', {
    token,
    idempotencyKey: randomUUID(),
    body: {
      action: 'FORCE_REFUND',
      targetType: 'SECONDHAND_ORDER',
      targetId,
      amountMinor,
      currency: 'CNY',
      reason,
    },
  })
  expect(created.status, '发起审批单应 201').toBe(201)
  expect(created.body.state).toBe('PENDING')
  return created.body
}

async function decide(
  page: Page,
  targetTail: string,
  kind: 'APPROVE' | 'REJECT',
  comment: string,
) {
  const row = page.locator('.el-table__row').filter({ hasText: targetTail }).first()
  await expect(row, `待复核队列应有目标 …${targetTail}`).toBeVisible()
  await row.getByRole('button', { name: kind === 'APPROVE' ? '通过' : '驳回', exact: true }).click()
  const dialog = page.locator('.el-dialog:visible')
  await expect(dialog).toBeVisible()
  await expect(dialog).toContainText(kind === 'APPROVE' ? '复核通过' : '驳回审批')
  await dialog.locator('textarea').fill(comment)
  const decided = page.waitForResponse(res =>
    res.request().method() === 'POST' && new URL(res.url()).pathname.endsWith('/decisions'))
  const listReload = page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/approvals' && res.status() === 200)
  await dialog.getByRole('button', { name: kind === 'APPROVE' ? '通过' : '驳回', exact: true }).click()
  const response = await decided
  expect(response.status(), `${kind} 应 200`).toBe(200)
  await listReload
  return response
}

/**
 * 14.3 资金审批：双票门槛与驳回分支（审批中心，真实接口 + 浏览器）。
 *  - ¥1000（100000 分）审批单 requiredApprovals=2：第一名同校校管在 UI 通过后仍 PENDING（1/2），
 *    第二名不同同校校管在 UI 通过后才 APPROVED（2/2，两名表决人）；
 *  - 另一张单由同校校管在 UI「驳回」→ REJECTED（0 票），复核意见落库；
 *  - 申请人自审被拒、单票通过、跨校 404 已由 approvals-funds.spec 覆盖。
 */
test.describe('14.3 PC 审批中心：双票门槛与驳回', () => {
  test('¥1000 需两票：1/2 仍待复核，第二人通过才 2/2 APPROVED；驳回分支落 REJECTED', async ({ browser, baseURL }) => {
    const state = readState()
    const applicant = state.accounts.adminA
    const approver1 = state.accounts.approver
    const approver2 = state.accounts.approver2
    const approver2Session = await apiLogin(approver2.phone, `approver2-${state.runId}`)
    const approver1Id = approver1.accountId
    const approver2Id = approver2.accountId

    // 1) 两张单：A 为 ¥1000（双票门槛），B 为 ¥100（用于驳回分支）。
    const targetA = uuidv7()
    const targetB = uuidv7()
    const tailA = targetA.slice(-8)
    const tailB = targetB.slice(-8)
    const approvalA = await createApproval(applicant.accessToken, targetA, 100_000, `E2E 双票门槛：对订单 ${tailA} 申请强制退款`)
    expect(approvalA.requiredApprovals, '金额 ≥ ¥1000（100000 分）必须要求双人复核').toBe(2)
    expect(approvalA.approvedCount).toBe(0)
    const approvalB = await createApproval(applicant.accessToken, targetB, 10_000, `E2E 驳回分支：对订单 ${tailB} 申请强制退款`)
    expect(approvalB.requiredApprovals).toBe(1)

    // 2) 第一名复核人：A 通过 → 仍待复核 1/2；B 驳回 → 已驳回。
    const asFirst = await openApprovalsAs(browser, baseURL!, approver1.accessToken)
    try {
      await decide(asFirst.page, tailA, 'APPROVE', 'E2E 第一票：凭证齐全，同意退款')
      const rowA1 = asFirst.page.locator('.el-table__row').filter({ hasText: tailA }).first()
      await expect(rowA1).toContainText('待复核')
      await expect(rowA1).toContainText('1 / 2')

      await decide(asFirst.page, tailB, 'REJECT', 'E2E 驳回：证据不足，退款请求不成立')
      const rowB = asFirst.page.locator('.el-table__row').filter({ hasText: tailB }).first()
      await expect(rowB).toContainText('已驳回')
    } finally {
      await asFirst.context.close()
    }
    const afterFirst = await apiGet<ApprovalView>(`/api/v2/admin/approvals/${approvalA.id}`, { token: applicant.accessToken })
    expect(afterFirst.status).toBe(200)
    expect(afterFirst.body.state, '一票未达双票门槛，不能 APPROVED').toBe('PENDING')
    expect(afterFirst.body.approvedCount).toBe(1)
    expect(afterFirst.body.requiredApprovals).toBe(2)
    expect(afterFirst.body.decisions).toHaveLength(1)
    expect(afterFirst.body.decisions[0]).toMatchObject({ actorId: approver1Id, decision: 'APPROVE' })

    const rejectedB = await apiGet<ApprovalView>(`/api/v2/admin/approvals/${approvalB.id}`, { token: applicant.accessToken })
    expect(rejectedB.status).toBe(200)
    expect(rejectedB.body.state, '任一驳回立即 REJECTED').toBe('REJECTED')
    expect(rejectedB.body.approvedCount).toBe(0)
    expect(rejectedB.body.decisions).toHaveLength(1)
    expect(rejectedB.body.decisions[0]).toMatchObject({ actorId: approver1Id, decision: 'REJECT' })

    // 3) 第二名不同的同校校管在 UI 通过 → 达标 2/2，APPROVED，两名表决人。
    const asSecond = await openApprovalsAs(browser, baseURL!, approver2Session.accessToken)
    try {
      await decide(asSecond.page, tailA, 'APPROVE', 'E2E 第二票：同意，达到双人复核门槛')
      const rowA2 = asSecond.page.locator('.el-table__row').filter({ hasText: tailA }).first()
      await expect(rowA2).toContainText('已通过')
      await expect(rowA2).toContainText('2 / 2')
    } finally {
      await asSecond.context.close()
    }
    const finalA = await apiGet<ApprovalView>(`/api/v2/admin/approvals/${approvalA.id}`, { token: applicant.accessToken })
    expect(finalA.status).toBe(200)
    expect(finalA.body.state).toBe('APPROVED')
    expect(finalA.body.approvedCount).toBe(2)
    expect(finalA.body.requiredApprovals).toBe(2)
    expect(finalA.body.decisions).toHaveLength(2)
    const voters = finalA.body.decisions.map(entry => entry.actorId).sort()
    expect(voters).toEqual([approver1Id, approver2Id].sort())
    expect(finalA.body.decisions.every(entry => entry.decision === 'APPROVE')).toBe(true)
  })
})
