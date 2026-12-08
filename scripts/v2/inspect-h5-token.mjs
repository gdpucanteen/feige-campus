import { createRequire } from 'node:module'
import { resolve } from 'node:path'
const require = createRequire(resolve('apps/admin/package.json'))
const { chromium } = require('@playwright/test')
const token = require('node:fs').readFileSync('audit-evidence/g7-token.txt', 'utf8').trim()
const b = await chromium.launch()
const c = await b.newContext({ viewport: { width: 390, height: 844 } })
await c.addInitScript((t) => {
  localStorage.setItem('v2_access_token', JSON.stringify({ data: t }))
  localStorage.setItem('feige.mini.locale', JSON.stringify({ data: 'zh-CN' }))
}, token)
const p = await c.newPage()
p.on('request', (r) => {
  if (r.url().includes('/api/v2/')) console.log('REQ', r.method(), r.url(), 'AUTH', r.headers()['authorization'] ? 'yes' : 'no')
})
await p.goto('http://127.0.0.1:10086/#/v2/pages/settings/index', { waitUntil: 'networkidle' })
await p.waitForTimeout(1000)
console.log('URL', p.url())
console.log('STORAGE', await p.evaluate(() => Object.fromEntries(Object.entries(localStorage).slice(0, 20))))
console.log('HTML', (await p.locator('body').innerText()).slice(0, 200))
await b.close()
