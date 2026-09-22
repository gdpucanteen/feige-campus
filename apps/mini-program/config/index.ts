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
      // V2-only: 页面注册只看 src/app.config.ts（13 个 v2 主包页面），
      // 原 subPackages/preloadRule 镜像随 V1 分包（package_*）一并删除。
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
