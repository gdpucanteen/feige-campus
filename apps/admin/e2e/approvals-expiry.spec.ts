import { randomUUID } from 'node:crypto'
import { expect, test, type Browser } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiSend, mysqlExec, readState, uuidv7 } from './support/e2e-env'

interface ApprovalView {
  id: string
  state: string
  approvedCount: number
  requiredApprovals: number
  expiresAt: string
  decisions: unknown[]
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
 * 14.3 资金审批：过期单的读路径收敛、UI 不可复核与写路径 409。
 *  - 申请人 `adminA` 发起 ¥100 FORCE_REFUND 合成单（201 PENDING）；
 *  - 夹具只把该单 `expires_at` 改到过去 1 小时（生产代码读路径会 expireStale）；
 *  - 复核人读详情/列表：state 收敛为 EXPIRED，approvedCount 不变、无表决；UI 行显示“已过期”且不渲染通过/驳回按钮；
 *  - 即使绕过 UI 直接 POST decisions 也返回 409（过期不可复核），随后详情仍 EXPIRED、无 decisions。
 * 不执行任何资金动作；单不删除（过期合成行留着无副作用）。
 */
test('审批单到期：读路径落 EXPIRED、UI 无复核按钮、直接复核 409', async ({ browser, baseURL }) => {
  const state = readState()
  const applicant = state.accounts.adminA
  const reviewer = state.accounts.approver
  const targetId = uuidv7()
  const targetTail = targetId.slice(-8)

  const created = await apiSend<ApprovalView>('POST', '/api/v2/admin/approvals', {
    token: applicant.accessToken,
    idempotencyKey: randomUUID(),
    body: {
      action: 'FORCE_REFUND',
      targetType: 'SECONDHAND_ORDER',
      targetId,
      amountMinor: 10_000,
      currency: 'CNY',
      reason: `E2E 过期单：对订单 ${targetTail} 申请强制退款`,
    },
  })
  expect(created.status, '发起审批单应 201').toBe(201)
  expect(created.body.state).toBe('PENDING')

  // 只把这一张合成单的到期时间改到过去（UTC 列与读取口径一致），其余字段保持原样。
  const affected = mysqlExec(
    `UPDATE operation_approval SET expires_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 HOUR) `
    + `WHERE id = UUID_TO_BIN('${created.body.id}', 0); SELECT ROW_COUNT();`,
  )
  expect(affected, '过期夹具应只改到本测试创建的那张合成单').toBe('1')

  // 写路径/读路径都在服务端判定；先读详情确认惰性收敛。
  const expiredDetail = await apiGet<ApprovalView>(`/api/v2/admin/approvals/${created.body.id}`, {
    token: applicant.accessToken,
  })
  expect(expiredDetail.status).toBe(200)
  expect(expiredDetail.body.state, '到期的 PENDING 单在读路径应收敛为 EXPIRED').toBe('EXPIRED')
  expect(expiredDetail.body.approvedCount).toBe(0)
  expect(expiredDetail.body.decisions).toHaveLength(0)
  expect(Date.parse(expiredDetail.body.expiresAt), 'expiresAt 必须是过去时刻').toBeLessThan(Date.now())

  // 过期状态可在列表按 state=EXPIRED 过滤到（同一收敛路径）。
  const expiredList = await apiGet<{ items: Array<{ id: string; state: string }> }>(
    '/api/v2/admin/approvals?state=EXPIRED&limit=50', { token: applicant.accessToken })
  expect(expiredList.status).toBe(200)
  expect(expiredList.body.items.some(item => item.id === created.body.id && item.state === 'EXPIRED'),
    'EXPIRED 过滤应能查到本单').toBe(true)

  // UI：复核人看到“已过期”，行内不渲染通过/驳回按钮。
  const asReviewer = await openApprovalsAs(browser, baseURL!, reviewer.accessToken)
  try {
    const row = asReviewer.page.locator('.el-table__row').filter({ hasText: targetTail }).first()
    await expect(row, `审批队列应列出目标 …${targetTail}`).toBeVisible()
    await expect(row).toContainText('已过期')
    await expect(row.getByRole('button', { name: '通过', exact: true })).toHaveCount(0)
    await expect(row.getByRole('button', { name: '驳回', exact: true })).toHaveCount(0)
  } finally {
    await asReviewer.context.close()
  }

  // 写路径守卫：绕过 UI 直接提交复核也必须 409，且不落表决、不再推进状态。
  const direct = await apiSend<{ code?: string; message?: string; httpStatus?: number }>(
    'POST', `/api/v2/admin/approvals/${created.body.id}/decisions`, {
      token: reviewer.accessToken,
      idempotencyKey: randomUUID(),
      body: { decision: 'APPROVE', comment: 'E2E 过期单不应被复核' },
    })
  expect(direct.status, '过期单直接复核必须 409').toBe(409)
  expect(direct.body.message ?? '', '拒绝文案应指明已过期').toContain('过期')
  const finalDetail = await apiGet<ApprovalView>(`/api/v2/admin/approvals/${created.body.id}`, {
    token: applicant.accessToken,
  })
  expect(finalDetail.status).toBe(200)
  expect(finalDetail.body.state).toBe('EXPIRED')
  expect(finalDetail.body.approvedCount).toBe(0)
  expect(finalDetail.body.decisions).toHaveLength(0)
})
