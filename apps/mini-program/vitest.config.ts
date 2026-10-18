import { defineConfig } from 'vitest/config'
import { resolve } from 'path'
import vue from '@vitejs/plugin-vue'
import { dirname } from 'path'
import { fileURLToPath } from 'url'

const projectRoot = dirname(fileURLToPath(import.meta.url))

export default defineConfig({
  root: projectRoot,
  plugins: [vue()],
  test: {
    environment: 'jsdom',
    globals: true,
    // Keep mocks isolated between tests, matching the admin test environment.
    clearMocks: true,
    // 契约时间是带时区的 date-time，页面渲染换算到用户本地时区（formatDateTime 的既定语义）。
    // 测试进程钉在 UTC：期望值按 UTC 字符串硬编码后，在任何时区的机器（含 UTC 的 CI）上结果一致。
    env: {
      TZ: 'UTC',
    },
    include: ['src/**/*.{test,spec}.{ts,js}'],
    coverage: {
      provider: 'v8',
      reporter: ['text', 'json', 'html', 'lcov'],
      reportsDirectory: './coverage',
      // V2-only: 覆盖率统计面 = src/v2（页面 + API client）+ 应用入口。
      // V1 的 services/stores/utils/composables/components 目录与按其标定的
      // 90% 门槛已随 V1 删除；V2 门槛按 2026-09-29 实测基线棘轮（只升不降）。
      include: ['src/v2/**/*.ts', 'src/v2/**/*.vue', 'src/app.ts'],
      exclude: ['src/**/*.spec.ts', 'src/**/*.d.ts', 'src/**/*.config.ts'],
      thresholds: {
        // 口径迁移（2026-10-02，B2 工具链升级）：vitest 3→4 v8 provider 改用
        // AST 精确重映射，同一代码树/同一批 408 个测试的实测 Stmts 80→78.32。
        // 门槛按新口径实测重标定（Stmts 78.32 / Lines 80.94 / Branch 70.8 /
        // Funcs 61.06），棘轮自新口径起只升不降。
        // 2026-10-15 覆盖率推进：补 follows/membership 两页 + 8 个低代码渲染组件
        // + transports 适配器测试，实测 Stmts 80.08 / Lines 83.18 / Funcs 70.73 /
        // Branch 73.21，门槛随之上调（仍留 ~0.1~0.3pp 抖动余量）。
        // 2026-10-17 覆盖率推进：补 app.ts H5 外壳（返回栏/侧栏/底栏/红点/主题）+
        // 修复并发写入方遗留的过时用例，实测 Stmts 81.37 / Lines 84.44 /
        // Funcs 71.88 / Branch 73.83，门槛随之上调。
        // 2026-10-17 第二轮：补 feed 页入口/分享海报/收藏选夹/举报向导 + weapp 分支
        // （canvas 出图）用例，实测 Stmts 83.06 / Lines 86.2 / Funcs 73.23 / Branch 74.62。
        // 2026-10-17 第三轮（兼容性清理 + 测试健壮性 + 覆盖率推进）：
        //  - 删除 feige-campus 并发写入遗留的兼容性/过时代码与假用例，重写测试；
        //  - secondhand-order（最大缺口）从 Stmts 79% 推进到 97.6% / Lines 99.8%，新增 49 例；
        //  - listing-publish 从 Lines 90% 推进到 93%，errand-order 补模板句柄/导航/分页用例；
        //  全量 93 文件 / 1193 用例全绿，实测 Stmts 84.35 / Lines 87.53 / Funcs 77.27 / Branch 76.62。
        //  门槛随之上调（留 ~1pp 抖动余量），棘轮自本口径起只升不降。
        // 2026-10-17 第四轮（覆盖率补强）：补 notifications 页面壳转发层（useReachBottom /
        //  usePullDownRefresh / defineExpose 委托，Stmts/Funcs 100%）+ 13 个此前从未被任何用例
        //  挂载的低代码渲染组件（OrderCard/ProductInfo/PriceTag/StatusPill/NoticeBar/OperationSlot/
        //  PageFooter/QuickEntryGrid/Spacer/SwiperBanner/ProductGallery/TopicChip/DataList，
        //  全部 Stmts/Funcs 100%），全量 94 文件 / 1210 用例全绿，实测 Stmts 85.42 /
        //  Lines 88.57 / Funcs 78.99 / Branch 77.83，门槛随之上调（留 ~1pp 余量）。
        // 2026-10-18 第五轮（真实缺口补强）：
        //  - account-restriction.ts / offline-banner.ts 两个被 4 个页面 import 却零直测的
        //    工具模块 → 全指标 100%（31 例）；
        //  - wallet 页 66%→100% 全指标（25 例），并修复"充值成功 ¥¥"双重货币符号生产缺陷
        //    （先加复现用例外再按最小修复落地）；
        //  - LowcodeNode.vue 分发器 77%→97% 语句 / 52%→90% 分支（+52 例：全部 31 个组件族
        //    真实挂载、三种子节点渲染块的事件冒泡、编辑器壳层空值/脏值/最小阈值分支）；
        //  - 同步修复 feed/index.weapp.spec.ts 的 qrcode mock（页面改命名空间动态 import 后
        //    default-only mock 失效）——并发写入流的过时用例；
        //  全量 96 文件 / 1312 用例全绿，实测 Stmts 86.64 / Lines 89.65 / Funcs 81.38 /
        //  Branch 80.66，门槛随之上调（留 ~1pp 余量）。
        lines: 88.5,
        statements: 85.5,
        functions: 80.5,
        branches: 79.5,
      },
    },
  },
  resolve: {
    alias: {
      '@': resolve(projectRoot, 'src'),
    },
  },
})
