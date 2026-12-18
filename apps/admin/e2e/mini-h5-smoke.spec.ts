import { randomUUID } from 'node:crypto'
import { expect, test, type BrowserContext, type Page } from '@playwright/test'
import { CAPTCHA_CODE, E2E_PASSWORD, apiGet, apiSend, insertCaptchaRow, readState, uuidv7 } from './support/e2e-env'

const H5_ORIGIN = (process.env.E2E_H5_ORIGIN ?? 'http://h5.localhost:8080').replace(/\/$/, '')
const H5_PROBE_BASE = (process.env.E2E_H5_PROBE_BASE ?? 'http://127.0.0.1:8080').replace(/\/$/, '')
const H5_HOST = process.env.E2E_H5_HOST ?? 'h5.localhost:8080'
const TINY_PNG = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII='

async function h5Reachable(): Promise<boolean> {
  try {
    const response = await fetch(`${H5_PROBE_BASE}/`, {
      headers: { Host: H5_HOST },
      signal: AbortSignal.timeout(3000),
    })
    return response.ok
  } catch {
    return false
  }
}

async function h5LoginAsStudent(page: Page, phone: string, runId: string): Promise<void> {
  // 与 admin preflight 同款：真实验证码接口替换为一张答案已知的图（对应行写隔离库），登录本身仍打真接口。
  const captchaId = uuidv7()
  insertCaptchaRow(captchaId)
  await page.route('**/api/v2/auth/captcha', async route => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ captchaId, imagePngDataUrl: TINY_PNG, expiresInSeconds: 300 }),
    })
  })
  await page.goto('/#/v2/pages/auth/index')
  await expect(page.locator('input[placeholder="手机号 / 账号"]')).toBeVisible()

  let lastStatus = 0
  for (let attempt = 1; attempt <= 3; attempt++) {
    const loginResponse = page.waitForResponse(res =>
      res.request().method() === 'POST' && new URL(res.url()).pathname === '/api/v2/auth/login')
    await page.locator('input[placeholder="手机号 / 账号"]').fill(phone)
    await page.locator('input[placeholder="登录口令"]').fill(E2E_PASSWORD)
    await page.locator('input[placeholder="图中 4 位字符"]').fill(CAPTCHA_CODE)
    await page.locator('.v2-auth__primary').click()
    const response = await loginResponse
    lastStatus = response.status()
    if (lastStatus !== 429 || attempt === 3) break
    const retryAfter = Number(response.headers()['retry-after'] ?? '12')
    await page.waitForTimeout((Number.isFinite(retryAfter) && retryAfter > 0 ? Math.min(30, Math.ceil(retryAfter) + 1) : 12) * 1000)
    // 429 发生在限流层，验证码行未被消费；页面若已刷新验证码，路由仍返回同一 captchaId。
  }
  expect(lastStatus, `H5 真实登录应 200（run=${runId}）`).toBe(200)
  await expect(page).toHaveURL(/#\/v2\/pages\/feed\/index/, { timeout: 15000 })
}

/**
 * 14.3 小程序 H5 站点（真实 nginx 同源 `h5.localhost:8080`）冒烟：学生真实登录 → 广场 → 通知中心 → 我的。
 *  - 登录：手机号/口令/图形验证码真实 POST `/auth/login`，成功后落到广场并持有 V2 会话；
 *  - 广场：先经真实接口发一篇本 run 唯一标题的合成帖并由校管审核通过；H5 登录态下真实拉到它（不依赖其他 spec 的执行顺序）；
 *  - 通知中心（底部“通知”tab → `/v2/pages-trade/notifications/index`）：显示通知中心未读数与系统通知；
 *    整套运行中前面用例已产生未读通知时，点“全部已读”→ `PUT /notifications/read-all` → API 未读总数归 0、UI 未读 0 条；
 *  - 我的（底部“我的”tab → `/v2/pages/profile/index`）：显示学生昵称、认证状态与“校级处分”等本人入口；
 *  - H5 发帖：进 `/v2/pages/publish/index` 填正文点“发布”→ 真实 POST `/api/v2/contents` 201 → 校管审核通过 → 回广场可见新帖；
 *  - H5 表态：打开新帖详情 → 点主按钮点赞 → `POST /api/v2/reactions` 成功（计数 ≥1）→ 再点取消 → `DELETE /reactions/{id}`。
 *  - H5 收藏：详情「更多」→「收藏」→ 选本 run 新建的收藏夹 → `POST /favorites/folders/{id}/items` 成功（目标=该帖）。
 *  - H5 取消收藏：再开「更多」→「取消收藏」→ `DELETE /reactions/{favoriteItemId}` 成功；B-19 修复后 items API 回读存在→取消后消失。
 *  - H5 评论：详情底部回复条打开回复面板 → 填评论 → 发布 → `POST /contents/{id}/comments` 成功，详情出现该评论。
 *  - H5 楼中楼回复：点该评论的回复按钮 → 回复面板填唯一回复 → 发布 `POST /contents/{id}/comments` → 刷新/展开后能看到回复。
 * nginx/ H5 站点不可达时自动 skip，不拖垮 3100 后台套件；不覆盖 H5 内发帖、私信、订单等授权后写操作（另记剩余）。
 */
