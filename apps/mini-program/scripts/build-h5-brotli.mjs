/**
 * H5 构建后置：
 * 1. 把 app 入口 CSS 内联，去掉首屏一次 render-blocking 请求；
 * 2. 低代码路由进入时才 preload 渲染器共享 chunk（只这一个 chunk，不抢 locale/services）；
 * 3. 为 dist 里的文本资源生成 q11 预压缩 .br。
 *
 * 为什么不在 nginx 里动态压：brotli_comp_level 6 只能把 app.js 从 231KB 压到 210KB，
 * q11 能到 191KB；1.6Mbps 首屏的预算差在这 20KB 上。预压缩只在构建时付一次 CPU，
 * 请求只做 static serve。nginx 侧 `brotli_static on` 优先读 .br，没有再动态压。
 *
 * 只压 >=1KB 的 js/css/html/json/svg；图片/字体不压（已是二进制）。
 */
import { readdirSync, readFileSync, statSync, unlinkSync, writeFileSync } from 'node:fs'
import { join, extname, basename } from 'node:path'
import { brotliCompressSync, constants } from 'node:zlib'

const root = join(import.meta.dirname, '..', 'dist')
const exts = new Set(['.js', '.css', '.html', '.json', '.svg'])
const compressible = []
const stale = []

function walk(dir) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name)
    if (entry.isDirectory()) {
      walk(path)
      continue
    }
    if (entry.name.endsWith('.br')) {
      stale.push(path)
      continue
    }
    if (exts.has(extname(path)) && statSync(path).size >= 1024) compressible.push(path)
  }
}

// ---- 1. 内联 app 入口 CSS ----
const htmlPath = join(root, 'index.html')
let html = readFileSync(htmlPath, 'utf8')
const appCssMatch = html.match(/<link[^>]*href="(\/css\/app\.\w+\.css)"[^>]*>/)
if (appCssMatch) {
  const appCss = readFileSync(join(root, appCssMatch[1].slice(1)), 'utf8')
  html = html.replace(appCssMatch[0], `<style>${appCss}</style>`)
}

// ---- 2. 按用户语言预加载对应 locale chunk，并抬高 app 入口优先级 ----
// 四语全部按需；HTML 解析时按存储/系统语言只预加载一份。app 首包 fetchpriority=high，
// locale 用 low，避免 45KB 语言包在 1.6Mbps 下把 191KB 的 app 首包挤后。
const jsDir = join(root, 'js')
const localeChunks = Object.fromEntries(
  ['zh-CN', 'zh-TW', 'en-US', 'ja-JP'].map((locale) => {
    const file = readdirSync(jsDir).find((n) => n.startsWith(`locale-${locale.toLowerCase()}.`) && n.endsWith('.js'))
    return [locale, file ? `/js/${file}` : null]
  }),
)
if (Object.values(localeChunks).some(Boolean)) {
  const script = `<script>(function(){try{var s=localStorage.getItem('feige.mini.locale')||'';try{var v=JSON.parse(s);s=(v&&v.data)||v||''}catch(e){}s=String(s).replace(/"/g,'');var n=(navigator.language||'zh-CN').toLowerCase();var l=s||(n.indexOf('zh-tw')>=0||n.indexOf('zh-hk')>=0?'zh-TW':n.indexOf('zh')===0?'zh-CN':n.indexOf('ja')===0?'ja-JP':'en-US');var m=${JSON.stringify(localeChunks)};var u=m[l]||m['zh-CN'];if(!u)return;var k=document.createElement('link');k.rel='preload';k.as='script';k.fetchPriority='low';k.href=u;document.head.appendChild(k)}catch(e){}})();</script>`
  html = html.replace('<head>', `<head>${script}`)
}

