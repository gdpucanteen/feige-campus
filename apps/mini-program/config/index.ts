import path from 'path'
import { defineConfig } from '@tarojs/cli'
import devConfig from './dev'
import prodConfig from './prod'

// P1-2修复: 从 package.json 读取版本号，编译时注入
import pkg from '../package.json'

export default defineConfig(async (merge) => {
  const baseConfig = {
    projectName: 'feige-campus',
    date: '2026-7-15',
    designWidth: 750,
    deviceRatio: { 640: 2.34 / 2, 750: 1, 828: 1.81 / 2 },
    sourceRoot: 'src',
    outputRoot: 'dist',
    plugins: ['@tarojs/plugin-html'],
    defineConstants: {
      'process.env.APP_VERSION': JSON.stringify(pkg.version),
    },
    copy: {
      patterns: [
        { from: 'src/project.config.json', to: 'project.config.json' },
        { from: 'src/theme.json', to: 'theme.json' },
      ],
      options: {}
    },
    framework: 'vue3',
    compiler: 'webpack5',
    cache: { enable: false },
    mini: {
      postcss: {
        pxtransform: { enable: true, config: {} },
        cssModules: { enable: false, config: {} },
      },
      renderer: 'skyline',
      lazyCodeLoading: 'requiredComponents',
      // P0-3修复: 确保 workspace 包被 Babel 正确转译，避免 import type 语法导致构建失败
      compile: {
        exclude: [],
        // Workspace packages resolve to TypeScript source during local builds.
        // Include all package sources so type-only exports are stripped by Babel.
        include: [
          (filename: string) => /[\\/]packages[\\/][^\\/]+[\\/]src[\\/]/.test(filename)
            || /[\\/]node_modules[\\/]@feige[\\/][^\\/]+[\\/]src[\\/]/.test(filename),
        ],
      },
      // P2修复: 添加splitChunks优化，防止主包超过2MB限制
      // P0-3修复: compile.exclude=[] 确保workspace包不被排除出编译
      webpackChain(chain: { merge: (config: Record<string, unknown>) => void; plugins: { get: (name: string) => { tap: (fn: (args: Record<string, unknown>[]) => Record<string, unknown>[]) => void } | undefined } }) {
        chain.merge({
          optimization: {
            splitChunks: {
              chunks: 'all',
              maxInitialRequests: Infinity,
              minSize: 20000,
              cacheGroups: {
                common: {
                  name: 'common',
                  minChunks: 2,
                  priority: 1,
                },
                vendors: {
                  name: 'vendors',
                  test: /[\\/]node_modules[\\/]/,
                  priority: 10,
                },
              },
            },
          },
        })
        // 修复: CSS 顺序冲突视为 warning 而非 error，避免构建失败
        // 多页面共用组件的 CSS 加载顺序不一致是正常现象
        const miniCssExtractPlugin = chain.plugins.get('miniCssExtractPlugin') || chain.plugins.get('miniCssExtract')
        if (miniCssExtractPlugin) {
          miniCssExtractPlugin.tap((args: Record<string, unknown>[]) => {
            if (args[0]) (args[0] as Record<string, unknown>).ignoreOrder = true
            return args
          })
        }
      },
      subPackages: [
        { root: 'v2', pages: ['pages/auth/index', 'pages/school-switch/index', 'pages/content-detail/index', 'pages/publish/index', 'pages/chat/index', 'pages/secondhand-order/index', 'pages/errand-order/index', 'pages/feed/index', 'pages/dm-list/index', 'pages/profile/index', 'pages/search/index', 'pages/settings/index', 'pages/security/index'] },
        { root: 'package_errand', pages: ['pages/errand-list/index', 'pages/errand-detail/index', 'pages/errand-publish/index', 'pages/my-orders/index', 'pages/my-center/index', 'pages/rider-apply/index', 'pages/errand-rate/index'] },
        { root: 'package_trade', pages: ['pages/secondhand/index', 'pages/secondhand/detail', 'pages/secondhand/publish', 'pages/secondhand/my-center', 'pages/secondhand/my-orders', 'pages/secondhand/finance-detail', 'pages/secondhand/payment', 'pages/secondhand/seller', 'pages/party-list/index', 'pages/party-detail/index', 'pages/party/publish/index', 'pages/party/manage/index', 'pages/party/my-joins/index', 'pages/party/my-posts/index', 'pages/party/search/index'] },
        { root: 'package_ai', pages: ['pages/ai-chat/index'] },
        { root: 'package_schedule', pages: ['pages/schedule/index', 'pages/add/index', 'pages/settings/index', 'pages/edu-system/index', 'pages/time-schedule/index', 'pages/reviews/index', 'pages/review-detail/index', 'pages/review-add/index'] },
        { root: 'package_rating', pages: ['pages/category-list/index', 'pages/object-list/index', 'pages/object-detail/index', 'pages/share-poster/index'] },
        { root: 'package_cross', pages: ['pages/square/index', 'pages/school-list/index', 'pages/publish/index', 'pages/detail/index', 'pages/comments/index'] },
        { root: 'package_misc', pages: ['pages/lottery/index', 'pages/reward/index', 'pages/admire/index', 'pages/report/index', 'pages/about/index', 'pages/recharge/index', 'pages/verify/index', 'pages/answer-verify/index', 'pages/hot-posts/index', 'pages/adv-detail/index', 'pages/multi-adv/index', 'pages/webview/index', 'pages/change-school/index', 'pages/group-code/index', 'pages/welfare/index', 'pages/rules/index', 'pages/maintenance/index', 'pages/plate-list/index', 'pages/plate-detail/index', 'pages/topic-detail/index', 'pages/creator-center/index', 'pages/clock-in/index', 'pages/clock-in-records/index', 'pages/exchange-center/index', 'pages/exchange-records/index', 'pages/activity-list/index', 'pages/sign-up/index', 'pages/activity-verify/index', 'pages/task-center/index', 'pages/collect-folders/index', 'pages/invite/index', 'pages/feedback/index', 'pages/seven-day/index', 'pages/address/index'] },
      ],
      preloadRule: {
        // F6优化: 分包预加载策略优化
        // 原则: 首页只预加载最核心的分包(all网络)，其他页面按需预加载(wifi)
        // 避免一次性预加载过多分包导致流量浪费和启动卡顿
        'pages/index/index': { network: 'all', packages: ['package_errand', 'package_trade'] },
        'pages/message/index': { network: 'wifi', packages: ['package_ai'] },
        // 我的页: 常用杂项+课表+wifi 下补充评分/跨校分包（UI 升级 2026-09: 全分包覆盖）
        'pages/mine/index': { network: 'wifi', packages: ['package_misc', 'package_schedule', 'package_rating', 'package_cross'] }
      }
    },
    h5: {
      publicPath: '/',
      staticDirectory: 'static',
      router: { mode: 'browser' },
      // 与 mini.compile.include 对齐: workspace 包以 TS 源码形式被消费，
      // H5 侧同样需要 Babel 转译（此前缺失导致 build:h5 直接解析 .ts 源码失败）
      compile: {
        include: [
          (filename: string) => /[\\/]packages[\\/][^\\/]+[\\/]src[\\/]/.test(filename)
            || /[\\/]node_modules[\\/]@feige[\\/][^\\/]+[\\/]src[\\/]/.test(filename),
        ],
      },
    },
    alias: {
      '@': path.resolve(__dirname, '..', 'src'),
    }
  }
  if (process.env.NODE_ENV === 'development') return merge({}, baseConfig, devConfig)
  return merge({}, baseConfig, prodConfig)
})
