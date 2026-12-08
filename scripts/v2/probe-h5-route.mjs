import { createRequire } from 'node:module'
import { resolve } from 'node:path'
import { readFileSync } from 'node:fs'
const require = createRequire(resolve('apps/admin/package.json'))
const { chromium } = require('@playwright/test')
const token = readFileSync('audit-evidence/g7-token.txt', 'utf8').trim()
const paths = process.argv.slice(2)
const b = await chromium.launch()
const c = await b.newContext({ viewport: { width: 390, height: 844 } })
await c.addInitScript((t) => {
  localStorage.setItem('v2_access_token', JSON.stringify({ data: t }))
  localStorage.setItem('feige.mini.locale', JSON.stringify({ data: 'zh-CN' }))
}, token)
for (const path of paths) {
  const p = await c.newPage()
  const errors = []
  p.on('pageerror', (e) => errors.push(String(e.message).slice(0, 120)))
  await p.goto('http://127.0.0.1:10086/' + path, { waitUntil: 'networkidle', timeout: 30000 })
  await p.waitForTimeout(1200)
  console.log('\nPATH', path, '=>', p.url())
  console.log('SHELL', await p.locator('.feige-lowcode-shell').count(), 'NODES', await p.locator('[data-node-id]').count())
  console.log('TEXT', (await p.locator('body').innerText()).slice(0, 80).replace(/\n/g, ' | '))
  console.log('ERR', errors.join('; ').slice(0, 200))
  await p.close()
}
await b.close()
