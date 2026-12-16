import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { expect, test } from '@playwright/test'
import { clearSession, submitLoginForm, useFixtureCaptcha } from './support/browser'
import {
  ADMIN_DIR,
  API_BASE,
  API_VERSION,
  PREVIEW_ORIGIN,
  readState,
  SHANGHAI_BOUNDARY_INPUTS,
} from './support/e2e-env'

/**
 * PM10 预检（14.3）：在跑业务用例前先证明「浏览器 / 时区 / 版本 / API 目标 / 登录环境」都对。
 *
 * 断言对象是真实浏览器、真实预览站与真实后端：
 *  - `Intl.DateTimeFormat().resolvedOptions().timeZone` 必须是 Asia/Shanghai（Playwright `use.timezoneId` 生效）；
 *  - UTC 执行器上，上海 00:00 与 08:00 属于不同的业务日/时段；
 *  - 应用版本来自 apps/admin/package.json，且请求头 `X-Client-Version` 与之一致；
 *  - 浏览器经 3100 预览站同源代理打到 8082 后端（`/api/v2/health/ready` 同源可达）；
 *  - 用真实登录表单 + 真实 BCrypt 验证码校验登录为甲校校管，读回 role/tenantId/tenantName。
 */
test.describe('14.3 preflight：运行环境、版本、API 目标与登录身份', () => {
  test('时区、版本、API 目标与登录身份全部成立', async ({ page, request }, testInfo) => {
    const state = readState()
    const admin = state.accounts.adminA
    const packageVersion = (JSON.parse(readFileSync(resolve(ADMIN_DIR, 'package.json'), 'utf8')) as { version: string }).version

    // 1) 时区：浏览器进程时区必须由 Playwright 的 timezoneId 固定为上海。
    const captchaRequestPromise = page.waitForRequest(req =>
      req.method() === 'GET' && new URL(req.url()).pathname === '/api/v2/auth/captcha')
    await useFixtureCaptcha(page)
    await clearSession(page)
    await page.goto('/v2/session')
    await expect(page.locator('[data-test="login-identifier"]')).toBeVisible()

    const browserTimezone = await page.evaluate(() => Intl.DateTimeFormat().resolvedOptions().timeZone)
    expect(browserTimezone, '浏览器时区必须是 Asia/Shanghai（use.timezoneId）').toBe('Asia/Shanghai')

    // 2) UTC 执行器上的上海业务换日：00:00 与 08:00 各自落点。
    const boundary = await page.evaluate((inputs: { midnight: string; morning: string }) => {
      const parts = (iso: string) => {
        const fmt = new Intl.DateTimeFormat('en-GB', {
          timeZone: 'Asia/Shanghai',
          year: 'numeric',
          month: '2-digit',
          day: '2-digit',
          hour: '2-digit',
          minute: '2-digit',
          hourCycle: 'h23',
        })
        return Object.fromEntries(fmt.formatToParts(new Date(iso)).map(part => [part.type, part.value]))
      }
      return {
        midnight: parts(inputs.midnight),
        morning: parts(inputs.morning),
        utcDateAtMidnight: new Date(inputs.midnight).getUTCDate(),
      }
    }, SHANGHAI_BOUNDARY_INPUTS)
    expect(boundary.midnight).toMatchObject({ year: '2026', month: '12', day: '16', hour: '00', minute: '00' })
    expect(boundary.morning).toMatchObject({ year: '2026', month: '12', day: '16', hour: '08', minute: '00' })
    expect(boundary.utcDateAtMidnight, '输入时刻在 UTC 仍是 15 日：上海 00:00 属于次日业务日').toBe(15)

    // 3) 应用版本：package.json 版本 = 请求头 X-Client-Version；也一并核对版本号格式。
    expect(packageVersion).toBe(API_VERSION)
    const captchaRequest = await captchaRequestPromise
    expect(captchaRequest.headers()['x-client-version']).toBe(packageVersion)
    expect(packageVersion).toMatch(/^\d+\.\d+\.\d+$/)

    // 4) API 目标：浏览器请求同源打到 3100，由预览站代理到后端；后端 readiness 同源可达。
    expect(new URL(captchaRequest.url()).origin).toBe(PREVIEW_ORIGIN)
    if (process.env.V2_ADMIN_PROXY_TARGET) {
      expect(process.env.V2_ADMIN_PROXY_TARGET.replace(/\/$/, '')).toBe(API_BASE)
    }
    const directHealth = await request.get(`${API_BASE}/api/v2/health/ready`, {
      headers: { 'X-Client-Version': packageVersion },
    })
    expect(directHealth.status(), `后端 ${API_BASE} readiness 必须 200`).toBe(200)
    expect((await directHealth.json()) as { status: string }).toMatchObject({ status: 'UP' })
    const proxiedHealth = await request.get('/api/v2/health/ready', {
      headers: { 'X-Client-Version': packageVersion },
    })
    expect(proxiedHealth.status(), '经 3100 预览站代理的同一个 readiness 点必须 200').toBe(200)
    expect((await proxiedHealth.json()) as { status: string }).toMatchObject({ status: 'UP' })

    // 5) 登录环境：真实表单提交 → 后端登录 200 → /auth/me 返回 SCHOOL_ADMIN + 甲校。
    // login 桶容量 5/分钟：整跑夹具（globalSetup + 其他用例）可能先把桶打满，
    // 这里对 429 按 Retry-After 等桶补充后重填表单（验证码行在 429 时未被消费），不绕过限流。
    const meResponsePromise = page.waitForResponse(res =>
      res.request().method() === 'GET' && new URL(res.url()).pathname === '/api/v2/auth/me')
    let loginResponse = null as Awaited<ReturnType<typeof page.waitForResponse>> | null
    for (let attempt = 1; attempt <= 3; attempt++) {
      const loginResponsePromise = page.waitForResponse(res =>
        res.request().method() === 'POST' && new URL(res.url()).pathname === '/api/v2/auth/login')
      await submitLoginForm(page, admin)
      loginResponse = await loginResponsePromise
      if (loginResponse.status() !== 429 || attempt === 3) break
      const retryAfter = Number(loginResponse.headers()['retry-after'] ?? '12')
      const waitSeconds = Number.isFinite(retryAfter) && retryAfter > 0 ? Math.min(30, Math.ceil(retryAfter) + 1) : 12
      await page.waitForTimeout(waitSeconds * 1000)
      await expect(page.locator('[data-test="login-identifier"]')).toBeVisible()
    }
    expect(loginResponse?.status(), '真实登录应 200（验证码行答案已知，经 BCrypt 校验）').toBe(200)
    const meResponse = await meResponsePromise
    expect(meResponse.status()).toBe(200)
    const me = (await meResponse.json()) as {
      userId: string
      nickname: string
      role: string
      tenantId: string
      tenantName?: string
      crossTenantReadOnly?: boolean
    }
    expect(me).toMatchObject({
      userId: admin.accountId,
      role: 'SCHOOL_ADMIN',
      tenantId: '1',
    })
    expect(me.tenantName, '登录身份必须带出当前学校名称').toBeTruthy()

    // 登录页在“已认证”态展示账号、角色与学校；不是直接跳走。
    await expect(page.locator('[data-test="enter-console"]')).toBeVisible()
    const pageText = await page.locator('.v2-login-page__card').innerText()
    expect(pageText).toContain(admin.nickname)
    expect(pageText).toContain('校方管理员')
    expect(pageText).toContain(me.tenantName ?? '')
    await expect(page.locator('[data-test="login-identifier"]')).toHaveCount(0)

    // 进入控制台后落运营概况（菜单入口存在且可见）。
    // 登录页在“已认证”态会短暂重渲染，原生 click 指向性等待容易遇到元素被替换；
    // 这里直接调用按钮的 DOM click（仍是组件自己的 @click="enterConsole" 处理器）。
    await page.locator('[data-test="enter-console"]').evaluate((el: HTMLElement) => el.click())
    await expect(page).toHaveURL(/\/v2\/overview$/)
    await expect(page.locator('.sider-menu')).toContainText('运营概况')

    testInfo.annotations.push({ type: 'e2e', description: `runId=${state.runId}; timezone=${browserTimezone}; app=${packageVersion}; api=${API_BASE}` })
  })
})
