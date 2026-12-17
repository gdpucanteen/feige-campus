import { createHmac, randomUUID } from 'node:crypto'
import { expect, test, type Page } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiLogin, apiSend, E2E_PASSWORD, readState, type CursorPage } from './support/e2e-env'

interface SanctionQueueItem {
  appealId: string
  sanctionId: string
  subjectId: string
  reason: string
  publicReason: string
  appealVersion: number
  sanctionVersion: number
  actionLabels: Array<{ label: string }>
}

const BASE32 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'

function base32Decode(input: string): Buffer {
  let bits = 0
  let value = 0
  const out: number[] = []
  for (const ch of input.replace(/=+$/, '').toUpperCase()) {
    const idx = BASE32.indexOf(ch)
    if (idx < 0) throw new Error(`非法 base32 字符: ${ch}`)
    value = (value << 5) | idx
    bits += 5
    if (bits >= 8) {
      bits -= 8
      out.push((value >>> bits) & 0xff)
    }
  }
  return Buffer.from(out)
}

function hotp(secret: Buffer, step: number): string {
  const counter = Buffer.alloc(8)
  counter.writeBigUInt64BE(BigInt(step))
  const digest = createHmac('sha1', secret).update(counter).digest()
  const offset = digest[digest.length - 1]! & 0x0f
  const binary = ((digest[offset]! & 0x7f) << 24)
    | ((digest[offset + 1]! & 0xff) << 16)
    | ((digest[offset + 2]! & 0xff) << 8)
    | (digest[offset + 3]! & 0xff)
  return String(binary % 1_000_000).padStart(6, '0')
}

/** 与台架 TotpCodes 相同语义的 RFC 6238 发码器（独立实现，不复用服务端类）：每取一次前进一个时间步。 */
class TotpCodes {
  private readonly secret: Buffer
  private nextStep = 0

  constructor(base32Secret: string) {
    this.secret = base32Decode(base32Secret)
  }

  async next(): Promise<string> {
    const current = Math.floor(Date.now() / 30_000)
    const step = Math.max(this.nextStep, current)
    // 服务端只容忍当前步 ±1；若发码器领先超过 1 步，等待墙钟走到可用窗口（与台架一致）。
    const deadline = Date.now() + 35_000
    while (Math.floor(Date.now() / 30_000) < step - 1) {
      if (Date.now() > deadline) throw new Error('等待 TOTP 时间步超时')
      await new Promise(resolve => setTimeout(resolve, 200))
    }
    this.nextStep = step + 1
    return hotp(this.secret, step)
  }
}

/** 用当前口令二次证明绑定 TOTP（/auth/mfa/enroll → /auth/mfa/verify），返回发码器。 */
async function bindTotp(token: string): Promise<TotpCodes> {
  const enroll = await apiSend<{ challengeId: string; provisioningUri: string }>('POST', '/api/v2/auth/mfa/enroll', {
    token,
    idempotencyKey: randomUUID(),
    body: { method: 'TOTP', currentPassword: E2E_PASSWORD },
  })
  expect(enroll.status, 'MFA enroll challenge 应成功').toBe(200)
  expect(enroll.body.challengeId).toMatch(/^[0-9a-f-]{36}$/)
  const uri = new URL(enroll.body.provisioningUri)
  const secret = uri.searchParams.get('secret')
  expect(secret, 'provisioningUri 应携带 base32 secret').toBeTruthy()
  const codes = new TotpCodes(secret!)
  const verified = await apiSend<unknown>('POST', '/api/v2/auth/mfa/verify', {
    token,
    idempotencyKey: randomUUID(),
    body: { method: 'TOTP', challengeId: enroll.body.challengeId, code: await codes.next() },
  })
  expect(verified.status, 'MFA verify 绑定应成功').toBe(200)
  return codes
}

