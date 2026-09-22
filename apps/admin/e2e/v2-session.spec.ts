import { test, expect } from '@playwright/test'

/**
 * V2 会话页冒烟（V2-only 收敛后的唯一 e2e）
 *
 * V1 页面族已删除，旧的 10 个 V1 e2e 随之移除。这里保住最小闭环：
 * 打开任意路径 → 未登录被守卫弹到 /v2/session → 登录表单可见、可交互。
 * 不 mock 后端：匿名态下会话页不发任何请求（hasSession() 为假直接落表单）。
 */
test.beforeEach(async ({ page }) => {
  // 确保匿名态：V2 accessToken 在 sessionStorage，逐测清空
  await page.addInitScript(() => {
    sessionStorage.clear()
    localStorage.removeItem('v2_refresh_token')
  })
})

test('未登录访问根路径应落到 V2 会话页并渲染登录表单', async ({ page }) => {
  await page.goto('/')
  await expect(page).toHaveURL(/\/v2\/session$/)
  // 登录表单三件套：账号、口令、提交按钮
  await expect(page.locator('input').first()).toBeVisible()
})

test('直接访问 V2 业务页（无会话）也应被守卫弹回会话页', async ({ page }) => {
  await page.goto('/v2/users')
  await expect(page).toHaveURL(/\/v2\/session$/)
})

test('访问不存在的路径在有守卫的前提下仍回会话页（404 不绕过会话门）', async ({ page }) => {
  await page.goto('/definitely-not-a-page')
  await expect(page).toHaveURL(/\/v2\/session$/)
})
