import path from 'path'
import { defineConfig } from '@tarojs/cli'
import devConfig from './dev'
import prodConfig from './prod'

export default defineConfig(async (merge) => {
  const baseConfig = {
    projectName: 'feige-campus',
    date: '2026-7-15',
    designWidth: 750,
    deviceRatio: { 640: 2.34 / 2, 750: 1, 828: 1.81 / 2 },
    sourceRoot: 'src',
    outputRoot: 'dist',
    plugins: ['@tarojs/plugin-html'],
    defineConstants: {},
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
      // P0-3修复: 确保workspace包（如@feige/i18n）被babel正确转译，避免 import type 语法导致构建失败
      compile: {
        exclude: [],
      },
      // P2修复: 添加splitChunks优化，防止主包超过2MB限制
      // P0-3修复: compile.exclude=[] 确保workspace包不被排除出编译
      webpackChain(chain: { merge: (config: Record<string, unknown>) => void }) {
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
      },
      subPackages: [
        { root: 'package_errand', pages: ['pages/errand-list/index', 'pages/errand-detail/index', 'pages/errand-publish/index', 'pages/my-orders/index', 'pages/my-center/index'] },
        { root: 'package_trade', pages: ['pages/secondhand/index', 'pages/secondhand/detail', 'pages/secondhand/publish', 'pages/secondhand/my-center', 'pages/secondhand/my-orders', 'pages/secondhand/payment', 'pages/party-list/index', 'pages/party-detail/index', 'pages/party/publish/index', 'pages/party/manage/index', 'pages/party/my-joins/index', 'pages/party/my-posts/index', 'pages/party/search/index'] },
        { root: 'package_ai', pages: ['pages/ai-chat/index'] },
        { root: 'package_schedule', pages: ['pages/schedule/index', 'pages/add/index', 'pages/settings/index', 'pages/edu-system/index', 'pages/time-schedule/index', 'pages/reviews/index', 'pages/review-detail/index', 'pages/review-add/index'] },
        { root: 'package_rating', pages: ['pages/category-list/index', 'pages/object-list/index', 'pages/object-detail/index', 'pages/share-poster/index'] },
        { root: 'package_cross', pages: ['pages/square/index', 'pages/school-list/index', 'pages/publish/index', 'pages/detail/index', 'pages/comments/index'] },
        { root: 'package_misc', pages: ['pages/lottery/index', 'pages/reward/index', 'pages/admire/index', 'pages/report/index', 'pages/about/index', 'pages/recharge/index', 'pages/verify/index', 'pages/answer-verify/index', 'pages/hot-posts/index', 'pages/adv-detail/index', 'pages/multi-adv/index', 'pages/webview/index', 'pages/change-school/index', 'pages/group-code/index', 'pages/welfare/index', 'pages/rules/index', 'pages/maintenance/index'] },
      ],
      preloadRule: {
        'pages/index/index': { network: 'all', packages: ['package_errand', 'package_trade'] },
        'pages/message/index': { network: 'wifi', packages: ['package_ai'] },
        'pages/mine/index': { network: 'wifi', packages: ['package_schedule', 'package_rating', 'package_cross', 'package_misc'] }
      }
    },
    h5: {
      publicPath: '/',
      staticDirectory: 'static',
      router: { mode: 'browser' },
    },
    alias: {
      '@': path.resolve(__dirname, '..', 'src'),
    }
  }
  if (process.env.NODE_ENV === 'development') return merge({}, baseConfig, devConfig)
  return merge({}, baseConfig, prodConfig)
})
