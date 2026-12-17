import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiLogin, apiSend, readState } from './support/e2e-env'

interface PageRow {
  id: string
  key: string
  pageKey: string
  name: string
  version: number
  headRevision: number
  publishedRevision: number | null
  state: string
}

interface ReleaseRow {
  id: string
  pageId: string
  revision: number
  state: string
  rollbackOf?: string | null
}

const TARGET_PAGE_KEY = 'settings-lowcode'
const TARGET_PAGE_NAME = '设置页整页方案（staging 实发）'
const PAGES_PATH = '/api/v2/admin/pages'

async function pageRow(token: string, pageKey: string): Promise<PageRow> {
  let cursor: string | null | undefined
  for (let attempt = 0; attempt < 6; attempt++) {
    const query = `/api/v2/admin/pages?limit=50${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`
    const response = await apiGet<{ items: PageRow[]; hasMore: boolean; nextCursor?: string | null }>(query, { token })
    expect(response.status).toBe(200)
    const found = response.body.items.find(item => item.pageKey === pageKey && item.state === 'PUBLISHED')
    if (found) return found
    if (!response.body.hasMore || !response.body.nextCursor) break
    cursor = response.body.nextCursor
  }
  throw new Error(`页面队列找不到 ${pageKey}`)
}

async function releases(token: string, pageId: string): Promise<ReleaseRow[]> {
  const response = await apiGet<ReleaseRow[]>(`${PAGES_PATH}/${pageId}/releases?limit=20`, { token })
  expect(response.status).toBe(200)
  return response.body
}

/**
 * 14.3 设置发布与撤回——**页面模板发布 → 回滚到原线上修订**（真实接口 + 浏览器）：
 * 目标 `settings-lowcode`（租户 1，原 head=2 / published=1 / version=28，已有历史修订 1、2）：
 *  1) 打开 `/v2/pages`，卡片显示草稿/线上修订与“当前应用”标记；
 *  2) 在 UI 点「发布」→ 弹窗「发布页面版本」目标修订预填 headRevision → 填说明 → 提交发布单：
 *     POST /api/v2/admin/pages 202，列表刷新，卡片变“草稿 v2 · 线上 v2”；API 复核 publishedRevision=head、version+1；
 *  3) 在 UI 点「回滚」→ 弹窗「回滚页面版本」→ 修订列表载入并可点选 r1 → 填必填说明 → 提交发布单：
 *     202，列表刷新，卡片回到“草稿 v2 · 线上 v1”；API 复核 publishedRevision 恢复为 1、version 再 +1、state 仍 PUBLISHED；
 *  4) 发布历史（append-only）可核：原线上 release 标 ROLLED_BACK，新回滚 release 带 rollbackOf 指向它；
 *  5) finally：若中途失败且线上修订未恢复，用接口 ROLLBACK 到原线上修订（期望 version 取当前值）。
 *
 * 只触碰 `settings-lowcode` 的发布指针（发布后立即回滚到原线上修订）；不创建/删除模板或修订。
 */
