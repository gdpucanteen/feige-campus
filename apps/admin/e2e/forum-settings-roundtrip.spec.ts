import { randomUUID } from 'node:crypto'
import { expect, test, type Page } from '@playwright/test'
import { installSession } from './support/browser'
import { apiGet, apiLogin, apiSend, readState } from './support/e2e-env'

interface ForumSettingsView {
  version: number
  values: Record<string, number | string | boolean>
}

const KEY = 'content.anonymousPostingEnabled'
const NUMERIC_KEY = 'social.commentIntervalSeconds'
const SWITCH_KEY = 'social.commentMachineReviewEnabled'
const SELECT_KEY = 'notifications.layoutMode'
const SELECT_LABELS: Record<number, string> = {
  0: '横滚胶囊（旧版）',
  1: '4×2 图标宫格（推荐）',
  2: '2×4 横向卡片',
  3: '5×2 图标 Dock',
}
const REACTION_KEY = 'reaction.publicKinds'
const PRIMARY_REACTION_KEY = 'reaction.primaryKind'
const KIND_LABELS: Record<string, string> = {
  LIKE: '赞',
  AGREE: '赞同',
  INSIGHTFUL: '有启发',
  FUNNY: '有趣',
  SAD: '难过',
}

function settingsPath(url: URL): boolean {
  return url.pathname === '/api/v2/admin/forum/settings'
}

async function currentSettings(token: string): Promise<ForumSettingsView> {
  const response = await apiGet<ForumSettingsView>('/api/v2/admin/forum/settings', { token })
  expect(response.status).toBe(200)
  return response.body
}

function switchOf(page: Page) {
  const item = page.locator('.el-form-item').filter({ hasText: '允许匿名发布' }).first()
  return { item, toggle: item.locator('.el-switch__core') }
}

async function switchChecked(page: Page): Promise<boolean> {
  const cls = (await switchOf(page).item.locator('.el-switch').getAttribute('class')) ?? ''
  return cls.includes('is-checked')
}

/**
 * 14.3 设置保存、回读与恢复（论坛设置，平台级 GLOBAL 单行）：
 *  - PLATFORM_ADMIN 在 `/v2/forum-settings` 把 `content.anonymousPostingEnabled` 取反并保存（必填变更理由）；
 *  - 保存响应 version+1、值翻转，页面 tag 回显新版本；
 *  - 刷新页面后开关状态与 API 值保持翻转结果，变更历史记下理由；
 *  - 再次取反并保存（恢复原值）：version 再 +1、值回到初态，刷新回读与历史都对齐。
 *
 * 只操作一个布尔键并在结束时恢复；清理走接口兜底（即便断言失败也把原值写回）。
 */