html = html.replace(/<script src="\/js\/app\./, '<script fetchpriority="high" src="/js/app.')

// ---- 3. 低代码路由 preload ----
// 渲染器共享 chunk 的稳定标记：只有它包含 lowcode-page__state-title。不要预加载
// locale/services：实测在 1.6Mbps 下一起抢带宽会把 app 首包推迟 0.7s，整体更差。
const jsFiles = readdirSync(join(root, 'js')).filter((n) => n.endsWith('.js') && !n.startsWith('app.'))
const lowcodeChunk = jsFiles.find((n) => readFileSync(join(root, 'js', n), 'utf8').includes('lowcode-page__state-title'))
if (lowcodeChunk) {
  const chunkId = lowcodeChunk.slice(0, lowcodeChunk.indexOf('.'))
  const lowcodeCss = readdirSync(join(root, 'css')).find((n) => n.startsWith(`${chunkId}.`) && n.endsWith('.css'))
  const cssHref = lowcodeCss ? `/css/${lowcodeCss}` : null
  const aliases = [
    '/home', '/activity', '/product', '/forum', '/errand', '/list', '/article', '/profile',
    '/secondhand', '/feed-lowcode', '/publish-lowcode', '/content-detail-lowcode',
    '/dm-list-lowcode', '/chat-lowcode', '/notifications-lowcode', '/settings-lowcode',
    '/favorites-lowcode', '/address-book-lowcode', '/topics-lowcode', '/topic-feed-lowcode',
    '/search-lowcode', '/search-all-lowcode', '/user-profile-lowcode', '/wallet-lowcode',
    '/invite-lowcode', '/feedback-lowcode', '/help-lowcode', '/errand-order-lowcode',
    '/secondhand-order-lowcode', '/rider-onboarding-lowcode',
  ]
  const pageApiPrefetch = {
    'settings-lowcode': [
      '/api/v2/profile-privacy',
      '/api/v2/page-skins',
      '/api/v2/nav-config',
      '/api/v2/notifications?limit=1',
      '/api/v2/agreements/consents-required',
    ],
  }
  const script = `<script>(function(){var h=(location.hash||'').replace(/^#/,'').split('?')[0];var a=${JSON.stringify(aliases)};if(a.indexOf(h)<0)return;var p=function(u,as){var l=document.createElement('link');l.rel='preload';l.as=as;l.href=u;document.head.appendChild(l)};p('/js/${lowcodeChunk}','script');${cssHref ? `p('${cssHref}','style');` : ''}try{var raw=localStorage.getItem('v2_access_token');var t=raw?JSON.parse(raw):null;t=t&&t.data?t.data:t;if(!t)return;var k=h.slice(1);window.__feigeLowcodeRuntimePrefetch=window.__feigeLowcodeRuntimePrefetch||{};window.__feigeLowcodeRuntimePrefetch[k]=fetch('/api/v2/lowcode/pages/'+encodeURIComponent(k)+'/runtime',{headers:{Accept:'application/json','X-Client-Version':'2.0.0',Authorization:'Bearer '+t,'Cache-Control':'no-cache'},credentials:'same-origin'}).then(function(r){return r.ok?r.json():null}).then(function(j){return j&&j.data?j.data:j}).catch(function(){return null});var m=${JSON.stringify(pageApiPrefetch)};window.__feigeApiPrefetch=window.__feigeApiPrefetch||{};(m[k]||[]).forEach(function(u){window.__feigeApiPrefetch[u]=fetch(u,{headers:{Accept:'application/json','X-Client-Version':'2.0.0',Authorization:'Bearer '+t,'Cache-Control':'no-cache'},credentials:'same-origin'}).then(function(r){return r.ok?r.json():null}).then(function(j){if(!j)throw new Error('prefetch');return j}).catch(function(){return null})})}catch(e){}})();</script>`
  html = html.replace('</head>', `${script}</head>`)
}
writeFileSync(htmlPath, html)

// ---- 4. .br 预压缩 ----
walk(root)
// 先删旧 .br，避免源文件换名后浏览器仍拿到旧压缩体。
for (const path of stale) unlinkSync(path)
for (const path of compressible) {
  const body = readFileSync(path)
  writeFileSync(`${path}.br`, brotliCompressSync(body, {
    params: { [constants.BROTLI_PARAM_QUALITY]: 11 },
  }))
}
console.log(`[h5-brotli] ${compressible.length} precompressed .br written under dist/ (lowcode preload ${lowcodeChunk ? basename(lowcodeChunk) : 'none'})`)
