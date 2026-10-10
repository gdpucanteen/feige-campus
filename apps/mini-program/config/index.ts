import path from 'path'
import { defineConfig } from '@tarojs/cli'
import devConfig from './dev'
import prodConfig from './prod'
import { mergeTaroConfig } from './merge-taro-config'
import pkg from '../package.json'

/** webpack-chain 中本工程实际用到的最小结构面（避免 any，同时不引入 webpack-chain 类型依赖）。 */
type MiniCssPluginStub = {
  tap: (fn: (args: Record<string, unknown>[]) => Record<string, unknown>[]) => void
}
type WebpackChainStub = {
  merge: (config: Record<string, unknown>) => void
  devtool: (devtool: string | false) => void
  plugins: { get: (name: string) => MiniCssPluginStub | undefined }
  output: {
    filename: (pattern: string) => void
    chunkFilename: (pattern: string) => void
  }
}

// 编译期单一来源：Taro CLI 在加载本配置前已设置 TARO_ENV / NODE_ENV。
const isWeapp = process.env.TARO_ENV === 'weapp'
const isDev = process.env.NODE_ENV === 'development'

/**
 * API 地址解析（唯一来源，dev/prod 不再各自硬编码、也不再覆盖环境变量）：
 * - 显式提供 `TARO_APP_API` 时一律照用（staging/灰度切环境的正规通道）；
 * - weapp dev 默认本机后端（AGENTS.md 规定 8092）；weapp prod 默认线上 API；
 * - h5 默认空串 = 同源部署：`/api/v2` 由部署侧 nginx 反代到后端（后端 cors.disable()，
 *   跨域直连必然被浏览器拦），本地 `pnpm dev:h5` 走下方 devServer.proxy，同样同源。
 */
const envApi = process.env.TARO_APP_API?.trim()
const apiBaseConstant = envApi
  ? JSON.stringify(envApi)
  : isDev
    ? (isWeapp ? '"http://localhost:8092"' : '""')
    : (isWeapp ? '"https://api.feige-campus.com"' : '""')

