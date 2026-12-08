/**
 * 低代码首屏性能测量（编辑器 / 生产 H5 页面，gzip 口径）。
 *
 * 背景：Vite `preview` 默认不压缩 JS，用它测 LCP 会把传输成本放大 2–3 倍；
 * 本脚本内置 gzip 静态服务（可代理真实 `/api/v2/**`），把"压缩后真实成本"和
 * "网络/CPU 瓶颈"分开。编辑器用线上同构的健康 API mock，避免 500 触发鉴权重试。
 *
 * 用法（仓库根目录）：
 *   node scripts/v2/measure-lowcode-perf.mjs --mode=editor --dist=apps/admin/dist
 *   node scripts/v2/measure-lowcode-perf.mjs --mode=h5 --dist=apps/mini-program/dist \
 *     --api=http://127.0.0.1:8082 --token-file=apps/admin/tmp-token.txt --runs=20
 *
 * 说明：--token-file 里放 staging 登录返回的 accessToken；脚本按 Taro H5 的
 * `{data: value}` 包装写入 localStorage，不会打印 token。测量结果含 LCP/FCP/
 * 传输字节/长任务/资源明细；--runs>1 时输出成功次数与 pageerror。
 */
import http from 'node:http'
import { createRequire } from 'node:module'
import { readFileSync, existsSync, statSync } from 'node:fs'
import { join, extname, resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import { gzipSync } from 'node:zlib'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
const requireFromAdmin = createRequire(join(repoRoot, 'apps/admin/package.json'))
const { chromium } = requireFromAdmin('@playwright/test')

const args = Object.fromEntries(
  process.argv.slice(2).map((a) => {
    const [k, ...v] = a.replace(/^--/, '').split('=')
    return [k, v.length ? v.join('=') : true]
  }),
)
const mode = String(args.mode ?? 'editor')
const dist = resolve(repoRoot, String(args.dist ?? (mode === 'editor' ? 'apps/admin/dist' : 'apps/mini-program/dist')))
const apiTarget = args.api ? String(args.api) : null
const tokenFile = args['token-file'] ? resolve(repoRoot, String(args['token-file'])) : null
const cpu = Number(args.cpu ?? 4)
const downKbps = Number(args.down ?? 1600)
const latency = Number(args.latency ?? 150)
const waitMs = Number(args.wait ?? 12000)
const runs = Number(args.runs ?? 1)
const blockLocale = args['block-locale'] === true
const locale = String(args.locale ?? 'en-US')
const outFile = args.out ? resolve(repoRoot, String(args.out)) : null

if (!existsSync(join(dist, 'index.html'))) {
  console.error(`[perf] dist 缺少 index.html: ${dist}`)
  process.exit(2)
}

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript',
  '.css': 'text/css',
  '.json': 'application/json',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.woff2': 'font/woff2',
}
const COMPRESSIBLE = new Set(['.html', '.js', '.css', '.json', '.svg'])

function proxyApi(req, res) {
  if (!apiTarget) {
    res.writeHead(502, { 'Content-Type': 'application/json' })
    res.end(JSON.stringify({ code: 'NO_API_TARGET', message: '未配置 --api' }))
    return
  }
  const target = new URL(req.url, apiTarget)
  const up = http.request(
    target,
    { method: req.method, headers: { 'X-Client-Version': '2.0.0', ...req.headers, host: target.host } },
    (r) => {
      res.writeHead(r.statusCode || 502, r.headers)
      r.pipe(res)
    },
  )
  up.on('error', (e) => {
    res.writeHead(502, { 'Content-Type': 'application/json' })
    res.end(JSON.stringify({ code: 'API_UNREACHABLE', message: e.message }))
  })
  req.pipe(up)
}

