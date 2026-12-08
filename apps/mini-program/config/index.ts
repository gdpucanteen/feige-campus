import path from 'path'
import { defineConfig } from '@tarojs/cli'
import devConfig from './dev'
import prodConfig from './prod'
import { mergeTaroConfig } from './merge-taro-config'
// 这两份常量放在 config/ 而不是 src/：Taro 用 Node CJS + pirates 加载本配置，
// 从 src/ 引入 ESM 会直接 SyntaxError: Unexpected token 'export'（实测，勿改回）。
// 反向（src/app.ts 引用本目录）则依赖下方 compile.include 把 config/ 纳入
// babel-loader 覆盖面——Taro 的 script 规则 include 默认只有 sourceDir(=src)，
// 落在 src 外的 .ts 会被 webpack 当纯 JS 解析，`as const`/类型注解当场 ModuleParseError
// （2026-10-13 实测：Compiled with some errors, Unexpected token (14:69)）。
import { H5_EDITOR_PREVIEW_ALIAS, H5_LOWCODE_ALIASES } from './h5-routes'
import { resolveClientVersion } from './client-version'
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
  /** weapp 链上只用到"遍历 minimizer 并 tap 参数"这一面（改 terser ascii_only 用）。 */
  optimization: {
    minimizers: {
      values: () => Array<{ tap: (fn: (args: unknown) => unknown) => unknown }>
    }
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

// H5 站点公网入口（weapp 分享链接的回退值，src/v2/shared/share-link.ts 读它）。
// 部署拓扑公布 H5 域名前保持空串：此时 weapp 侧"复制链接/海报二维码"显式降级
// （share-link 返回 null，调用方提示暂不可分享），不产出指向占位域名的死链；
// H5 端不受影响（运行时走 location.origin）。
const h5OriginConstant = JSON.stringify(process.env.TARO_APP_H5_ORIGIN?.trim() ?? '')

export default defineConfig(async (merge) => {
  const baseConfig = {
    projectName: 'feige-campus',
    date: '2026-7-15',
    designWidth: 750,
    deviceRatio: { 640: 2.34 / 2, 750: 1, 828: 1.81 / 2 },
    sourceRoot: 'src',
    // 2026-10-17 包体积优化：app.scss（含 icons.scss 33KB base64 SVG + design-tokens）
    // 原先通过 sass.resource 注入每个页面 SCSS 编译，导致 70 个图标 data-URI 在
    // 35 个 WXSS 文件中重复 2170 次，浪费约 855KB。app.scss 已在 app.ts 中 import，
    // 编译为 app.wxss 全局生效（微信小程序 app.wxss 全局可用，CSS 自定义属性
    // 在 page 选择器上定义即可跨页生效），无需逐页注入。
    sass: { resource: [] },
    // 输出目录按端分离（2026-10-05 结构性修复）：nginx 只读挂载 dist 服务 H5 站点，
    // 而 Taro 构建先清空输出目录——weapp 构建曾把线上 H5 打成整站 403（两流互踩实测，
    // 见 audit-evidence/v15）。h5 保持 dist（nginx/compose 挂载零改动），weapp 移至
    // dist-weapp（微信 DevTools 打开该目录即可）。
    outputRoot: isWeapp ? 'dist-weapp' : 'dist',
    plugins: ['@tarojs/plugin-html'],
    defineConstants: {
      'process.env.APP_VERSION': JSON.stringify(pkg.version),
      'process.env.TARO_APP_API': apiBaseConstant,
      'process.env.TARO_APP_H5_ORIGIN': h5OriginConstant,
      // 版本闸门唯一来源：包版本 + **构建号**（P3-2）。
      // 只有包版本时，`X-Client-Version` 恒为 2.0.0 而服务端下限默认也是 2.0.0，
      // 闸门永远放行——想用它强制升级时无从下手。CI 注入 TARO_APP_BUILD（纯数字，
      // 如流水线 run number）后带上第四段，服务端按点分数字比较就能拦住旧构建。
      // 详见 config/client-version.ts：非纯数字的构建号会被丢弃而不是拼上。
      'process.env.TARO_APP_CLIENT_VERSION': JSON.stringify(
        resolveClientVersion(pkg.version, process.env.TARO_APP_BUILD),
      ),
    },
    copy: {
      patterns: [
        // 注意：Taro copy 的 `to` 相对项目根（不是 dist）——这两份落在 app 根供 DevTools
        // 打开用，属构建再生成物（已 gitignore），源件在 src/ 下维护。
        { from: 'src/project.config.json', to: 'project.config.json' },
        { from: 'src/theme.json', to: 'theme.json' },
        // P3-4：manifest 必须在站点根（/manifest.webmanifest 才能被浏览器按同源找到），
        // 不能进 static/ 子目录；与 index.html 的 <link rel="manifest"> href 严格对应。
        { from: 'src/manifest.webmanifest', to: 'manifest.webmanifest' },
        // 上一条的 `to` 相对项目根 ⇒ 落在 apps/mini-program/manifest.webmanifest，
        // 只供 DevTools 打开用。H5 站点（mini-h5.conf）服务的是 **dist/**，浏览器按
        // /manifest.webmanifest 同源请求在 dist 里找不到，会被 SPA fallback 返回
        // index.html —— 200 但内容不是 manifest，PWA 静默不可安装。
        // 2026-10-15 实机点测抓到，故再 copy 一份进 dist 根。
        { from: 'src/manifest.webmanifest', to: 'dist/manifest.webmanifest' },
        // P3-4 PWA 图标（2026-10-15 补，报告第 8 条后续项）：manifest 的 icons.src 是
        // 相对 manifest URL（站点根）的路径 ⇒ 浏览器请求 /assets/pwa/*.png，故同样必须
        // 显式 copy 进 dist（src/assets/pwa/ 下的 png 与 tab 那批不同——**有真实请求方**：
        // manifest icons 数组 + index.html 的 apple-touch-icon）。
        // 图标为最小实现：品牌靛蓝底（#4f46e5，与 theme_color 一致）+ 白色「飞」字，
        // 512 那张声明 maskable（字形仅占 62%，在 80% 安全区内）。设计升级时直接换
        // src/assets/pwa/ 下的两张 png 即可，无需改这里。
        { from: 'src/assets/pwa', to: 'dist/assets/pwa' },
        // 模板默认插画（2026-11-29）：低代码模板里的 asset_home_banner_* / asset_activity_cover /
        // asset_article_cover / asset_avatar 是稳定的**模板占位 ID**，不是租户媒体 UUID。
        // 打包成内置 SVG 后 H5 解析器可即时命中，不再对媒体接口发一轮必败请求、也不再留白；
        // 真实业务页的媒体 UUID 仍走 /media/download-url。仅 H5 复制，weapp 不引用该目录。
        ...(isWeapp ? [] : [{ from: 'src/assets/lowcode', to: 'dist/assets/lowcode' }]),
        // ── 订正（2026-10-15 晚）：此处曾加过一条 src/assets/tab → dist 拷贝并宣称
        // "/assets/tab/*.png 真 404"。复核为**假前提**，已移除该拷贝：
        // ① app.config.ts 的 tabBar.list 没有 iconPath 字段（custom=true 自定义底栏）；
        // ② H5 底栏（app.ts DEFAULT_NAV）与 weapp 底栏（custom-tab-bar/index.js）都用
        //    内联 SVG data URI（ICON_PATHS），运行期零 png 请求；
        // ③ 构建产物 grep "assets/tab" 0 命中；admin 侧也无导航配置写入方；
        // ④ src/assets/tab/ 的 6 个 png 是 44b03455（iconPath 时代）的遗留死资产，
        //    已于 2026-11-27（M-2）连同空目录删除；全仓已跟踪源码零引用。
        // 当时"抓到 404"是自造探针路径（其中 feed.png 在 src 里从未存在）。
        // mini-h5.conf 的 location /assets/tab/ alias 同代遗留，块保留（清零风险），
        // 注释已订正；png 不进 dist——无人请求，不替幻觉需求发货。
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
          // src/app.ts 反向引用 config/h5-routes.ts：把 config/ 纳入 babel-loader
          // 覆盖面（否则 .ts 被当纯 JS 解析，TS 语法直接 ModuleParseError）。
          path.resolve(__dirname),
        ],
      },
      webpackChain(chain: WebpackChainStub) {
        // 中文按 UTF-8 直出，不转 `\uXXXX`（2026-11-07 实测）：四语语言包全静态进主包，
        // 默认 terser 会把每个中日韩字符写成 6 字节的 `\uXXXX`，而 UTF-8 只占 3 字节。
        // 本机 dist-weapp/common.js 实测 60781 处转义 ≈ 178KB 纯浪费；主包贴着 2MB 上限，
        // 这一项直接决定能否发布。微信开发者工具与真机均按 UTF-8 读 .js，源码产物同为 UTF-8。
        // 注意 `output.charset=false` 在 Taro 的 weapp 链上不生效（minimizer 是自行注册的 TerserPlugin），
        // 必须直接改 terser 的 format.ascii_only。
        for (const minimizer of chain.optimization.minimizers.values()) {
          minimizer.tap((args: unknown) => {
            const option = Array.isArray(args) ? args[0] : args
            if (!option || typeof option !== 'object') return args
            const terserOptions = (option as { terserOptions?: Record<string, unknown> }).terserOptions
            if (!terserOptions) return args
            // Taro 4 的 terserOptions 里仍留着已弃用的 `output`（与 `format` 互斥），
            // 两个同时存在 terser 会直接报 "Please only specify either output or format"。
            const format = { ...((terserOptions.format ?? {}) as Record<string, unknown>) }
            const legacyOutput = terserOptions.output as Record<string, unknown> | undefined
            if (legacyOutput) {
              Object.assign(format, legacyOutput)
              delete terserOptions.output
            }
            terserOptions.format = { ...format, ascii_only: false }
            return args
          })
        }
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
        // 别名清单来自 config/h5-routes.ts（与 app.ts 的 chromeless 判定同源，避免两处漂移）。
        customRoutes: {
          'v2/pages/lowcode/index': [...H5_LOWCODE_ALIASES],
          'v2/pages/editor-preview-v3/index': [H5_EDITOR_PREVIEW_ALIAS],
        },
      },
      compile: {
        include: [
          path.resolve(__dirname, '..', '..', '..', 'packages'),
          path.resolve(__dirname, '..', 'node_modules', '@feige'),
          // 同 mini.compile.include：src/app.ts 引用 config/h5-routes.ts，
          // 不把 config/ 纳入 babel-loader 覆盖面就会 ModuleParseError。
          path.resolve(__dirname),
        ],
      },
      // 发版缓存正确性（2026-10-05 实测缺陷）：nginx 对 .js/.css 发 30 天 immutable，
      // 而 chunk 文件名无内容哈希（938.css 这类数字 ID 名）——每次 H5 发版，老用户都会
      // 拿到 30 天缓存的旧样式配新 JS（本轮冒烟即现场：新样式 40 分钟后仍不生效）。
      // css/js 文件名加 contenthash 后，immutable 缓存语义才成立。
      webpackChain(chain: WebpackChainStub) {
        // 2026-11-10 尝试过的方向，已撤回：`optimization.sideEffects = false` 能让
        // @tarojs/components 的 customElements.define 回到产物里（注册处 1 → 99），
        // 但同时让 taro-textarea-core 真正实例化，发布页的 composer 多行框变成一个
        // 覆盖整屏的原生 textarea，整页内容被压到看不见（实测截图全白）。
        // 该问题属于 Taro H5 组件侧，不在页面样式层，故不在构建配置里硬改；
        // 现场证据与未闭环结论见 audit-findings 报告 §7.补.34.4 / §7.补.34.5。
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
        // taro-video-core（@tarojs/components 4.3.0 的 dist 产物）内部动态 import 带
        // webpackExports magic comment；webpack 5 判定该动态导入可静态分析后会告警
        // "可安全移除"。代码在 node_modules 里改不了，警告本身无副作用，但会把
        // devServer 覆盖层刷成 "Compiled with problems" 掩盖真问题——按"该提示文本 +
        // 该模块文件名"双条件精确压掉，其余警告原样放行。注意 module.resource 在
        // Windows 是反斜杠路径（stats 打印时才转成正斜杠），所以匹配文件名而不是
        // 含分隔符的包路径。Taro 升级修复后整段可删。
        chain.merge({
          ignoreWarnings: [
            (warning: { message?: string; module?: { resource?: string } | null }) =>
              (warning.message ?? '').includes('webpackExports') &&
              String(warning.module?.resource ?? '').includes('taro-video-core'),
          ],
        })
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
      // 刻意没有 @feige/page-renderer-schema：该包随"退役 V2 块编辑器"（ed0b4714）删除，
      // 旧 alias 指向已不存在的源文件，一旦有人 import 该名即构建失败（X-17 清理）。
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
