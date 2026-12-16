import { expect, test } from '@playwright/test'
import { clearSession } from './support/browser'

/**
 * 14.3 登录入口与匿名守卫（不发登录请求，不消耗 login 桶）。
 * 真实登录链路在 preflight.spec.ts 里跑；这里守住匿名守卫、表单必填与验证码加载。
 */
test.describe('14.3 后台登录入口与匿名守卫', () => {
  test.beforeEach(async ({ page }) => {
    await clearSession(page)
  })

  test('匿名访问根路径与业务页都被守卫落到 /v2/session，登录表单与验证码可见', async ({ page }) => {
    await page.goto('/')
    await expect(page).toHaveURL(/\/v2\/session$/)
    await expect(page.locator('[data-test="login-identifier"]')).toBeVisible()
    await expect(page.locator('[data-test="login-credential"]')).toBeVisible()
    await expect(page.locator('[data-test="login-captcha"]')).toBeVisible()
    await expect(page.locator('[data-test="login-captcha-image"] img')).toBeVisible()
    await expect(page.locator('.v2-login-page__title')).toContainText('管理员登录')

    await page.goto('/v2/users')
    await expect(page).toHaveURL(/\/v2\/session$/)

    await page.goto('/definitely-not-a-page')
    await expect(page).toHaveURL(/\/v2\/session$/)
  })

  test('空表单与缺验证码都先在前端拦下并给出明确提示，不会发登录请求', async ({ page }) => {
    const loginRequests: string[] = []
    page.on('request', req => {
      if (req.method() === 'POST' && new URL(req.url()).pathname === '/api/v2/auth/login') {
        loginRequests.push(req.url())
      }
    })
    await page.goto('/v2/session')
    await expect(page.locator('[data-test="login-captcha-image"] img')).toBeVisible()

    await page.locator('[data-test="login-submit"]').click()
    await expect(page.locator('.el-message').last()).toContainText('手机号/账号和密码都不能为空')

    await page.locator('[data-test="login-identifier"]').fill('13900000000')
    await page.locator('[data-test="login-credential"]').fill('Not-A-Real-Password-1')
    await page.locator('[data-test="login-submit"]').click()
    await expect(page.locator('.el-message').last()).toContainText('请输入图形验证码')

    await expect(page).toHaveURL(/\/v2\/session$/)
    expect(loginRequests, '两次前端拦截都不应触达登录接口').toHaveLength(0)
  })
})