test('论坛设置保存→刷新回读→恢复原值，版本与变更历史可核', async ({ page }) => {
  const state = readState()
  const platformAdmin = state.accounts.platformAdmin
  // platformAdmin 在 globalSetup 只建号不登录（把 login 桶留给 preflight 的真实登录）；
  // 这里沿用 apiLogin 的 429/Retry-After 重试，在需要时取自己的令牌。
  const platformAdminSession = await apiLogin(platformAdmin.phone, `platform-${state.runId}`)
  const platformAdminToken = platformAdminSession.accessToken
  const before = await currentSettings(platformAdminToken)
  const beforeValue = Number(before.values[KEY])
  expect([0, 1], `${KEY} 必须是 0/1 布尔值`).toContain(beforeValue)
  const flippedValue = beforeValue === 1 ? 0 : 1

  let restored = false
  let expectedVersion = before.version

  try {
    await installSession(page, platformAdminToken)
    const firstLoad = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.goto('/v2/forum-settings')
    await firstLoad
    await expect(page.locator('.v2-forum-settings__title')).toContainText('论坛设置')
    await expect(page.locator('.v2-forum-settings__bar .el-tag')).toContainText(`配置版本 ${before.version}`)
    expect(await switchChecked(page), '页面初始开关必须与 API 当前值一致').toBe(beforeValue === 1)

    // 1) 取反 + 必填理由 → 保存。
    const reason1 = `E2E 设置回读：临时关闭/开启匿名发布（run=${state.runId}）`
    await switchOf(page).toggle.click()
    expect(await switchChecked(page)).toBe(flippedValue === 1)
    await page.locator('.v2-forum-settings textarea').fill(reason1)
    const save1 = page.waitForResponse(res =>
      res.request().method() === 'PUT' && settingsPath(new URL(res.url())))
    await page.getByRole('button', { name: '保存设置' }).click()
    const saved1 = await save1
    expect(saved1.status(), '保存设置应 200').toBe(200)
    const saved1Body = (await saved1.json()) as ForumSettingsView
    expect(saved1Body.version, '乐观锁版本必须 +1').toBe(before.version + 1)
    expect(Number(saved1Body.values[KEY])).toBe(flippedValue)
    expectedVersion = saved1Body.version
    await expect(page.locator('.v2-forum-settings__bar .el-tag')).toContainText(`配置版本 ${expectedVersion}`)

    // 2) 刷新页面：开关与值从服务端回读一致，历史里记有本次理由。
    const reloadLoad = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.reload()
    await reloadLoad
    await expect(page.locator('.v2-forum-settings__bar .el-tag')).toContainText(`配置版本 ${expectedVersion}`)
    expect(await switchChecked(page), '刷新后开关必须保持翻转后的值').toBe(flippedValue === 1)
    const persisted = await currentSettings(platformAdminToken)
    expect(persisted.version).toBe(expectedVersion)
    expect(Number(persisted.values[KEY])).toBe(flippedValue)

    // 3) 再取反（恢复原值）+ 理由 → 保存；版本再 +1，值回到初态。
    const reason2 = `E2E 设置回读：恢复匿名发布原值（run=${state.runId}）`
    await switchOf(page).toggle.click()
    expect(await switchChecked(page)).toBe(beforeValue === 1)
    await page.locator('.v2-forum-settings textarea').fill(reason2)
    const save2 = page.waitForResponse(res =>
      res.request().method() === 'PUT' && settingsPath(new URL(res.url())))
    await page.getByRole('button', { name: '保存设置' }).click()
    const saved2 = await save2
    expect(saved2.status(), '恢复保存应 200').toBe(200)
    const saved2Body = (await saved2.json()) as ForumSettingsView
    expect(saved2Body.version, '恢复也要走一次版本递增').toBe(expectedVersion + 1)
    expect(Number(saved2Body.values[KEY])).toBe(beforeValue)
    expectedVersion = saved2Body.version
    restored = true

    const reload2 = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.reload()
    await reload2
    expect(await switchChecked(page), '恢复后刷新必须回到初态').toBe(beforeValue === 1)
    await expect(page.locator('.v2-forum-settings__bar .el-tag')).toContainText(`配置版本 ${expectedVersion}`)

    // 4) 变更历史（append-only）里两条理由都能查到。
    const history = await apiGet<{ items: unknown[] }>('/api/v2/admin/forum/settings/history?limit=20', {
      token: platformAdminToken,
    })
    expect(history.status).toBe(200)
    const historyText = JSON.stringify(history.body)
    expect(historyText, '第一次保存的理由必须进变更历史').toContain(reason1)
    expect(historyText, '恢复保存的理由必须进变更历史').toContain(reason2)
  } finally {
    // 断言中途失败也不把临时翻转留在本地 dev 库：用最新版本把原值写回。
    if (!restored) {
      try {
        const now = await currentSettings(platformAdminToken)
        if (Number(now.values[KEY]) !== beforeValue) {
          await apiSend('PUT', '/api/v2/admin/forum/settings', {
            token: platformAdminToken,
            idempotencyKey: randomUUID(),
            body: { expectedVersion: now.version, reason: `E2E 清理恢复匿名发布原值（run=${state.runId}）`, overrides: { [KEY]: beforeValue } },
          })
        }
      } catch {
        // 清理失败不掩盖主断言错误；证据文件说明由下一次运行/人工核查。
      }
    }
  }
})

/**
 * 14.3 其它设置控件的保存/回读/恢复（数值 / 下拉 / 布尔开关各一项）：
 *  - `social.commentIntervalSeconds`（0~600 数值）：10 → 11；
 *  - `notifications.layoutMode`（类目入口版式下拉）：1 → 3；
 *  - `social.commentMachineReviewEnabled`（布尔开关）：1 → 0；
 * 三项一次保存（version+1），刷新页面从服务端回读，全部恢复后 version 再 +1。
 * 只改这 3 个键；finally 用接口按当前 version 兜底写回，避免留下临时状态。
 */
