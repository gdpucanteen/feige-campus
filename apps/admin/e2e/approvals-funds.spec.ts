import { randomUUID } from 'node:crypto'
import { expect, test, type Browser } from '@playwright/test'
import { installSession } from './support/browser'
import {
  apiGet,
  apiSend,
  readState,
  uuidv7,
  type AdminUserRow,
} from './support/e2e-env'

interface ApprovalView {
  id: string
  state: string
  action: string
  targetType: string
  targetId: string
  amountMinor?: number
  requiredApprovals: number
  approvedCount: number
  decisions: Array<{ actorId: string; decision: string; comment?: string }>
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

/**
 * 14.3 资金审批（审批中心，真实接口 + 浏览器）：
 *  - 同校第二位管理员才可复核；申请人自己在 UI 点「通过」被服务端 409 拦下，单据保持 PENDING 且无表决行；
 *  - 另一位同校校管在 UI 完成复核 → 200 → 单据 APPROVED、approvedCount=1/1、decision 记在复核人名下；
 *  - 乙校校管读这张审批单返回 404（跨校同形拒绝，沿用既有真实接口证据口径）。
 *
 * 金额取 10000 分（¥100）走单票门槛；双票门槛（≥100000 分需 2 票）沿用
 * `audit-evidence/2026-12-16-campus-live-two-school-and-alerting.md` §3.2 的真实接口实测。
 */
test.describe('14.3 PC 审批中心与资金复核', () => {
  test('申请人自审 409、同校另一校管 UI 复核通过、跨校读 404', async ({ browser, baseURL }) => {
    const state = readState()
    const applicant = state.accounts.adminA
    const otherSchoolAdmin = state.accounts.adminB
    const targetId = uuidv7()
    const targetTail = targetId.slice(-8)
    const reasonText = `E2E 审批中心验收：对订单 ${targetTail} 申请强制退款（合成数据）`

    // 1) 另一位同校校管：由 globalSetup 统一准备并登录（申请人与复核人不得同人）。
    const approver = state.accounts.approver
    const approverId = approver.accountId

    // 2) 申请人发起一张 ¥100（单票门槛）的 FORCE_REFUND 审批单——只登记意图，不执行资金动作。
    const created = await apiSend<ApprovalView>('POST', '/api/v2/admin/approvals', {
      token: applicant.accessToken,
      idempotencyKey: randomUUID(),
      body: {
        action: 'FORCE_REFUND',
        targetType: 'SECONDHAND_ORDER',
        targetId,
        amountMinor: 10_000,
        currency: 'CNY',
        reason: reasonText,
      },
    })
    expect(created.status, '发起审批单应 201').toBe(201)
    const approvalId = created.body.id
    expect(created.body.state).toBe('PENDING')
    expect(created.body.requiredApprovals, '¥100 属单票门槛').toBe(1)
    expect(created.body.approvedCount).toBe(0)

    // 3) 申请人自己在该浏览器的审批中心点「通过」：服务端 409（四眼原则），单据不变。
    const asApplicant = await openApprovalsAs(browser, baseURL!, applicant.accessToken)
    try {
      const ownRow = asApplicant.page.locator('.el-table__row').filter({ hasText: targetTail }).first()
      await expect(ownRow, '申请人应能在待复核队列看到自己发起的单').toBeVisible()
      await ownRow.getByRole('button', { name: '通过', exact: true }).click()
      const dialog = asApplicant.page.locator('.el-dialog:visible')
      await expect(dialog).toBeVisible()
      await expect(dialog).toContainText('复核通过')
      await dialog.locator('textarea').fill('自审尝试（应被服务端拒绝）')
      const selfAttempt = asApplicant.page.waitForResponse(res =>
        res.request().method() === 'POST'
        && new URL(res.url()).pathname === `/api/v2/admin/approvals/${approvalId}/decisions`)
      await dialog.getByRole('button', { name: '通过', exact: true }).click()
      const selfResponse = await selfAttempt
      expect(selfResponse.status(), '申请人复核自己的审批单必须 409').toBe(409)
      const selfError = (await selfResponse.json()) as { code: string; message?: string }
      expect(selfError.code).toBe('ADMIN_ACTION_REQUIRES_APPROVAL')
      // 复核失败在弹窗内就地展示错误（不关闭弹窗、不清空已填意见）。
      // 说明：同一错误码 ADMIN_ACTION_REQUIRES_APPROVAL 也被“订单强操作缺 approvalId”复用，
      // 前端统一文案是“强制动作需要审批单…”，并不逐字复述服务端的四眼原则；这里断言错误可见，
      // 服务端拒绝事实由 409 + code + 单据保持 PENDING 三项证明（观察项记在证据里）。
      const inlineError = dialog.locator('.v2-approvals__phase--error')
      await expect(inlineError).toBeVisible()
      expect((await inlineError.innerText()).trim().length).toBeGreaterThan(0)
    } finally {
      await asApplicant.context.close()
    }
    const afterSelf = await apiGet<ApprovalView>(`/api/v2/admin/approvals/${approvalId}`, { token: applicant.accessToken })
    expect(afterSelf.status).toBe(200)
    expect(afterSelf.body.state, '自审被拒后单据必须保持 PENDING').toBe('PENDING')
    expect(afterSelf.body.approvedCount).toBe(0)
    expect(afterSelf.body.decisions).toHaveLength(0)

    // 4) 另一位同校校管在 UI 复核通过：200，单据 APPROVED，票数 1/1，表决记录在复核人名下。
    const asApprover = await openApprovalsAs(browser, baseURL!, approver.accessToken)
    try {
      const row = asApprover.page.locator('.el-table__row').filter({ hasText: targetTail }).first()
      await expect(row, '另一位同校校管应看到待复核单').toBeVisible()
      await expect(row).toContainText('强制退款')
      await expect(row).toContainText('待复核')
      await row.getByRole('button', { name: '通过', exact: true }).click()
      const dialog = asApprover.page.locator('.el-dialog:visible')
      await expect(dialog).toBeVisible()
      const decisionPromise = asApprover.page.waitForResponse(res =>
        res.request().method() === 'POST'
        && new URL(res.url()).pathname === `/api/v2/admin/approvals/${approvalId}/decisions`)
      await dialog.locator('textarea').fill('E2E 复核意见：凭证与金额一致，同意强制退款')
      await dialog.getByRole('button', { name: '通过', exact: true }).click()
      const decision = await decisionPromise
      expect(decision.status(), '同校第二人复核应 200').toBe(200)
      // 复核后列表重新拉取；回到列表等待就绪，再回读详情与列表状态。
      await expect(asApprover.page.locator('.v2-approvals__table')).toContainText('已通过')
      const rowAfter = asApprover.page.locator('.el-table__row').filter({ hasText: targetTail }).first()
      await expect(rowAfter).toContainText('已通过')
      await expect(rowAfter).toContainText('1 / 1')
    } finally {
      await asApprover.context.close()
    }
    const decided = await apiGet<ApprovalView>(`/api/v2/admin/approvals/${approvalId}`, { token: applicant.accessToken })
    expect(decided.status).toBe(200)
    expect(decided.body.state).toBe('APPROVED')
    expect(decided.body.approvedCount).toBe(1)
    expect(decided.body.requiredApprovals).toBe(1)
    expect(decided.body.decisions).toHaveLength(1)
    expect(decided.body.decisions[0]).toMatchObject({ actorId: approverId, decision: 'APPROVE' })

    // 5) 跨校：乙校校管读这张甲校审批单 => 404（不是把单据内容回给乙校）。
    const cross = await apiGet<unknown>(`/api/v2/admin/approvals/${approvalId}`, { token: otherSchoolAdmin.accessToken })
    expect(cross.status, '乙校校管读甲校审批单必须 404').toBe(404)
    const crossList = await apiGet<{ items: ApprovalView[] }>('/api/v2/admin/approvals?limit=50', { token: otherSchoolAdmin.accessToken })
    expect(crossList.status).toBe(200)
    expect(crossList.body.items.map(item => item.id)).not.toContain(approvalId)

    // 乙校自己的用户列表里也不该出现甲校账号（与角色隔离用例互补）。
    const crossUsers = await apiGet<{ items: AdminUserRow[] }>(`/api/v2/admin/users?keyword=${encodeURIComponent(approver.nickname)}`, {
      token: otherSchoolAdmin.accessToken,
    })
    expect(crossUsers.status).toBe(200)
    expect(crossUsers.body.items).toHaveLength(0)
  })
})