const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x')
  if (u.pathname.startsWith('/api/v2/')) {
    proxyApi(req, res)
    return
  }
  if (u.pathname.startsWith('/editor-preview-v3')) {
    res.writeHead(302, { Location: 'http://127.0.0.1:10086' + u.pathname + u.search })
    res.end()
    return
  }
  let p = join(dist, decodeURIComponent(u.pathname))
  if (!p.startsWith(dist) || !existsSync(p) || statSync(p).isDirectory()) p = join(dist, 'index.html')
  const ext = extname(p)
  const body = readFileSync(p)
  const ae = String(req.headers['accept-encoding'] ?? '')
  let out = body
  let encoding = null
  if (COMPRESSIBLE.has(ext) && ae.includes('gzip') && body.length > 1024) {
    out = gzipSync(body, { level: 9 })
    encoding = 'gzip'
  }
  const headers = { 'Content-Type': MIME[ext] ?? 'application/octet-stream', 'Cache-Control': 'no-cache' }
  if (encoding) {
    headers['Content-Encoding'] = encoding
    headers.Vary = 'Accept-Encoding'
  }
  headers['Content-Length'] = out.length
  res.writeHead(200, headers)
  res.end(out)
})

function editorMock(route) {
  const path = new URL(route.request().url()).pathname
  const json = (body) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  if (path.endsWith('/auth/permissions')) return json({ source: 'BUILTIN', keys: ['miniapp.editor', 'overview.read'] })
  if (path.endsWith('/auth/me')) {
    return json({ id: 'e2e-admin', name: 'E2E', role: 'PLATFORM_ADMIN', tenantId: 't-e2e', schoolId: 's-e2e', permissions: [] })
  }
  return json({ items: [], hasMore: false, nextCursor: null })
}

const token = tokenFile ? readFileSync(tokenFile, 'utf8').trim() : null
const results = []

await new Promise((done) => server.listen(0, '127.0.0.1', done))
const port = server.address().port
const url =
  String(args.url ?? '') ||
  (mode === 'editor' ? `http://127.0.0.1:${port}/v2/editor-v3?templateKey=campus-home-v1` : `http://127.0.0.1:${port}/#/settings-lowcode`)

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({
  viewport: { width: 390, height: 844 },
  deviceScaleFactor: mode === 'h5' ? 3 : 2,
  isMobile: mode === 'h5',
  hasTouch: mode === 'h5',
  locale,
  userAgent:
    mode === 'h5'
      ? 'Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36'
      : undefined,
})
await context.addInitScript(
  ({ t, modeArg, localeArg }) => {
    if (modeArg === 'h5') {
      // Taro H5 storage shape is localStorage[key] = JSON.stringify({ data })；显式固定语言，
      // 避免 Playwright 默认 en-US 让页面去拉三语动态包，把“中文用户首屏”和“英文首次切换”混成一个数。
      localStorage.setItem('feige.mini.locale', JSON.stringify({ data: localeArg }))
    }
    if (modeArg === 'editor' && !t) {
      sessionStorage.setItem('v2_access_token', 'measure-token')
      localStorage.setItem('v2_refresh_token', 'measure-refresh-placeholder')
      return
    }
    if (t) {
      localStorage.setItem('v2_access_token', JSON.stringify({ data: t }))
      localStorage.setItem('v2_refresh_token', JSON.stringify({ data: 'measure-refresh-placeholder' }))
    }
  },
  { t: token, modeArg: mode, localeArg: locale },
)
if (mode === 'editor') await context.route('**/api/v2/**', editorMock)

const page = await context.newPage()
const cdp = await context.newCDPSession(page)
await cdp.send('Network.enable')
/**
 * 默认冷启动口径：每次 run 禁用 HTTP 缓存。低代码 H5 的指纹资源是 immutable 30d，
 * 不禁缓存会把第 2、3 次跑成“只传 API 的暖启动”，得出 1.8s 的假达标。
 * 要测热启动（Service Worker/回访）显式传 --cold=false。
 */
if (args.cold !== 'false') await cdp.send('Network.setCacheDisabled', { cacheDisabled: true })
await cdp.send('Network.emulateNetworkConditions', {
  offline: false,
  downloadThroughput: (downKbps * 1024) / 8,
  uploadThroughput: (750 * 1024) / 8,
  latency,
})
await cdp.send('Emulation.setCPUThrottlingRate', { rate: cpu })
if (blockLocale) for (const n of ['content-', 'errand-', 'user-', 'trade-', 'social-', 'payment-', 'course-', 'ai-', 'validation-', 'admin-Xzt60Jrf']) {
  await page.route('**/assets/' + n + '*.js', (r) => r.abort())
}
await page.addInitScript(() => {
  window.__perf = { lcp: [], longTasks: [] }
  new PerformanceObserver((list) => {
    for (const e of list.getEntries()) {
      window.__perf.lcp.push({
        start: Math.round(e.startTime),
        size: e.size,
        el: e.element ? e.element.tagName + '.' + String(e.element.className).slice(0, 50) : '?',
        text: e.element ? e.element.textContent?.trim().slice(0, 60) : '',
        html: e.element ? e.element.outerHTML.slice(0, 160) : '',
      })
    }
  }).observe({ type: 'largest-contentful-paint', buffered: true })
  new PerformanceObserver((list) => {
    for (const e of list.getEntries()) window.__perf.longTasks.push(Math.round(e.duration))
  }).observe({ type: 'longtask', buffered: true })
})