export default defineConfig(async (merge) => {
  const baseConfig = {
    projectName: 'feige-campus',
    date: '2026-7-15',
    designWidth: 750,
    deviceRatio: { 640: 2.34 / 2, 750: 1, 828: 1.81 / 2 },
    sourceRoot: 'src',
    sass: { resource: ['src/app.scss'] },
    // 输出目录按端分离（2026-10-05 结构性修复）：nginx 只读挂载 dist 服务 H5 站点，
    // 而 Taro 构建先清空输出目录——weapp 构建曾把线上 H5 打成整站 403（两流互踩实测，
    // 见 audit-evidence/v15）。h5 保持 dist（nginx/compose 挂载零改动），weapp 移至
    // dist-weapp（微信 DevTools 打开该目录即可）。
    outputRoot: isWeapp ? 'dist-weapp' : 'dist',
    plugins: ['@tarojs/plugin-html'],
    defineConstants: {
      'process.env.APP_VERSION': JSON.stringify(pkg.version),
      'process.env.TARO_APP_API': apiBaseConstant,
      // 版本闸门唯一来源：包版本即客户端版本（X-Client-Version 不再恒为写死的 2.0.0）。
      'process.env.TARO_APP_CLIENT_VERSION': JSON.stringify(pkg.version),
    },
    copy: {
      patterns: [
        // 注意：Taro copy 的 `to` 相对项目根（不是 dist）——这两份落在 app 根供 DevTools
        // 打开用，属构建再生成物（已 gitignore），源件在 src/ 下维护。
        { from: 'src/project.config.json', to: 'project.config.json' },
        { from: 'src/theme.json', to: 'theme.json' },
        // tabBar 图标 H5 端 404 的修复在部署侧（mini-h5.conf 把 /assets/tab/ alias 到
        // webpack 实际产出目录），这里不再 copy——app 根的副本对 H5 不可达。
      ],
      options: {},
    },
    framework: 'vue3',
    // compiler 用对象形式：仅当 compiler 为对象时 Taro 才读取 compiler.prebundle（Combination.js
    // getPrebundleOptions）——依赖预打包（prebundle）在 Taro 4.3 + wds5 下产出 webpack 无法解析的
    // ESM 产物（.taro/h5/prebundle runtime chunk 触发 ModuleParseError，watch 首编即红）。
    // 关闭后走常规模块编译：首编慢一些，正确性优先（2026-10-08 编辑器画布联调实测）。
    compiler: { type: 'webpack5', prebundle: { enable: false } },
    // 构建缓存：webpack5 持久化缓存显著加速 watch/重复构建（产物与关闭时一致）
    cache: { enable: true },
    mini: {
      postcss: {
        pxtransform: { enable: true, config: {} },
        cssModules: { enable: false, config: {} },
      },
      lazyCodeLoading: 'requiredComponents',
      // 主包体积（2026-10-09 实测）：主包 2177KB 超微信 2048KB 上限。开启官方的
      // "仅被分包引用的模块自动下沉分包"后，common.js 里只被 pages-trade 使用的部分
      // 会移入分包，主包回到限内。上传前请以 dist-weapp 复算：主包 = 总大小 - 各分包。
      optimizeMainPackage: {
        enable: true,
      },
      compile: {
        exclude: [],
        include: [
          path.resolve(__dirname, '..', '..', '..', 'packages'),
          path.resolve(__dirname, '..', 'node_modules', '@feige'),
        ],
      },
      webpackChain(chain: WebpackChainStub) {
        chain.merge({
          optimization: {
            splitChunks: {
              chunks: 'all',
              maxInitialRequests: Infinity,
              minSize: 20000,
              cacheGroups: {
                common: { name: 'common', minChunks: 2, priority: 1 },
                vendors: { name: 'vendors', test: /[\\/]node_modules[\\/]/, priority: 10 },
              },
            },
          },
        })
        const cssPlugin = chain.plugins.get('miniCssExtractPlugin') || chain.plugins.get('miniCssExtract')
        cssPlugin?.tap((args) => {
          if (args[0]) args[0].ignoreOrder = true
          return args
        })
      },
    },
    h5: {
      publicPath: '/',
      staticDirectory: 'static',
      // css 产物名带 contenthash（2026-10-05 实测缺陷修复）：nginx 对 .css 发 30 天
      // immutable，默认的 css/[name].css 数字 ID 名会让发版后老用户拿 30 天缓存的旧样式。
      // 官方通道是 miniCssExtractPluginOption（H5WebpackPlugin#getMiniCssExtractPlugin
      // 的合并点）；webpackChain 里 tap 该插件无效——tap 执行时机早于平台插件注册。
      // 注意：这同时覆盖 filename 与 chunkFilename（入口与 chunk css 一并哈希）。
      miniCssExtractPluginOption: {
        filename: 'css/[name].[contenthash].css',
        chunkFilename: 'css/[name].[contenthash].css',
      },
      router: {
        mode: 'hash',
        // Stable public H5 routes share the low-code runtime host.
        customRoutes: {
          'v2/pages/lowcode/index': ['/home', '/activity', '/product'],
          'v2/pages/editor-preview-v3/index': ['/editor-preview-v3'],
        },
      },
      compile: {
        include: [
          path.resolve(__dirname, '..', '..', '..', 'packages'),
          path.resolve(__dirname, '..', 'node_modules', '@feige'),
        ],
      },
      // 发版缓存正确性（2026-10-05 实测缺陷）：nginx 对 .js/.css 发 30 天 immutable，
      // 而 chunk 文件名无内容哈希（938.css 这类数字 ID 名）——每次 H5 发版，老用户都会
      // 拿到 30 天缓存的旧样式配新 JS（本轮冒烟即现场：新样式 40 分钟后仍不生效）。
      // css/js 文件名加 contenthash 后，immutable 缓存语义才成立。
      webpackChain(chain: WebpackChainStub) {
        const cssPlugin =
          chain.plugins.get('MiniCssExtractPlugin') || chain.plugins.get('miniCssExtractPlugin')
        cssPlugin?.tap((args) => {
          if (Array.isArray(args)) {
            for (const a of args) {
              if (a) a.filename = 'css/[name].[contenthash].css'
            }
          }
          return args
        })
        // 主产物与懒加载 chunk 都要 contenthash：chunk 名无哈希时（601.js 这类数字名），
        // immutable 缓存会让发版后的浏览器永远拿旧 chunk（本轮多次"改了不生效"的根因）。
        chain.output.filename('js/[name].[contenthash].js')
        chain.output.chunkFilename('js/[name].[contenthash].js')
        // H5 dev 白屏根因（2026-10-09 定位）：Taro H5 默认 devtool 是 eval 系，而
        // src/index.html 的 CSP（收敛拍板）不允许 'unsafe-eval' —— webpack runtime
        // 一执行 eval 就被拦截，#app 永远空、无任何可见报错。dev 下改用 source-map
        // （产物不内联 eval，重编译稍慢），CSP 不放宽；生产构建保持默认不受影响。
        if (isDev) {
          chain.devtool('source-map')
        }
      },
      // 本地 H5 联调与同源部署同构：请求打到 dev server，由 proxy 转发到本机后端。
      // 代理目标可用 TARO_APP_PROXY_TARGET 覆盖（默认 8092 = AGENTS.md 本地开发口；
      // 连 compose staging 后端时用 TARO_APP_PROXY_TARGET=http://localhost:8082）。
      // （若 Taro 版本透传 devServer 配置有变，退路是 TARO_APP_API=http://localhost:8092，
      // 但那要求后端开 CORS——当前 cors.disable()，所以 proxy 是唯一不碰后端的通道。）
      ...(isDev
        ? {
            devServer: {
              proxy: {
                '/api/v2': {
                  target: process.env.TARO_APP_PROXY_TARGET || 'http://localhost:8092',
                  changeOrigin: true,
                },
              },
            },
          }
        : {}),
    },
    alias: {
      '@': path.resolve(__dirname, '..', 'src'),
      '@feige/api-core': path.resolve(__dirname, '..', '..', '..', 'packages', 'api-core', 'src', 'index.ts'),
      '@feige/page-renderer-schema': path.resolve(__dirname, '..', '..', '..', 'packages', 'page-renderer-schema', 'src', 'index.ts'),
    },
    // weapp 自定义 tabBar（app.config tabBar.custom=true）：原生四件套原样拷到 dist 根目录
    // （微信约定 custom-tab-bar 位于产物根）。H5 底栏由 app.ts 注入，无需此拷贝。
    ...(isWeapp
      ? { copy: { patterns: [{ from: 'src/custom-tab-bar/', to: 'custom-tab-bar/' }], options: { ignore: ['*.ts'] } } }
      : {}),
  }
  const environmentConfig = isDev ? devConfig : prodConfig
  return mergeTaroConfig(merge, baseConfig, environmentConfig)
})
