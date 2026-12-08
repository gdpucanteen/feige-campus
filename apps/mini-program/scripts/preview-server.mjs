/**
 * 本地低代码画布预览服务器（开发用，staging 由 nginx mini-h5 conf 承担同拓扑）。
 *
 * 为什么存在：编辑器画布 iframe 指向 `/editor-preview-v3?sourceId=…&embed=1`（path 形式），
 * 而小程序 H5 是 hash 路由——纯静态回退下 Taro 只认 hash 里的路由，画布因此一直空白。
 * 本服务器对 path 形式的预览地址返回**注入了引导脚本的 dist/index.html**：脚本在 Taro
 * 路由初始化前用 history.replaceState 把 pathname+query 搬进 hash，文档保持同源，
 * BroadcastChannel / postMessage 通道原样工作；其余路径按 SPA history 回退伺服 dist/
 * （`pnpm --filter @feige/mini-program build:h5` 产物）。
 *
 * 用法：node scripts/preview-server.mjs（先构建 H5；产物目录可用 H5_DIST 覆盖，端口可用
 * H5_PREVIEW_PORT 覆盖，默认 10086）。`/api/v2/*` 回环代理到后端（V2_API_TARGET，默认
 * http://localhost:8082），与 nginx 同源口径一致。
 */
import { createServer, request as httpRequest } from 'node:http'
import { stat, readFile } from 'node:fs/promises'
import { extname, join, normalize, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const PORT = Number(process.env.H5_PREVIEW_PORT ?? 10086)
const DIST = resolve(process.env.H5_DIST ?? join(fileURLToPath(new URL('.', import.meta.url)), '..', 'dist'))
const API_TARGET = process.env.V2_API_TARGET ?? 'http://localhost:8082'

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.gif': 'image/gif',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ttf': 'font/ttf',
  '.map': 'application/json; charset=utf-8',
}

/** path 形式预览地址的同源入口：index.html + hash 引导脚本（Taro 初始化前把 query 搬进 hash）。 */
const indexHtmlCache = { html: '', mtimeMs: 0 }

async function previewEntryHtml() {
  const indexPath = join(DIST, 'index.html')
  // H5 重建后 index.html 会换 chunk 哈希；缓存不随 mtime 失效会继续发旧入口，
  // iframe 指向已删除的旧 app.*.js，表现为画布白屏/“预览服务未连接”。
  const mtimeMs = (await stat(indexPath)).mtimeMs
  if (!indexHtmlCache.html || indexHtmlCache.mtimeMs !== mtimeMs) {
    indexHtmlCache.html = await readFile(indexPath, 'utf8')
    indexHtmlCache.mtimeMs = mtimeMs
  }
  const boot = '<script>history.replaceState(null,"",location.pathname+location.search+"#"+location.pathname+location.search)</script>'
  if (indexHtmlCache.html.includes('<head>')) {
    return indexHtmlCache.html.replace('<head>', '<head>' + boot)
  }
  return boot + indexHtmlCache.html
}

async function serveStatic(res, pathname) {
  const relative = normalize(pathname).replace(/^([/\\])+/, '')
  let filePath = join(DIST, relative)
  if (!filePath.startsWith(DIST)) {
    res.writeHead(403).end('forbidden')
    return
  }
  try {
    const s = await stat(filePath)
    if (s.isDirectory()) filePath = join(filePath, 'index.html')
  } catch {
    // 带扩展名的资源缺失必须 404（H5 重新构建后旧 chunk 名会失效，落 SPA 回退会把 HTML
    // 当 JS/CSS 发出去，画布只会静默白屏）；SPA history 回退只给无扩展名的 deep link。
    if (extname(relative) !== '') {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' })
      res.end(`missing asset: ${pathname}（H5 产物可能是旧构建，重新运行 pnpm --filter @feige/mini-program build:h5）`)
      return
    }
    // SPA history 回退：deep link 一律落入口 HTML（与 nginx try_files 同语义）
    filePath = join(DIST, 'index.html')
  }
  try {
    const body = await readFile(filePath)
    const type = MIME[extname(filePath).toLowerCase()] ?? 'application/octet-stream'
    const headers = { 'Content-Type': type }
    // 指纹资源长缓存；入口 HTML 不缓存（与 docker-v2 nginx mini-h5 conf 同策略）
    if (/-[0-9a-f]{8,}\.(js|css|png|jpg|svg|woff2?)$/i.test(filePath)) {
      headers['Cache-Control'] = 'public, max-age=2592000, immutable'
    } else if (filePath.endsWith('.html')) {
      headers['Cache-Control'] = 'no-cache'
    }
    res.writeHead(200, headers).end(body)
  } catch {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' })
    res.end('dist 产物缺失：先运行 pnpm --filter @feige/mini-program build:h5')
  }
}

function proxyApi(req, res) {
  const target = new URL(req.url, API_TARGET)
  const upstream = httpRequest(target, { method: req.method, headers: { ...req.headers, host: target.host } }, (up) => {
    res.writeHead(up.statusCode, up.headers)
    up.pipe(res)
  })
  upstream.on('error', (err) => {
    res.writeHead(502, { 'Content-Type': 'application/json; charset=utf-8' })
    res.end(JSON.stringify({ code: 'PREVIEW_API_UNREACHABLE', message: `预览服务器连不上后端 ${API_TARGET}：${err.message}` }))
  })
  req.pipe(upstream)
}

const server = createServer((req, res) => {
  const url = new URL(req.url, `http://localhost:${PORT}`)
  if (url.pathname === '/api/v2/' || url.pathname.startsWith('/api/v2/')) {
    proxyApi(req, res)
    return
  }
  if (url.pathname === '/editor-preview-v3' || url.pathname.startsWith('/editor-preview-v3/')) {
    previewEntryHtml()
      .then((html) => {
        res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-cache' })
        res.end(html)
      })
      .catch((err) => {
        res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' })
        res.end(`dist/index.html 读取失败：${err.message}（先运行 pnpm --filter @feige/mini-program build:h5）`)
      })
    return
  }
  void serveStatic(res, url.pathname)
})

server.listen(PORT, () => {
  // 不绑死 127.0.0.1：vite 代理把 localhost 解析成 ::1 还是 127.0.0.1 随系统 DNS 序而定，
  // 只听单栈会出现"curl 通、代理 502"的随机断链。
  console.log(`[mini-h5-preview] serving ${DIST} at http://127.0.0.1:${PORT} (api -> ${API_TARGET})`)
})