const issues = []
for (let i = 0; i < runs; i += 1) {
  if (i > 0) await page.goto('about:blank')
  const t0 = Date.now()
  page.removeAllListeners('pageerror')
  page.on('pageerror', (e) => {
    // 批量测量切 about:blank 时，部分 Chromium 会报 localStorage 不可访问；这不是被测页面的错误。
    if (e.message.includes("Failed to read the 'localStorage' property")) return
    issues.push(e.message.slice(0, 100))
  })
  await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 60000 }).catch((e) => issues.push('goto:' + e.message.slice(0, 100)))
  await page.waitForTimeout(waitMs)
  const perf = await page.evaluate((modeArg) => {
    const nav = performance.getEntriesByType('navigation')[0]
    const res = performance.getEntriesByType('resource')
    const body = document.body.innerText
    const lcpStart = Math.round(window.__perf.lcp.at(-1)?.start ?? 0)
    return {
      lcp: window.__perf.lcp,
      fcp: Math.round(performance.getEntriesByName('first-contentful-paint')[0]?.startTime ?? 0),
      domContentLoaded: Math.round(nav?.domContentLoadedEventEnd ?? 0),
      load: Math.round(nav?.loadEventEnd ?? 0),
      transferTotal: res.reduce((s, r) => s + (r.transferSize || 0), 0),
      /**
       * 首屏传输口径：只计在 LCP 绘制之前完成下载的资源。后台空闲预取/延后 i18n 域包
       * 不属于首屏成本；用 12s 窗口的总传输量会把它们算进来，得出“LCP 已达标但包超 500KB”的假冲突。
       */
      transferBeforeLcp: res
        .filter((r) => (r.responseEnd || 0) <= lcpStart)
        .reduce((s, r) => s + (r.transferSize || 0), 0),
      resourcesBeforeLcp: res.filter((r) => (r.responseEnd || 0) <= lcpStart).length,
      longTaskTotal: window.__perf.longTasks.reduce((a, b) => a + b, 0),
      resources: res
        .map((r) => ({
          name: r.name.split('/').pop(),
          transfer: Math.round(r.transferSize || 0),
          start: Math.round(r.startTime),
          duration: Math.round(r.duration),
          encoded: r.encodedBodySize,
          decoded: r.decodedBodySize,
        }))
        .sort((a, b) => b.transfer - a.transfer)
        .slice(0, 12),
      title: document.title,
      text: body.slice(0, 160),
      ok: modeArg === 'editor'
        ? body.includes('组件') || body.includes('模板')
        : (body.includes('通知与消息') || body.includes('Notification preferences')) && !body.includes('页面暂时无法加载'),
    }
  }, mode)
  results.push({ ...perf, elapsedMs: Date.now() - t0, ok: perf.ok })
}

await browser.close()
server.close()
const summary = {
  mode,
  url,
  dist,
  cpu,
  network: { downKbps, latency },
  runs,
  success: results.filter((r) => r.ok).length,
  issues,
  first: results[0],
  avgLcp: Math.round(results.reduce((s, r) => s + (r.lcp.at(-1)?.start ?? 0), 0) / results.length),
  avgTransfer: Math.round(results.reduce((s, r) => s + r.transferTotal, 0) / results.length),
  avgTransferBeforeLcp: Math.round(results.reduce((s, r) => s + r.transferBeforeLcp, 0) / results.length),
}
const display = { ...summary, first: { ...summary.first, resources: summary.first.resources } }
console.log(JSON.stringify(display, null, 2))
if (outFile) {
  const { mkdirSync, writeFileSync } = await import('node:fs')
  mkdirSync(dirname(outFile), { recursive: true })
  writeFileSync(outFile, JSON.stringify(summary, null, 2))
}