test('数值/下拉/开关三类设置一次保存、刷新回读并恢复', async ({ page }) => {
  const state = readState()
  const platformAdmin = state.accounts.platformAdmin
  const session = await apiLogin(platformAdmin.phone, `platform-controls-${state.runId}`)
  const token = session.accessToken
  const before = await currentSettings(token)
  const beforeNumeric = Number(before.values[NUMERIC_KEY])
  const beforeSwitch = Number(before.values[SWITCH_KEY])
  const beforeSelect = Number(before.values[SELECT_KEY])
  expect(beforeNumeric, `${NUMERIC_KEY} 应为 0~600 整数`).toBeGreaterThanOrEqual(0)
  expect(beforeNumeric).toBeLessThanOrEqual(600)
  expect([0, 1]).toContain(beforeSwitch)
  expect([0, 1, 2, 3]).toContain(beforeSelect)
  const targetNumeric = beforeNumeric === 11 ? 12 : 11
  const targetSwitch = beforeSwitch === 1 ? 0 : 1
  const targetSelect = beforeSelect === 3 ? 2 : 3
  if (targetNumeric > 600) throw new Error('测试目标数值超出设置范围')

  let restored = false

  function itemOf(label: string) {
    return page.locator('.el-form-item').filter({ hasText: label }).first()
  }

  async function switchOf(key: string, label: string): Promise<boolean> {
    const cls = (await itemOf(label).locator('.el-switch').getAttribute('class')) ?? ''
    return cls.includes('is-checked')
  }

  async function chooseLayout(label: string): Promise<void> {
    const item = itemOf('类目入口版式')
    await item.locator('.el-select').click()
    const option = page.locator('.el-select-dropdown__item:visible').filter({ hasText: label }).first()
    await expect(option, `下拉应出现选项「${label}」`).toBeVisible()
    await option.click()
    await expect(item.locator('.el-select')).toContainText(label)
  }

  try {
    await installSession(page, token)
    const firstLoad = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.goto('/v2/forum-settings')
    await firstLoad
    await expect(page.locator('.v2-forum-settings__bar .el-tag')).toContainText(`配置版本 ${before.version}`)

    // 1) 三类控件改为目标值。
    const numericItem = itemOf('评论发表间隔（秒）')
    const numericInput = numericItem.locator('.el-input-number input')
    await expect(numericInput).toHaveValue(String(beforeNumeric))
    await numericInput.fill(String(targetNumeric))
    await numericInput.press('Tab')
    await chooseLayout(SELECT_LABELS[targetSelect]!)
    expect(await switchOf(SWITCH_KEY, '评论机审（敏感词）')).toBe(beforeSwitch === 1)
    await itemOf('评论机审（敏感词）').locator('.el-switch__core').click()
    expect(await switchOf(SWITCH_KEY, '评论机审（敏感词）')).toBe(targetSwitch === 1)

    const reason1 = `E2E 三类设置回读：数值/下拉/开关（run=${state.runId}）`
    await page.locator('.v2-forum-settings textarea').fill(reason1)
    const save1 = page.waitForResponse(res =>
      res.request().method() === 'PUT' && settingsPath(new URL(res.url())))
    await page.getByRole('button', { name: '保存设置' }).click()
    const saved1 = await save1
    expect(saved1.status(), '保存三类设置应 200').toBe(200)
    const saved1Body = (await saved1.json()) as ForumSettingsView
    expect(saved1Body.version, '一次保存只应推进一个版本').toBe(before.version + 1)
    expect(Number(saved1Body.values[NUMERIC_KEY])).toBe(targetNumeric)
    expect(Number(saved1Body.values[SWITCH_KEY])).toBe(targetSwitch)
    expect(Number(saved1Body.values[SELECT_KEY])).toBe(targetSelect)
    await expect(page.locator('.v2-forum-settings__bar .el-tag')).toContainText(`配置版本 ${before.version + 1}`)

    // 2) 刷新页面：三类控件从服务端回读为目标值。
    const reload1 = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.reload()
    await reload1
    await expect(itemOf('评论发表间隔（秒）').locator('.el-input-number input')).toHaveValue(String(targetNumeric))
    await expect(itemOf('类目入口版式').locator('.el-select')).toContainText(SELECT_LABELS[targetSelect]!)
    expect(await switchOf(SWITCH_KEY, '评论机审（敏感词）')).toBe(targetSwitch === 1)

    // 3) 三项全部恢复原值并保存：version 再 +1，刷新后回到初态。
    await itemOf('评论发表间隔（秒）').locator('.el-input-number input').fill(String(beforeNumeric))
    await itemOf('评论发表间隔（秒）').locator('.el-input-number input').press('Tab')
    await chooseLayout(SELECT_LABELS[beforeSelect]!)
    await itemOf('评论机审（敏感词）').locator('.el-switch__core').click()
    expect(await switchOf(SWITCH_KEY, '评论机审（敏感词）')).toBe(beforeSwitch === 1)
    const reason2 = `E2E 三类设置恢复原值（run=${state.runId}）`
    await page.locator('.v2-forum-settings textarea').fill(reason2)
    const save2 = page.waitForResponse(res =>
      res.request().method() === 'PUT' && settingsPath(new URL(res.url())))
    await page.getByRole('button', { name: '保存设置' }).click()
    const saved2 = await save2
    expect(saved2.status(), '恢复三类设置应 200').toBe(200)
    const saved2Body = (await saved2.json()) as ForumSettingsView
    expect(saved2Body.version).toBe(before.version + 2)
    expect(Number(saved2Body.values[NUMERIC_KEY])).toBe(beforeNumeric)
    expect(Number(saved2Body.values[SWITCH_KEY])).toBe(beforeSwitch)
    expect(Number(saved2Body.values[SELECT_KEY])).toBe(beforeSelect)
    restored = true

    const reload2 = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.reload()
    await reload2
    await expect(itemOf('评论发表间隔（秒）').locator('.el-input-number input')).toHaveValue(String(beforeNumeric))
    await expect(itemOf('类目入口版式').locator('.el-select')).toContainText(SELECT_LABELS[beforeSelect]!)
    expect(await switchOf(SWITCH_KEY, '评论机审（敏感词）')).toBe(beforeSwitch === 1)
  } finally {
    if (!restored) {
      try {
        const now = await currentSettings(token)
        const overrides: Record<string, number | string> = {}
        if (Number(now.values[NUMERIC_KEY]) !== beforeNumeric) overrides[NUMERIC_KEY] = beforeNumeric
        if (Number(now.values[SWITCH_KEY]) !== beforeSwitch) overrides[SWITCH_KEY] = beforeSwitch
        if (Number(now.values[SELECT_KEY]) !== beforeSelect) overrides[SELECT_KEY] = beforeSelect
        if (Object.keys(overrides).length > 0) {
          await apiSend('PUT', '/api/v2/admin/forum/settings', {
            token,
            idempotencyKey: randomUUID(),
            body: { expectedVersion: now.version, reason: `E2E 清理恢复三类设置原值（run=${state.runId}）`, overrides },
          })
        }
      } catch {
        // 清理失败不掩盖主断言错误。
      }
    }
  }
})

