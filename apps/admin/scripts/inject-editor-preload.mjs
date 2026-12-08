#!/usr/bin/env node
/**
 * 编辑器路由首屏预加载注入。
 *
 * 背景：/v2/editor-v3 是 SPA 内的懒加载路由。Vite 只在入口 HTML 里 modulepreload
 * 共享壳层，真正的编辑器路由 chunk、templates、admin 词库和布局 chunk 要等入口 JS
 * 执行后才开始下载。1.6Mbps/150ms/4×CPU 实测首个编辑器 chunk 到 2.5s 才启动，
 * admin 词库到 9.6s，LCP 9.5s；路由内提前声明后 LCP 约 4.0s。
 *
 * 只在编辑器路径注入，不影响数据看板等其它后台路由；按 localStorage.lang 选择
 * 对应语言的 admin/page-editor 词库，避免把四语包都拉进首屏。
 *
 * 用法：vite build 之后执行 `node scripts/inject-editor-preload.mjs`。
 */
import { readFileSync, writeFileSync, existsSync } from 'node:fs'
import { resolve, dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const appRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const dist = resolve(appRoot, process.argv[2] ?? 'dist')
const htmlPath = join(dist, 'index.html')
const manifestPath = join(dist, '.vite', 'manifest.json')
if (!existsSync(htmlPath) || !existsSync(manifestPath)) {
  throw new Error(`缺少 ${htmlPath} 或 ${manifestPath}，先跑 vite build`)
}

const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'))
const routeKey = 'src/v2/views/page-editor-v3/index.vue'
const layoutKey = 'src/layout/index.vue'
const adminLocaleKey = (lang) => `../../packages/i18n/dist/locales/${lang}/admin.json`
const editorLocaleKey = (lang) => `../../packages/i18n/dist/locales/${lang}/page-editor.json`
const DEFAULT_LANG = 'zh-CN'
const LANGS = ['zh-CN', 'en-US', 'zh-TW', 'ja-JP']

/** 路由 chunk 的全部静态 import，递归；动态 import 不算首屏。 */
function collect(key, seen = new Set()) {
  if (!key || seen.has(key)) return seen
  seen.add(key)
  for (const imported of manifest[key]?.imports ?? []) collect(imported, seen)
  return seen
}

const routeDeps = [...collect(routeKey)].map((key) => manifest[key]?.file).filter(Boolean)
const layoutDeps = [...collect(layoutKey)].map((key) => manifest[key]?.file).filter(Boolean)
const routeCss = [...collect(routeKey)]
  .flatMap((key) => manifest[key]?.css ?? [])
  .filter(Boolean)
const layoutCss = manifest[layoutKey]?.css ?? []

const adminByLang = {}
const editorByLang = {}
for (const lang of LANGS) {
  const admin = manifest[adminLocaleKey(lang)]?.file
  const editor = manifest[editorLocaleKey(lang)]?.file
  if (admin) adminByLang[lang] = '/' + admin.replace(/^\/+/, '')
  if (editor) editorByLang[lang] = '/' + editor.replace(/^\/+/, '')
}

const js = [...new Set([...routeDeps, ...layoutDeps])].filter(
  (file) => file.endsWith('.js'),
)
const css = [...new Set([...routeCss, ...layoutCss])].filter((file) => file.endsWith('.css'))

const payload = JSON.stringify({
  admin: adminByLang,
  editor: editorByLang,
  js: js.map((file) => '/' + file.replace(/^\/+/, '')),
  css: css.map((file) => '/' + file.replace(/^\/+/, '')),
})

const markerStart = '<!-- editor-route-preload:start -->'
const markerEnd = '<!-- editor-route-preload:end -->'
const snippet = `${markerStart}<script>(function(){try{if(!/^\\/v2\\/editor-v3(\\/|\\?|#|$)/.test(location.pathname))return;var p=${payload};var lang=localStorage.getItem('lang')||'${DEFAULT_LANG}';var js=p.js.slice();if(p.admin[lang])js.push(p.admin[lang]);if(p.editor[lang])js.push(p.editor[lang]);for(var i=0;i<js.length;i++)document.write('<link rel="modulepreload" crossorigin href="'+js[i]+'">');for(var j=0;j<p.css.length;j++)document.write('<link rel="stylesheet" crossorigin href="'+p.css[j]+'">')}catch(e){}})()</script>${markerEnd}`

let html = readFileSync(htmlPath, 'utf8')
const existing = new RegExp(`${markerStart}[\\s\\S]*?${markerEnd}`, 'g')
html = html.replace(existing, '')
if (!html.includes('</head>')) throw new Error('index.html 没有 </head>')
html = html.replace('</head>', `${snippet}</head>`)
writeFileSync(htmlPath, html)
console.log(`[editor-preload] injected ${js.length} JS + ${css.length} CSS hints into ${htmlPath}`)