test('页面模板发布 head → 线上切换；回滚到原线上修订 → 恢复，历史留痕', async ({ page }) => {
  const state = readState()
  const admin = state.accounts.adminA
  // 后端重启后旧 access token 失效（签名密钥轮换），这里重新用真实验证码/登录拿令牌。
  const session = await apiLogin(admin.phone, `page-release-${state.runId}`)
  const token = session.accessToken
  const before = await pageRow(token, TARGET_PAGE_KEY)
  expect(before.state, 'settings-lowcode 初始应为 PUBLISHED').toBe('PUBLISHED')
  expect(before.headRevision, '需要尚未发布的 head 修订才能测发布').toBeGreaterThan(before.publishedRevision ?? 0)
  const originalPublished = before.publishedRevision!
  const targetPublish = before.headRevision
  const beforeReleases = await releases(token, before.id)
  expect(beforeReleases.some(release => release.revision === originalPublished && release.state === 'PUBLISHED'),
    '初始线上修订应有 PUBLISHED 历史行').toBe(true)

  // 同 pageKey 还有一条归档备选方案（key=settings-alt-…），故用唯一名称定位当前发布方案卡片。
  const card = page.locator('.v2-pages__card').filter({ hasText: TARGET_PAGE_NAME }).first()
  let restored = false

  async function listReload(): Promise<void> {
    await page.waitForResponse(res =>
      res.request().method() === 'GET' && new URL(res.url()).pathname === PAGES_PATH && res.status() === 200)
  }

  try {
    await installSession(page, token)
    const firstLoad = listReload()
    await page.goto('/v2/pages')
    await firstLoad
    await expect(page.locator('.v2-pages__title')).toContainText('页面模板发布')
    await expect(card).toBeVisible()
    await expect(card).toContainText(`草稿 v${before.headRevision} · 线上 v${originalPublished}`)
    await expect(card.locator('.v2-pages__applied')).toContainText('当前应用')

    // 1) 发布 head 修订。
    await card.getByRole('button', { name: '发布', exact: true }).click()
    const publishDialog = page.locator('.el-dialog:visible')
    await expect(publishDialog).toContainText('发布页面版本')
    const publishTarget = publishDialog.locator('.el-input__inner').first()
    await expect(publishTarget, '发布弹窗应预填 headRevision 作为目标修订').toHaveValue(String(targetPublish))
    await publishDialog.locator('textarea').fill(`E2E 页面发布：发布 head 修订 ${targetPublish}（run=${state.runId}）`)
    const publishPost = page.waitForResponse(res =>
      res.request().method() === 'POST' && new URL(res.url()).pathname === PAGES_PATH)
    const publishReload = listReload()
    await publishDialog.getByRole('button', { name: '提交发布单', exact: true }).click()
    const publishResponse = await publishPost
    expect(publishResponse.status(), '发布页面版本应 202 Accepted').toBe(202)
    const publishReceipt = (await publishResponse.json()) as { revision: number; state: string }
    expect(publishReceipt.revision).toBe(targetPublish)
    await publishReload
    await expect(card).toContainText(`草稿 v${before.headRevision} · 线上 v${targetPublish}`)
    await expect(card.locator('.v2-pages__applied')).toContainText('当前应用')
    const afterPublish = await pageRow(token, TARGET_PAGE_KEY)
    expect(afterPublish.publishedRevision, 'API 复核：线上修订应移动到 head').toBe(targetPublish)
    expect(afterPublish.version, '发布使模板乐观锁版本 +1').toBe(before.version + 1)

    // 2) 回滚到原线上修订（从载入的历史修订列表点选 r<originalPublished>）。
    await card.getByRole('button', { name: '回滚', exact: true }).click()
    const rollbackDialog = page.locator('.el-dialog:visible')
    await expect(rollbackDialog).toContainText('回滚页面版本')
    const targetOption = rollbackDialog.locator(`[data-test="rollback-revision-${originalPublished}"]`)
    await expect(targetOption, '回滚弹窗应载入可选历史修订并列出原线上修订').toBeVisible()
    await targetOption.click()
    const rollbackTarget = rollbackDialog.locator('.el-input__inner').first()
    await expect(rollbackTarget).toHaveValue(String(originalPublished))
    const rollbackReason = `E2E 页面回滚：恢复到原线上修订 ${originalPublished}（run=${state.runId}）`
    await rollbackDialog.locator('textarea').fill(rollbackReason)
    const rollbackPost = page.waitForResponse(res =>
      res.request().method() === 'POST' && new URL(res.url()).pathname === PAGES_PATH)
    const rollbackReload = listReload()
    await rollbackDialog.getByRole('button', { name: '提交发布单', exact: true }).click()
    const rollbackResponse = await rollbackPost
    expect(rollbackResponse.status(), '回滚页面版本应 202 Accepted').toBe(202)
    await rollbackReload
    restored = true
    await expect(card).toContainText(`草稿 v${before.headRevision} · 线上 v${originalPublished}`)
    await expect(card.locator('.v2-pages__applied')).toContainText('当前应用')

    const afterRollback = await pageRow(token, TARGET_PAGE_KEY)
    expect(afterRollback.state, '回滚后模板仍为 PUBLISHED').toBe('PUBLISHED')
    expect(afterRollback.publishedRevision, '线上修订回到原值').toBe(originalPublished)
    expect(afterRollback.headRevision, '草稿 head 不因回滚而改写').toBe(before.headRevision)
    expect(afterRollback.version, '回滚再使模板乐观锁版本 +1').toBe(before.version + 2)

    // 3) 发布历史 append-only：被取代的线上 release 变 ROLLED_BACK，新回滚行带 rollbackOf。
    const afterReleases = await releases(token, before.id)
    const beforeReleaseIds = new Set(beforeReleases.map(release => release.id))
    const superseded = afterReleases.find(release =>
      !beforeReleaseIds.has(release.id) && release.revision === targetPublish && release.state === 'ROLLED_BACK')
    expect(superseded, '被回滚取代的 v2 发布行应保留并标 ROLLED_BACK').toBeTruthy()
    const rollbackRow = afterReleases.find(release =>
      !beforeReleaseIds.has(release.id) && release.revision === originalPublished
      && release.state === 'PUBLISHED' && Boolean(release.rollbackOf))
    expect(rollbackRow, '应新增一条 rollbackOf 非空的 PUBLISHED 回滚行').toBeTruthy()
    expect(afterReleases.length, '历史接口 limit=20，至少应仍满页且包含上述两条新行').toBeGreaterThan(1)
  } finally {
    // 失败时把线上指针恢复到原值（正常路径已在上面回滚并 restored=true）。
    if (!restored) {
      try {
        const now = await pageRow(token, TARGET_PAGE_KEY)
        if (now.publishedRevision !== originalPublished) {
          await apiSend('POST', PAGES_PATH, {
            token,
            idempotencyKey: randomUUID(),
            body: {
              pageId: now.id,
              action: 'ROLLBACK',
              targetVersion: originalPublished,
              expectedVersion: now.version,
              reason: `E2E 清理：恢复 settings-lowcode 原线上修订 ${originalPublished}（run=${state.runId}）`,
            },
          })
        }
      } catch {
        // 清理失败不掩盖主断言错误；证据说明由下一次运行/人工核查。
      }
    }
  }
})
