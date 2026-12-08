import { createRequire } from 'node:module'
import { resolve } from 'node:path'
import { readFileSync } from 'node:fs'
const require = createRequire(resolve('apps/admin/package.json'))
const { chromium } = require('@playwright/test')
const token = readFileSync('audit-evidence/g7-token.txt', 'utf8').trim()
const b = await chromium.launch()
const c = await b.newContext({ viewport: { width: 390, height: 844 } })
await c.addInitScript((t) => {
  localStorage.setItem('v2_access_token', JSON.stringify({ data: t }))
  localStorage.setItem('feige.mini.locale', JSON.stringify({ data: 'zh-CN' }))
}, token)
const p = await c.newPage()
p.on('request', (r) => {
  if (r.url().includes('/lowcode/')) console.log('LCREQ', r.url())
})
p.on('response', (r) => {
  if (r.url().includes('/lowcode/')) console.log('LCRES', r.status(), r.url())
})
await p.goto('http://127.0.0.1:10086/#/settings-lowcode', { waitUntil: 'networkidle' })
await p.waitForTimeout(1000)
console.log('URL', p.url())
console.log('CLASSES', await p.evaluate(() => Array.from(new Set(Array.from(document.querySelectorAll('div,view')).map(e => e.className).filter(c => typeof c === 'string' && /lowcode|page/i.test(c)))).slice(0, 40)))
console.log('NODECOUNT', await p.locator('[data-node-id]').count())
console.log('BODY', (await p.locator('body').innerText()).slice(0, 200).replace(/\n/g, ' | '))
await b.close()