async function waitSanctionQueue(page: Page): Promise<void> {
  await page.waitForResponse(res =>
    res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/admin/sanction-appeals' && res.status() === 200)
}

async function findQueueItem(token: string, sanctionId: string): Promise<SanctionQueueItem | undefined> {
  const response = await apiGet<CursorPage<SanctionQueueItem>>('/api/v2/admin/sanction-appeals?limit=100', { token })
  expect(response.status).toBe(200)
  return response.body.items.find(item => item.sanctionId === sanctionId)
}

/**
 * 14.3 校级处分申诉（`/v2/sanction-appeals`，真实接口 + 浏览器 + TOTP MFA）：
 *  - MFA 绑定：对 `approver`（下处分）与 `approver2`（独立复核）分别用当前口令 enroll → verify 绑定 TOTP；
 *  - `approver` 用 OTP 给 `studentA` 下合成处分（动作 forum.post.normal，公开理由可读、内部证据/案号不公开）；
 *    学生 `POST /api/v2/me/sanctions/{id}/appeals` 提交 OPEN 申诉；
 *  - 权限/跨校：学生读管理队列 403/裁决 403；乙校校管裁决 404；`approver2` 裁决缺 OTP → 403 AUTH_MFA_REQUIRED；
 *  - 队列行仅含公开理由与本人陈述（不含 internalEvidence/caseReference）；
 *  - 浏览器：`approver2` 打开 `/v2/sanction-appeals`，行核对申诉人短 ID/动作标签/处分理由/申诉陈述；
 *    点「采纳并解除」→ 短理由前端拦截（0 请求）→ 合法理由 + OTP → POST decision 200：UPHELD、两个版本各 +1，
 *    出队；学生本人处分列表显示 appealStatus=UPHELD、appealReviewReason=理由、active=false（处分解除）。
 */
test('校级处分申诉：MFA 绑定、下处分→学生申诉→独立校管浏览器采纳解除（含越权/跨校/缺 OTP 守卫）', async ({ page }) => {
  const state = readState()
  const runId = state.runId
  const creator = state.accounts.approver
  const reviewer = state.accounts.approver2
  const subject = state.accounts.studentA
  const otherSchoolAdmin = state.accounts.adminB
  const reviewerSession = await apiLogin(reviewer.phone, `sanction-reviewer-${runId}`)
  const reviewerToken = reviewerSession.accessToken

  // 两个管理员各自绑定 TOTP（独立发码器，避免跨账号 replay 窗口）。
  const creatorCodes = await bindTotp(creator.accessToken)
  const reviewerCodes = await bindTotp(reviewerToken)

  // 1) approver 用 OTP 下合成处分（仅限制论坛普通发帖，公开理由与内部证据分离）。
  const publicReason = `E2E 合成处分：限制论坛发帖（${runId}）`
  const internalEvidence = `private-internal-evidence-${runId}`
  const caseReference = `private-case-ref-${runId}`
  const created = await apiSend<{ sanctionId: string }>('POST', `/api/v2/admin/users/${subject.accountId}/sanctions`, {
    token: creator.accessToken,
    idempotencyKey: randomUUID(),
    body: {
      sourceType: 'ADMIN_USER_DIRECTORY',
      sourceId: subject.accountId,
      sourceRole: 'SUBJECT',
      startsAt: new Date(Date.now() - 2000).toISOString(),
      publicReason,
      internalEvidence,
      caseReference,
      otpCode: await creatorCodes.next(),
      actions: ['forum.post.normal'],
    },
  })
  expect(created.status, '带 MFA OTP 下处分应 201').toBe(201)
  const sanctionId = created.body.sanctionId
  expect(sanctionId).toMatch(/^[0-9a-f-]{36}$/)

  // 2) 学生提交申诉（OPEN）。
  const appealReason = `E2E 处分申诉：限制发帖影响正常交流，请复核（${runId}）`
  const submitted = await apiSend<unknown>('POST', `/api/v2/me/sanctions/${sanctionId}/appeals`, {
    token: subject.accessToken,
    idempotencyKey: randomUUID(),
    body: { reason: appealReason },
  })
  expect(submitted.status, '学生提交处分申诉应 201').toBe(201)
  const mineBefore = await apiGet<{ items: Array<{ sanctionId?: string; id?: string; appealStatus: string; active: boolean }> }>(
    '/api/v2/me/sanctions', { token: subject.accessToken })
  expect(mineBefore.status).toBe(200)
  const subjectSanction = mineBefore.body.items.find(item => (item.sanctionId ?? item.id) === sanctionId)
  expect(subjectSanction, '本人处分列表应可看到该合成处分').toBeTruthy()
  expect(subjectSanction!.appealStatus).toBe('OPEN')

  // 3) 队列/权限/跨校/缺 MFA 守卫（均在任何修改前）。
  const creatorQueue = await apiGet<CursorPage<SanctionQueueItem>>('/api/v2/admin/sanction-appeals?limit=100', { token: creator.accessToken })
  expect(creatorQueue.status, '持有处分权限的校管可读申诉队列').toBe(200)
  const item = creatorQueue.body.items.find(row => row.sanctionId === sanctionId)
  expect(item, '新 OPEN 申诉应出现于本校本校队列').toBeTruthy()
  expect(item!.reason).toBe(appealReason)
  expect(item!.publicReason).toBe(publicReason)
  expect(item!.actionLabels.map(label => label.label).join('、'), '队列应带限制动作标签').not.toBe('')
  const queueText = JSON.stringify(creatorQueue.body)
  expect(queueText, '队列/裁决视图不得泄露内部证据').not.toContain(internalEvidence)
  expect(queueText, '队列/裁决视图不得泄露案号').not.toContain(caseReference)

  const studentQueue = await apiGet<unknown>('/api/v2/admin/sanction-appeals?limit=20', { token: subject.accessToken })
  expect(studentQueue.status, '学生读管理申诉队列应 403').toBe(403)
  const decisionBase = {
    expectedAppealVersion: item!.appealVersion,
    expectedSanctionVersion: item!.sanctionVersion,
    uphold: true,
    reviewReason: 'E2E 越权/守卫路径，不应生效',
  }
  const studentDecide = await apiSend<unknown>('POST', `/api/v2/admin/sanction-appeals/${item!.appealId}/decision`, {
    token: subject.accessToken, idempotencyKey: randomUUID(), body: decisionBase,
  })
  expect(studentDecide.status, '学生不能裁决处分申诉（403）').toBe(403)
  const crossSchoolDecide = await apiSend<unknown>('POST', `/api/v2/admin/sanction-appeals/${item!.appealId}/decision`, {
    token: otherSchoolAdmin.accessToken, idempotencyKey: randomUUID(), body: decisionBase,
  })
  expect(crossSchoolDecide.status, '乙校校管裁决甲校申诉应 404').toBe(404)
  const missingMfa = await apiSend<{ code?: string }>('POST', `/api/v2/admin/sanction-appeals/${item!.appealId}/decision`, {
    token: reviewerToken, idempotencyKey: randomUUID(), body: decisionBase,
  })
  expect(missingMfa.status, '已绑定 MFA 的复核人缺 OTP 裁决应 403').toBe(403)
  expect(missingMfa.body.code).toBe('AUTH_MFA_REQUIRED')
  // 守卫请求都不应改变 OPEN 状态/版本。
  const stillOpen = await findQueueItem(reviewerToken, sanctionId)
  expect(stillOpen, '守卫失败后申诉仍应在队列').toBeTruthy()
  expect(stillOpen!.appealVersion).toBe(item!.appealVersion)
  expect(stillOpen!.sanctionVersion).toBe(item!.sanctionVersion)

  // 4) 浏览器：独立复核人 approver2 裁决（采纳并解除）。
  await installSession(page, reviewerToken)
  const firstLoad = waitSanctionQueue(page)
  await page.goto('/v2/sanction-appeals')
  await firstLoad
  await expect(page.locator('.v2-sanction-appeals__title')).toContainText('校级处分申诉')
  const row = page.locator('.v2-sanction-appeals__table .el-table__row').filter({ hasText: appealReason }).first()
  await expect(row, '申诉行应出现在本校待裁决队列').toBeVisible()
  await expect(row).toContainText(publicReason)
  await expect(row).toContainText(subject.accountId.slice(0, 8))
  await expect(row.locator('button[data-test="appeal-uphold"]')).toBeVisible()
  await row.locator('button[data-test="appeal-uphold"]').click()

  const dialog = page.locator('.el-dialog:visible')
  await expect(dialog).toBeVisible()
  await expect(dialog).toContainText('采纳并解除')
  await expect(dialog).toContainText(publicReason)
  await expect(dialog).toContainText(appealReason)

  let decisionRequests = 0
  page.on('request', req => {
    if (req.method() === 'POST' && new URL(req.url()).pathname === `/api/v2/admin/sanction-appeals/${item!.appealId}/decision`) {
      decisionRequests += 1
    }
  })
  await dialog.locator('textarea').fill('x')
  await dialog.locator('input').last().fill('000000')
  await dialog.locator('[data-test="appeal-confirm"]').click()
  await expect(page.locator('.el-message').last()).toContainText('裁决理由至少填写 2 个字符')
  expect(decisionRequests, '过短裁决理由不得触发裁决接口').toBe(0)

  const reviewReason = `E2E 采纳申诉：限制发帖缺少必要依据，解除处分（${runId}）`
  await dialog.locator('textarea').fill(reviewReason)
  await dialog.locator('input').last().fill(await reviewerCodes.next())
  const decisionPost = page.waitForResponse(res =>
    res.request().method() === 'POST' && new URL(res.url()).pathname === `/api/v2/admin/sanction-appeals/${item!.appealId}/decision`)
  const listAfter = waitSanctionQueue(page)
  await dialog.locator('[data-test="appeal-confirm"]').click()
  const decisionRes = await decisionPost
  expect(decisionRes.status(), '带 OTP 的采纳裁决应 200').toBe(200)
  const receipt = (await decisionRes.json()) as {
    status?: string; reason?: string; reviewReason?: string; revokedAt?: string | null
    appealVersion?: number; sanctionVersion?: number; auditLogId?: string
  }
  // 回执形状与台架 HTTP 用例一致（AdminSchoolSanctionAppeal 视图）：status=UPHELD、裁决理由、revokedAt 落值。
  expect(receipt.status, '采纳裁决回执状态').toBe('UPHELD')
  expect(receipt.reviewReason ?? receipt.reason ?? '', '回执应带回裁决理由').toContain('E2E 采纳申诉')
  expect(receipt.revokedAt ?? '', '采纳解除后处分应记录解除时刻').not.toBe('')
  await listAfter
  await expect(page.locator('.v2-sanction-appeals__table .el-table__row').filter({ hasText: appealReason }), '已裁申诉应离开队列').toHaveCount(0)

  // 5) 终态/本人回读：申诉 UPHELD、处分解除（active=false）。
  const afterQueue = await apiGet<CursorPage<SanctionQueueItem>>('/api/v2/admin/sanction-appeals?limit=100', { token: reviewerToken })
  expect(afterQueue.body.items.some(row => row.sanctionId === sanctionId), '队列不得残留已裁申诉').toBe(false)
  const mineAfter = await apiGet<{ items: Array<Record<string, unknown>> }>('/api/v2/me/sanctions', { token: subject.accessToken })
  expect(mineAfter.status).toBe(200)
  const finalItem = mineAfter.body.items.find(i => (i.sanctionId ?? i.id) === sanctionId)
  expect(finalItem, '本人处分记录仍在（历史可查）').toBeTruthy()
  expect(finalItem).toMatchObject({
    appealStatus: 'UPHELD',
    appealReviewReason: reviewReason,
    active: false,
  })
  const finalText = JSON.stringify(finalItem)
  expect(finalText, '本人视图也不得泄露内部证据/案号').not.toContain(internalEvidence)
  expect(finalText).not.toContain(caseReference)

  // 6) 驳回分支：第二张合成处分→申诉→同一独立复核人 UI「驳回申诉」+ OTP → REJECTED 且处分继续生效。
  const publicReason2 = `E2E 合成处分（第二单）：限制论坛发帖（${runId}）`
  const created2 = await apiSend<{ sanctionId: string }>('POST', `/api/v2/admin/users/${subject.accountId}/sanctions`, {
    token: creator.accessToken,
    idempotencyKey: randomUUID(),
    body: {
      sourceType: 'ADMIN_USER_DIRECTORY',
      sourceId: subject.accountId,
      sourceRole: 'SUBJECT',
      startsAt: new Date(Date.now() - 2000).toISOString(),
      publicReason: publicReason2,
      internalEvidence: `private-internal-evidence-2-${runId}`,
      caseReference: `private-case-ref-2-${runId}`,
      otpCode: await creatorCodes.next(),
      actions: ['forum.post.normal'],
    },
  })
  expect(created2.status, '带 OTP 下第二张合成处分应 201').toBe(201)
  const sanctionId2 = created2.body.sanctionId
  const appealReason2 = `E2E 第二次处分申诉：限制发帖偏重，申请复核（${runId}）`
  const submitted2 = await apiSend<unknown>('POST', `/api/v2/me/sanctions/${sanctionId2}/appeals`, {
    token: subject.accessToken,
    idempotencyKey: randomUUID(),
    body: { reason: appealReason2 },
  })
  expect(submitted2.status, '学生提交第二张处分申诉应 201').toBe(201)
  const item2 = await findQueueItem(reviewerToken, sanctionId2)
  expect(item2, '第二张 OPEN 申诉应进入队列').toBeTruthy()

  const reload2 = waitSanctionQueue(page)
  await page.reload()
  await reload2
  const row2 = page.locator('.v2-sanction-appeals__table .el-table__row').filter({ hasText: appealReason2 }).first()
  await expect(row2, '驳回分支的申诉行应可见').toBeVisible()
  await row2.locator('button[data-test="appeal-reject"]').click()
  const rejectDialog = page.locator('.el-dialog:visible')
  await expect(rejectDialog).toContainText('驳回申诉')
  await expect(rejectDialog).toContainText(publicReason2)
  const rejectReason = `E2E 驳回申诉：处分依据充分，维持原处分（${runId}）`
  await rejectDialog.locator('textarea').fill(rejectReason)
  await rejectDialog.locator('input').last().fill(await reviewerCodes.next())
  const rejectPost = page.waitForResponse(res =>
    res.request().method() === 'POST' && new URL(res.url()).pathname === `/api/v2/admin/sanction-appeals/${item2!.appealId}/decision`)
  const listAfterReject = waitSanctionQueue(page)
  await rejectDialog.locator('[data-test="appeal-confirm"]').click()
  const rejectRes = await rejectPost
  expect(rejectRes.status(), '带 OTP 的驳回裁决应 200').toBe(200)
  const rejectReceipt = (await rejectRes.json()) as { status?: string; reason?: string; reviewReason?: string; revokedAt?: string | null }
  expect(rejectReceipt.status, '驳回回执应标 REJECTED').toBe('REJECTED')
  expect(rejectReceipt.revokedAt ?? null, '驳回后处分不应被解除（无 revokedAt）').toBeNull()
  await listAfterReject
  await expect(page.locator('.v2-sanction-appeals__table .el-table__row').filter({ hasText: appealReason2 }), '已驳回申诉应离开队列').toHaveCount(0)
  expect((await findQueueItem(reviewerToken, sanctionId2)), '队列不得残留已驳回申诉').toBeFalsy()
  const mineAfter2 = await apiGet<{ items: Array<Record<string, unknown>> }>('/api/v2/me/sanctions', { token: subject.accessToken })
  const finalItem2 = mineAfter2.body.items.find(i => (i.sanctionId ?? i.id) === sanctionId2)
  expect(finalItem2, '第二张处分本人记录仍在').toBeTruthy()
  expect(finalItem2).toMatchObject({ appealStatus: 'REJECTED', appealReviewReason: rejectReason, active: true })
})