test.describe('14.3 小程序 H5 真实站点冒烟（h5.localhost:8080）', () => {
  test('学生真实登录→广场→通知中心→我的，能看到本 run 的合成帖与通知中心', async ({ browser }) => {
    // 完整 H5 冒烟含 2 次提交（评论 + 楼中楼），并且评论接口有冷却；整套与全量 IT 并行时放宽总超时。
    test.setTimeout(120_000)
    test.skip(!(await h5Reachable()), `H5 站点不可用（${H5_ORIGIN}）：需 nginx 与 apps/mini-program/dist 已构建`)
    const state = readState()
    const student = state.accounts.studentA
    const admin = state.accounts.adminA
    const runId = state.runId
    // 自包含前置：本 run 合成帖 + 校管审核通过（feed 首屏可预期出现，不依赖其他 spec 是否先跑过）。
    const title = `E2E H5冒烟-${runId}-${randomUUID().slice(0, 6)}`
    const created = await apiSend<{ id: string }>('POST', '/api/v2/contents', {
      token: student.accessToken,
      idempotencyKey: randomUUID(),
      body: { kind: 'POST', title, body: `H5 冒烟合成正文（${runId}）。`, visibility: 'SCHOOL_ONLY' },
    })
    expect(created.status, '合成帖创建应 201').toBe(201)
    const approved = await apiSend<{ state: string }>('POST', '/api/v2/admin/contents', {
      token: admin.accessToken,
      idempotencyKey: randomUUID(),
      body: { contentId: created.body.id, action: 'APPROVE', reason: 'E2E H5 冒烟前置审核通过', notifyAuthor: false },
    })
    expect(approved.status, '合成帖审核通过应 200').toBe(200)
    let context: BrowserContext | undefined
    const pageErrors: string[] = []
    try {
      context = await browser.newContext({
        baseURL: H5_ORIGIN,
        locale: 'zh-CN',
        timezoneId: 'Asia/Shanghai',
        viewport: { width: 390, height: 844 },
      })
      const page = await context.newPage()
      page.on('pageerror', error => pageErrors.push(String(error).slice(0, 200)))
      await h5LoginAsStudent(page, student.phone, runId)

      // 登录态：会话落盘（不打印 token），广场出现本 run 的合成帖。
      const session = await page.evaluate(() => ({
        access: Boolean(window.localStorage.getItem('v2_access_token') ?? window.sessionStorage.getItem('v2_access_token')),
        refresh: Boolean(window.localStorage.getItem('v2_refresh_token')),
      }))
      expect(session.access, 'H5 登录后应保存 V2 access token').toBe(true)
      await expect(page.locator('body'), '广场应加载出本 run 的合成帖').toContainText(title, { timeout: 12000 })
      await expect(page.locator('body')).toContainText('搜索帖子/二手/跑腿')

      // 通知中心（底部 tab）：经 Taro 页面路由进入通知中心，展示未读与系统通知。
      await page.getByText('通知', { exact: true }).last().click({ force: true })
      await expect(page).toHaveURL(/#\/v2\/pages-trade\/notifications\/index/, { timeout: 10000 })
      await expect(page.locator('body')).toContainText('通知中心')
      await expect(page.locator('body')).toContainText(/未读\s*\d+\s*条/)
      await expect(page.locator('body')).toContainText('系统通知')

      // 通知已读：整套运行时前面用例会留下未读系统通知；点“全部已读”走真实 read-all，再核 API 未读总数归 0。
      const countsBefore = await apiGet<{ total: number }>('/api/v2/notifications/unread-counts', { token: student.accessToken })
      expect(countsBefore.status).toBe(200)
      if (countsBefore.body.total > 0) {
        const markAll = page.getByText('全部已读', { exact: true }).first()
        await expect(markAll, '存在未读时通知中心应提供“全部已读”').toBeVisible()
        const readAllResponse = page.waitForResponse(res =>
          res.request().method() === 'PUT' && new URL(res.url()).pathname === '/api/v2/notifications/read-all')
        await markAll.click({ force: true })
        const marked = await readAllResponse
        expect(marked.status(), '全部已读应 200').toBe(200)
        await expect.poll(async () => {
          const counts = await apiGet<{ total: number }>('/api/v2/notifications/unread-counts', { token: student.accessToken })
          return counts.body.total
        }, { message: '“全部已读”后服务端未读总数应归 0' }).toBe(0)
        await expect(page.locator('body')).toContainText(/未读\s*0\s*条|没有未读通知了/)
      }

      // 我的：本人资料与校级处分入口可见。
      await page.getByText('我的', { exact: true }).last().click({ force: true })
      await expect(page).toHaveURL(/#\/v2\/pages\/profile\/index/, { timeout: 10000 })
      await expect(page.locator('body')).toContainText(student.nickname)
      await expect(page.locator('body')).toContainText('校级处分')
      await expect(page.locator('body')).toContainText('未认证')
      expect(pageErrors, `H5 页面运行错误：${pageErrors.join(' | ')}`).toHaveLength(0)

      // H5 发帖：编辑器真实提交 → 校管审核通过 → 回广场看到新帖正文。
      const postBody = `H5发帖E2E-${runId}-${randomUUID().slice(0, 6)}`
      await page.goto('/#/v2/pages/publish/index')
      const editor = page.locator('textarea[placeholder="有什么新鲜事？"]')
      await expect(editor).toBeVisible()
      await editor.fill(postBody)
      const publishResponse = page.waitForResponse(res =>
        res.request().method() === 'POST' && new URL(res.url()).pathname === '/api/v2/contents')
      await page.locator('.v2-publish__post-btn').click()
      const published = await publishResponse
      expect(published.status(), 'H5 发帖 POST /contents 应 201').toBe(201)
      const createdPost = (await published.json()) as { id: string; state?: string }
      expect(createdPost.id).toMatch(/^[0-9a-f-]{36}$/)
      const approvePost = await apiSend<{ action: string; state: string }>('POST', '/api/v2/admin/contents', {
        token: admin.accessToken,
        idempotencyKey: randomUUID(),
        body: { contentId: createdPost.id, action: 'APPROVE', reason: `E2E H5 发帖审核通过（${runId}）`, notifyAuthor: false },
      })
      expect(approvePost.status, 'H5 新帖审核通过应 200').toBe(200)
      await page.goto('/#/v2/pages/feed/index')
      // 同一 SPA 的 hash 返回可能复用已缓存的广场页；整页刷新一次，确保真正重新拉取审核后的内容。
      await page.reload()
      await expect(page.locator('body'), 'H5 发帖经审核通过后应出现在广场').toContainText(postBody, { timeout: 12000 })

      // H5 表态：广场点击新帖 → 详情页主按钮（默认 LIKE 档）点赞/再点取消，走真实 reactions 接口。
      await page.getByText(postBody, { exact: true }).first().click()
      await expect(page).toHaveURL(/#\/v2\/pages\/content-detail\/index\?id=/, { timeout: 10000 })
      const reactButton = page.locator('.v2-detail__actrow .v2-detail__act').first()
      await expect(reactButton).toBeVisible()
      const reactResponse = page.waitForResponse(res =>
        res.request().method() === 'POST' && new URL(res.url()).pathname === '/api/v2/reactions')
      await reactButton.click({ force: true })
      const reacted = await reactResponse
      expect(reacted.status(), 'H5 点赞 POST /reactions 应 2xx').toBeLessThan(300)
      const reaction = (await reacted.json()) as { id: string; targetId?: string; reactionCount?: number }
      expect(reaction.id, '点赞回执应带 reaction id').toMatch(/^[0-9a-f-]{36}$/)
      if (reaction.targetId) expect(reaction.targetId).toBe(createdPost.id)
      if (typeof reaction.reactionCount === 'number') expect(reaction.reactionCount).toBeGreaterThanOrEqual(1)
      const unreactResponse = page.waitForResponse(res =>
        res.request().method() === 'DELETE' && new URL(res.url()).pathname.startsWith('/api/v2/reactions/'))
      await reactButton.click({ force: true })
      const unreacted = await unreactResponse
      expect(unreacted.status(), 'H5 取消点赞 DELETE /reactions/{id} 应 2xx').toBeLessThan(300)

      // H5 收藏：先以真实接口建本 run 收藏夹；详情「更多」→「收藏」→ 选夹 → 真实 POST /favorites/folders/{id}/items。
      const folderName = `E2E收藏夹-${runId}-${randomUUID().slice(0, 6)}`.slice(0, 32)
      const folderResp = await apiSend<{ id: string; name: string }>('POST', '/api/v2/favorites/folders', {
        token: student.accessToken, idempotencyKey: randomUUID(), body: { name: folderName },
      })
      expect(folderResp.status, '创建收藏夹应 2xx').toBeLessThan(300)
      const folderId = folderResp.body.id
      expect(folderId).toMatch(/^[0-9a-f-]{36}$/)
      await page.locator('.v2-detail__author-more').click()
      await page.getByText('收藏', { exact: true }).last().click()
      await expect(page.locator('body')).toContainText('收藏到')
      const folderItemResponse = page.waitForResponse(res =>
        res.request().method() === 'POST'
        && new URL(res.url()).pathname === `/api/v2/favorites/folders/${folderId}/items`)
      await page.getByText(folderName, { exact: true }).last().click()
      const addedItem = await folderItemResponse
      expect(addedItem.status(), 'H5 收藏 POST /favorites/folders/{id}/items 应 2xx').toBeLessThan(300)
      const favorite = (await addedItem.json()) as { id: string; targetType?: string; targetId?: string; folderId?: string }
      expect(favorite.id).toMatch(/^[0-9a-f-]{36}$/)
      expect(favorite.targetType ?? 'CONTENT').toBe('CONTENT')
      if (favorite.targetId) expect(favorite.targetId).toBe(createdPost.id)
      if (favorite.folderId) expect(favorite.folderId).toBe(folderId)
      const itemsBeforeCancel = await apiGet<{ items: Array<{ id: string }> }>(
        `/api/v2/favorites/folders/${folderId}/items?limit=20`, { token: student.accessToken })
      expect(itemsBeforeCancel.status, 'B-19 修复后收藏夹 items GET 应 200').toBe(200)
      expect(itemsBeforeCancel.body.items.some(item => item.id === favorite.id), '收藏后 items 列表应含该条').toBe(true)

      // H5 取消收藏：会话内仍持有 favoriteItemId → 更多菜单显示「取消收藏」→ DELETE /reactions/{id}。
      await page.locator('.v2-detail__author-more').click()
      const unfavoriteResponse = page.waitForResponse(res =>
        res.request().method() === 'DELETE'
        && new URL(res.url()).pathname === `/api/v2/reactions/${favorite.id}`)
      await page.getByText('取消收藏', { exact: true }).last().click()
      const unfavorited = await unfavoriteResponse
      expect(unfavorited.status(), 'H5 取消收藏 DELETE /reactions/{id} 应 2xx').toBeLessThan(300)
      const itemsAfterCancel = await apiGet<{ items: Array<{ id: string }> }>(
        `/api/v2/favorites/folders/${folderId}/items?limit=20`, { token: student.accessToken })
      expect(itemsAfterCancel.status, 'B-19 修复后收藏夹 items GET 应 200').toBe(200)
      expect(itemsAfterCancel.body.items.some(item => item.id === favorite.id), '取消收藏后 items 列表不应再含该条').toBe(false)

      // H5 评论：底部回复条打开回复面板 → 填评论 → 发布 → 真实 POST /contents/{id}/comments，详情出现评论。
      const commentText = `H5评论E2E-${runId}-${randomUUID().slice(0, 6)}`
      await page.locator('.v2-detail__replybar').click()
      // Taro H5 的 textarea 外壳是 taro-textarea-core，真正可编辑的是内部原生 textarea。
      const composerInput = page.locator('.v2-detail__sheet-input textarea').first()
      await expect(composerInput).toBeVisible()
      await composerInput.fill(commentText)
      const commentResponse = page.waitForResponse(res =>
        res.request().method() === 'POST'
        && new URL(res.url()).pathname === `/api/v2/contents/${createdPost.id}/comments`)
      await page.locator('.v2-detail__sheet-post').click()
      const commented = await commentResponse
      expect(commented.status(), 'H5 评论 POST /contents/{id}/comments 应 2xx').toBeLessThan(300)
      const comment = (await commented.json()) as { id?: string; body?: string; content?: string }
      if (comment.id) expect(comment.id).toMatch(/^[0-9a-f-]{36}$/)
      // 发布成功会 toast“评论已发布”并更新回复数，但评论列表可能仍是旧快照；整页刷新后回读正文。
      await page.reload()
      await expect(page.locator('body'), '发布后详情应出现评论正文').toContainText(commentText, { timeout: 10000 })

      // 评论接口有频率限制（实测提示“回复太快了，请休息 9 秒再发表”）；等冷却后再发楼中楼。
      await page.waitForTimeout(10_000)
      // H5 楼中楼：定位刚发的评论行 → 点回复按钮 → 填唯一回复 → 发布 → 刷新/展开后看到回复。
      const commentItem = page.locator('.v2-detail__comment').filter({ hasText: commentText }).first()
      await expect(commentItem, '刷新后应定位到刚发的评论行').toBeVisible()
      await commentItem.locator('.v2-detail__comment-act').last().click()
      const replyInput = page.locator('.v2-detail__sheet-input textarea').first()
      await expect(replyInput).toBeVisible()
      const replyText = `H5楼中楼E2E-${runId}-${randomUUID().slice(0, 6)}`
      await replyInput.fill(replyText)
      // 楼中楼走独立端点 POST /api/v2/comments/{父评论 id}/replies（不是 contents/{id}/comments）。
      const replyResponse = page.waitForResponse(res =>
        res.request().method() === 'POST'
        && /^\/api\/v2\/comments\/[^/]+\/replies$/.test(new URL(res.url()).pathname))
      await page.locator('.v2-detail__sheet-post').click()
      const replied = await replyResponse
      expect(replied.status(), 'H5 楼中楼 POST /contents/{id}/comments 应 2xx').toBeLessThan(300)
      const replyBody = (await replied.json()) as { id?: string; parentId?: string }
      if (replyBody.parentId) expect(replyBody.parentId).toMatch(/^[0-9a-f-]{36}$/)
      await page.reload()
      const commentItemAfterReply = page.locator('.v2-detail__comment').filter({ hasText: commentText }).first()
      await expect(commentItemAfterReply, '刷新后应重新加载到目标评论行').toBeVisible()
      if (!(await page.getByText(replyText, { exact: true }).first().isVisible().catch(() => false))) {
        const toggle = commentItemAfterReply.locator('.v2-detail__replies-toggle').first()
        await expect(toggle, '折叠的楼中楼应显示“显示回复”开关').toBeVisible()
        await toggle.click()
      }
      await expect(page.locator('body'), '刷新/展开后应出现楼中楼回复').toContainText(replyText, { timeout: 10000 })

      // H5 收藏夹页：B-19 修复后的 items GET 也从 UI 读回（取消后文件夹为空，不再 500）。
      const favoritesLoad = page.waitForResponse(res =>
        res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/favorites/folders' && res.status() === 200)
      await page.goto('/#/v2/pages-trade/favorites/index')
      await favoritesLoad
      await expect(page.locator('body')).toContainText(folderName)
      const favoriteItemsRead = page.waitForResponse(res =>
        res.request().method() === 'GET' && new URL(res.url()).pathname === `/api/v2/favorites/folders/${folderId}/items` && res.status() === 200)
      await page.getByText(folderName, { exact: true }).first().click()
      const favoriteItemsRes = await favoriteItemsRead
      expect(favoriteItemsRes.status(), 'H5 收藏夹条目 GET 应 200').toBe(200)
      await expect(page.locator('body')).toContainText('这个收藏夹还是空的')
      expect(pageErrors, `H5 页面运行错误：${pageErrors.join(' | ')}`).toHaveLength(0)
    } finally {
      if (context) {
        // 嵌套回复后 BrowserContext.close 在本机偶发长时间不返回；限时收尾，避免把已完成的断言拖成总超时。
        await Promise.race([
          context.close().catch(() => undefined),
          new Promise<void>(resolve => setTimeout(resolve, 5000)),
        ])
      }
    }
  })
})