/**
 * 14.3 其余设置控件：多选（表态档位可见集合）保存/回读/恢复。
 *  - `reaction.publicKinds`（逗号分隔多选）：取消勾选一个非主按钮档位 → 保存（version+1）→ 刷新后勾选状态一致、
 *    primaryKind 仍在可见集合内且保持原值 → 重新勾选恢复原集合 → 保存（version+1）→ 刷新回读。
 *  - 只改这一个多选键；finally 用接口兜底恢复。
 */
test('多选表态档位：取消勾选保存→刷新回读→重新勾选恢复', async ({ page }) => {
  const state = readState()
  const platformAdmin = state.accounts.platformAdmin
  const session = await apiLogin(platformAdmin.phone, `platform-reaction-${state.runId}`)
  const token = session.accessToken
  const before = await currentSettings(token)
  const beforeKinds = String(before.values[REACTION_KEY] ?? '').split(',').filter(Boolean)
  const beforePrimary = String(before.values[PRIMARY_REACTION_KEY] ?? '')
  expect(beforeKinds.length, '初始表态档位应至少两档').toBeGreaterThanOrEqual(2)
  expect(beforeKinds, '主按钮档位必须在可见集合内').toContain(beforePrimary)
  const removedKind = beforeKinds.find(kind => kind !== beforePrimary)
  expect(removedKind, '应有一个非主按钮档位可取消勾选').toBeTruthy()
  const targetKinds = beforeKinds.filter(kind => kind !== removedKind)
  let restored = false

  function itemOf(label: string) {
    return page.locator('.el-form-item').filter({ hasText: label }).first()
  }

  async function chooseReactionKinds(selected: string[]): Promise<void> {
    const group = itemOf('面板可见档位')
    for (const kind of beforeKinds) {
      const checkbox = group.locator('.el-checkbox').filter({ hasText: KIND_LABELS[kind]! }).first()
      await expect(checkbox, `应存在表态档位「${KIND_LABELS[kind]}」`).toBeVisible()
      const checked = (await checkbox.getAttribute('class') ?? '').includes('is-checked')
      if (checked !== selected.includes(kind)) await checkbox.click()
    }
  }

  try {
    await installSession(page, token)
    const firstLoad = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.goto('/v2/forum-settings')
    await firstLoad
    await expect(page.locator('.v2-forum-settings__bar .el-tag')).toContainText(`配置版本 ${before.version}`)
    const primaryItem = itemOf('主按钮档位（单击表态）')
    await expect(primaryItem.locator('.el-select')).toContainText(KIND_LABELS[beforePrimary]!)

    // 1) 取消一个非主档位并保存。
    const reason1 = `E2E 多选表态档位：取消一个非主档（run=${state.runId}）`
    await chooseReactionKinds(targetKinds)
    await page.locator('.v2-forum-settings textarea').fill(reason1)
    const save1 = page.waitForResponse(res =>
      res.request().method() === 'PUT' && settingsPath(new URL(res.url())))
    await page.getByRole('button', { name: '保存设置' }).click()
    const saved1 = await save1
    expect(saved1.status(), '保存表态档位应 200').toBe(200)
    const saved1Body = (await saved1.json()) as ForumSettingsView
    expect(saved1Body.version).toBe(before.version + 1)
    expect(String(saved1Body.values[REACTION_KEY]).split(',').filter(Boolean).sort()).toEqual([...targetKinds].sort())
    expect(String(saved1Body.values[PRIMARY_REACTION_KEY])).toBe(beforePrimary)
    await expect(page.locator('.v2-forum-settings__bar .el-tag')).toContainText(`配置版本 ${before.version + 1}`)

    // 2) 刷新回读：取消的档位未勾选，其余仍勾选，主按钮仍原档。
    const reload1 = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.reload()
    await reload1
    const removedCheckbox = itemOf('面板可见档位').locator('.el-checkbox').filter({ hasText: KIND_LABELS[removedKind!]! }).first()
    expect((await removedCheckbox.getAttribute('class') ?? '').includes('is-checked'), '刷新后取消的档位应保持未勾选').toBe(false)
    for (const kind of targetKinds) {
      const cb = itemOf('面板可见档位').locator('.el-checkbox').filter({ hasText: KIND_LABELS[kind]! }).first()
      expect((await cb.getAttribute('class') ?? '').includes('is-checked'), `刷新后 ${KIND_LABELS[kind]} 仍应勾选`).toBe(true)
    }
    await expect(itemOf('主按钮档位（单击表态）').locator('.el-select')).toContainText(KIND_LABELS[beforePrimary]!)

    // 3) 重新勾选恢复原集合并保存。
    const reason2 = `E2E 多选表态档位：恢复原集合（run=${state.runId}）`
    await chooseReactionKinds(beforeKinds)
    await page.locator('.v2-forum-settings textarea').fill(reason2)
    const save2 = page.waitForResponse(res =>
      res.request().method() === 'PUT' && settingsPath(new URL(res.url())))
    await page.getByRole('button', { name: '保存设置' }).click()
    const saved2 = await save2
    expect(saved2.status(), '恢复表态档位应 200').toBe(200)
    const saved2Body = (await saved2.json()) as ForumSettingsView
    expect(saved2Body.version).toBe(before.version + 2)
    expect(String(saved2Body.values[REACTION_KEY]).split(',').filter(Boolean).sort()).toEqual([...beforeKinds].sort())
    expect(String(saved2Body.values[PRIMARY_REACTION_KEY])).toBe(beforePrimary)
    restored = true
    const reload2 = page.waitForResponse(res =>
      res.request().method() === 'GET' && settingsPath(new URL(res.url())) && res.status() === 200)
    await page.reload()
    await reload2
    const restoredCb = itemOf('面板可见档位').locator('.el-checkbox').filter({ hasText: KIND_LABELS[removedKind!]! }).first()
    expect((await restoredCb.getAttribute('class') ?? '').includes('is-checked'), '恢复后刷新应重新勾选').toBe(true)
  } finally {
    if (!restored) {
      try {
        const now = await currentSettings(token)
        const overrides: Record<string, number | string> = {}
        if (String(now.values[REACTION_KEY] ?? '') !== beforeKinds.join(',')) overrides[REACTION_KEY] = beforeKinds.join(',')
        if (String(now.values[PRIMARY_REACTION_KEY] ?? '') !== beforePrimary) overrides[PRIMARY_REACTION_KEY] = beforePrimary
        if (Object.keys(overrides).length > 0) {
          await apiSend('PUT', '/api/v2/admin/forum/settings', {
            token,
            idempotencyKey: randomUUID(),
            body: { expectedVersion: now.version, reason: `E2E 清理恢复表态档位（run=${state.runId}）`, overrides },
          })
        }
      } catch {
        // 清理失败不掩盖主断言错误。
      }
    }
  }
})
