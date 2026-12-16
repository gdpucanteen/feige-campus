import { expect, test, type Browser } from '@playwright/test'
import { API_VERSION, PREVIEW_ORIGIN } from './support/e2e-env'

const NGINX_ORIGIN = (process.env.E2E_NGINX_ORIGIN ?? 'http://admin.localhost:8080').replace(/\/$/, '')
/** Node 的 DNS 不解析 `*.localhost`（Chromium 会按规范解析到回环），可达性探测用回环 IP + Host 头。 */
const NGINX_PROBE_BASE = (process.env.E2E_NGINX_PROBE_BASE ?? 'http://127.0.0.1:8080').replace(/\/$/, '')
const NGINX_HOST = process.env.E2E_NGINX_HOST ?? 'admin.localhost:8080'

async function nginxReachable(): Promise<boolean> {
  try {
    const response = await fetch(`${NGINX_PROBE_BASE}/api/v2/health/ready`, {
      headers: { 'X-Client-Version': API_VERSION, Host: NGINX_HOST },
      signal: AbortSignal.timeout(3000),
    })
    return response.ok
  } catch {
    return false
  }
}

/**
 * 14.3 `/editor-preview-v3` 真实 nginx 同源预览路径（非 3100 dev 代理）：
 * 需要 `feige-v2-nginx` 容器（admin.localhost:8080）与 `apps/admin/dist`、`apps/mini-program/dist` 已构建。
 * 本机未起 nginx 时自动 skip，不拖垮 3100 预览站用例。
 *
 * 断言范围：真实 admin.localhost 宿主选择 server 块 → 后台静态资源全部 200、登录表单可见（匿名真实验证码 200）；
 * `/editor-preview-v3?...` 经 admin-preview.conf 代理 H5:8081 并注入 `history.replaceState`，浏览器落到
 * `#/editor-preview-v3?...` 的预览壳（无编辑器会话时展示“请先在 V3 编辑器打开 H5 预览”），无控制台/页面错误。
 * **不覆盖**：两标签并行改稿/发布/撤销/刷新与画布实时通道（需要编辑器草稿数据与双标签流程，仍记剩余）。
 */
test.describe('14.3 真实 nginx 同源预览（admin.localhost:8080）', () => {
  test('后台静态站与 /editor-preview-v3 注入在同源路径可用', async ({ browser }) => {
    test.skip(!(await nginxReachable()), `nginx 同源预览不可用（${NGINX_ORIGIN}）：需先在 docker-v2 起 nginx 并构建 admin/mini dist`)
    expect(PREVIEW_ORIGIN, '默认 3100 预览仍为基准目标；本用例显式走 nginx 8080').not.toBe(NGINX_ORIGIN)

    const context: Awaited<ReturnType<Browser['newContext']>> = await browser.newContext({
      baseURL: NGINX_ORIGIN,
      locale: 'zh-CN',
      timezoneId: 'Asia/Shanghai',
    })
    const page = await context.newPage()
    const failedRequests: string[] = []
    const pageErrors: string[] = []
    const assetStatuses: Array<{ path: string; status: number }> = []
    let captchaStatus = 0
    let captchaBody: { captchaId?: string; imagePngDataUrl?: string } = {}
    page.on('requestfailed', req => failedRequests.push(`${req.url()} :: ${req.failure()?.errorText ?? ''}`))
    page.on('pageerror', error => pageErrors.push(String(error).slice(0, 200)))
    page.on('response', async response => {
      const url = new URL(response.url())
      if (url.origin !== NGINX_ORIGIN) return
      if (/\.(js|css)$/.test(url.pathname)) assetStatuses.push({ path: url.pathname, status: response.status() })
      if (url.pathname === '/api/v2/auth/captcha') {
        captchaStatus = response.status()
        try {
          captchaBody = (await response.json()) as { captchaId?: string; imagePngDataUrl?: string }
        } catch { /* 留给断言 */ }
      }
    })

    try {
      // 1) 后台静态站：admin.localhost 命中 admin-preview.conf，匿名落到 /v2/session，表单可见。
      await page.goto('/v2/session')
      await expect(page.locator('[data-test="login-identifier"]')).toBeVisible()
      await expect(page.locator('[data-test="login-captcha-image"] img')).toBeVisible()
      expect(captchaStatus, '经 nginx 同源代理的真实验证码接口应 200').toBe(200)
      expect(captchaBody.captchaId, '验证码响应应带 captchaId').toMatch(/^[0-9a-f-]{36}$/)
      expect(captchaBody.imagePngDataUrl ?? '', '验证码响应应带 PNG data URL').toMatch(/^data:image\/png;base64,/)

      // 2) /editor-preview-v3：经 admin-preview.conf 代理到 H5 预览，HTML 被注入 replaceState，浏览器转 hash 路由。
      const previewResponse = page.waitForResponse(res =>
        res.request().method() === 'GET' && new URL(res.url()).pathname === '/editor-preview-v3')
      await page.goto('/editor-preview-v3?sourceId=probe&embed=1')
      const preview = await previewResponse
      expect(preview.status(), 'nginx 同源 /editor-preview-v3 应 200').toBe(200)
      expect(preview.headers()['content-type'] ?? '').toContain('text/html')
      await expect.poll(() => page.evaluate(() => window.location.hash), {
        message: '注入脚本应把 pathname+query 搬进 #/editor-preview-v3 路由',
      }).toBe('#/editor-preview-v3?sourceId=probe&embed=1')
      await expect(page).toHaveTitle(/页面预览/)
      // 无编辑器会话时预览壳给出明确引导，而不是空白页；有会话时由编辑器通道接管。
      await expect(page.locator('body')).toContainText('请先在 V3 编辑器打开 H5 预览')

      // 3) 同源资源与运行健康：静态资源全部 2xx，无失败请求/页面异常；后端 readiness 也能经 8080 同源到达。
      expect(assetStatuses.length, '预览应实际加载到 JS/CSS 资源').toBeGreaterThan(3)
      expect(
        assetStatuses.filter(entry => entry.status < 200 || entry.status >= 300),
        `存在非 2xx 同源资源：${JSON.stringify(assetStatuses.filter(entry => entry.status < 200 || entry.status >= 300))}`,
      ).toHaveLength(0)
      expect(failedRequests, `网络层失败请求：${failedRequests.join(' | ')}`).toHaveLength(0)
      expect(pageErrors, `页面错误：${pageErrors.join(' | ')}`).toHaveLength(0)
      const readiness = await page.evaluate(async (version: string) => {
        const response = await fetch('/api/v2/health/ready', { headers: { 'X-Client-Version': version } })
        return { status: response.status, body: await response.json() as { status: string } }
      }, API_VERSION)
      expect(readiness.status).toBe(200)
      expect(readiness.body).toMatchObject({ status: 'UP' })
    } finally {
      await context.close()
    }
  })
})
