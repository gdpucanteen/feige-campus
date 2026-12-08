// 在公开 staging H5 的 editor-preview-v3 上，用 staging runtime 的真实 schema 覆写 themeRef=night，
// 截取暗色渲染。只读 runtime，不追加 revision、不 PUBLISH，不改任何线上页面。
// 用法：$env:H5_BASE='http://localhost:8080'; node scripts/v2/capture-staging-dark-preview.mjs --token-file=...
import { createRequire } from 'node:module'
import { readFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { resolve } from 'node:path'

const require = createRequire(resolve('apps/admin/package.json'))
const { chromium } = require('@playwright/test')

const BASE = process.env.H5_BASE ?? 'http://localhost:8080'
const OUT = resolve('audit-evidence/lowcode-staging-dark-preview')
const token = readFileSync(resolve(process.argv.find((a) => a.startsWith('--token-file='))?.split('=')[1] ?? 'audit-evidence/g7-token.txt'), 'utf8').trim()
const NIGHT = 'theme-campus-night-v1'

const coverage = JSON.parse(readFileSync(resolve('audit-evidence/lowcode-staging-templates/coverage.json'), 'utf8'))
mkdirSync(OUT, { recursive: true })

async function runtime(pageKey) {
  const res = await fetch(`${BASE}/api/v2/lowcode/pages/${pageKey}/runtime`, {
    headers: { Authorization: `Bearer ${token}`, 'X-Client-Version': '2.0.0' },
  })
  if (!res.ok) throw new Error(`${pageKey} runtime ${res.status}`)
  return res.json()
}

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ viewport: { width: 375, height: 812 }, locale: 'zh-CN' })
await context.addInitScript(({ t }) => {
  localStorage.setItem('v2_access_token', JSON.stringify({ data: t }))
  localStorage.setItem('feige.mini.locale', JSON.stringify({ data: 'zh-CN' }))
}, { t: token })
const page = await context.newPage()
const results = []

for (const item of coverage) {
  const pageKey = item.pageKey
  try {
    const payload = await runtime(pageKey)
    const schema = JSON.parse(JSON.stringify(typeof payload.schema === 'string' ? JSON.parse(payload.schema) : payload.schema))
    const beforeTheme = schema.themeRef ?? ''
    schema.themeRef = NIGHT
    await page.setViewportSize({ width: 375, height: 812 })
    await page.goto(`${BASE}/?embed=1&chrome=0#/editor-preview-v3`, { waitUntil: 'domcontentloaded', timeout: 45_000 })
    await page.waitForSelector('.lowcode-preview-v3', { timeout: 15_000 })
    await page.evaluate(({ schema, pageKey }) => {
      const bc = new BroadcastChannel('feige-lowcode-v3-preview')
      bc.postMessage({
        type: 'lowcode-v3-document',
        schema,
        pageKey,
        theme: 'dark',
        global: {},
        sourceId: 'dark-audit',
        revision: 1,
      })
      bc.close()
    }, { schema, pageKey })
    await page.waitForFunction(() => document.querySelector('.lowcode-preview-v3')?.getAttribute('data-editor-theme') === 'dark', null, { timeout: 10_000 })
    await page.waitForTimeout(800)
    const widths = [375, 768, 1024]
    for (const width of widths) {
      await page.setViewportSize({ width, height: width === 375 ? 812 : width === 768 ? 1024 : 900 })
      await page.waitForTimeout(500)
      await page.screenshot({ path: `${OUT}/${item.templateKey}-${width}-dark.png`, fullPage: true })
    }
    results.push({
      pageKey,
      templateKey: item.templateKey,
      revision: payload.revision,
      beforeTheme,
      renderedTheme: NIGHT,
      base: BASE,
      widths,
      ok: true,
    })
    console.error(`[dark-preview] ok ${pageKey} rev=${payload.revision} ${beforeTheme} -> ${NIGHT}`)
  } catch (e) {
    results.push({ pageKey, templateKey: item.templateKey, ok: false, error: String(e.message).slice(0, 300) })
    console.error(`[dark-preview] fail ${pageKey}: ${String(e.message).slice(0, 160)}`)
  }
}

await browser.close()
const summary = { generatedAt: new Date().toISOString(), base: BASE, theme: NIGHT, coverage: results.length, ok: results.filter((r) => r.ok).length, results }
writeFileSync(`${OUT}/summary.json`, JSON.stringify(summary, null, 2))
console.log(JSON.stringify({ base: BASE, coverage: results.length, ok: summary.ok, out: OUT }, null, 2))
