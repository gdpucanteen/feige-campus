/**
 * 浏览器侧夹具：会话注入、验证码路由替身与真实登录表单操作。
 *
 * 登录接口本身不打桩：只把 `GET /api/v2/auth/captcha` 换成一张「已知答案」的图，
 * 登录请求照常发给 8082 后端，由真实的 BCrypt 校验、验证码一次性消费与角色签发决定结果。
 */
import type { Page } from '@playwright/test'
import { CAPTCHA_CODE, E2E_PASSWORD, insertCaptchaRow, uuidv7, type E2eAccountState } from './e2e-env'

/** 合法 1×1 透明 PNG；验证码显示只用于占位，答案由 `CAPTCHA_CODE` 决定。 */
const TINY_PNG_DATA_URL
  = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII='

/** 把 V2 accessToken 注入 sessionStorage，模拟同标签页已登录（refreshToken 不落盘）。 */
export async function installSession(page: Page, accessToken: string): Promise<void> {
  await page.addInitScript((token: string) => {
    window.sessionStorage.setItem('v2_access_token', token)
  }, accessToken)
}

/** 清空 V2 会话存储，保证匿名态（accessToken 在 sessionStorage，refreshToken 在 localStorage）。 */
export async function clearSession(page: Page): Promise<void> {
  await page.addInitScript(() => {
    window.sessionStorage.clear()
    window.localStorage.removeItem('v2_refresh_token')
  })
}

/** 让登录页拿到一张答案已知的图形验证码；同时把对应行写进隔离库。返回 captchaId。 */
export async function useFixtureCaptcha(page: Page): Promise<string> {
  const captchaId = uuidv7()
  insertCaptchaRow(captchaId)
  await page.route('**/api/v2/auth/captcha', async route => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        captchaId,
        imagePngDataUrl: TINY_PNG_DATA_URL,
        expiresInSeconds: 300,
      }),
    })
  })
  return captchaId
}

/** 在 `/v2/session` 填表并提交；不等待导航（由调用者断言登录结果）。 */
export async function submitLoginForm(page: Page, account: E2eAccountState): Promise<void> {
  // el-input 把 `data-test` 透传到内层 input 本身，选择器不要再包一层 `input`。
  await page.locator('[data-test="login-identifier"]').fill(account.phone)
  await page.locator('[data-test="login-credential"]').fill(E2E_PASSWORD)
  await page.locator('[data-test="login-captcha"]').fill(CAPTCHA_CODE)
  await page.locator('[data-test="login-submit"]').click()
}
