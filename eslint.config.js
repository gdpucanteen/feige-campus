/**
 * ESLint Flat Config — 肥哥校园项目统一配置
 * 覆盖 admin (Vue3) 和 mini-program (Taro)
 */
import js from '@eslint/js'
import vue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'
import globals from 'globals'

export default tseslint.config(
  // 基础 JS 规则
  js.configs.recommended,

  // TypeScript 规则
  ...tseslint.configs.recommended,

  // Vue 规则
  ...vue.configs['flat/recommended'],

  // 全局忽略
  {
    ignores: [
      '**/dist/**',
      '**/node_modules/**',
      '**/.turbo/**',
      '**/coverage/**',
      '**/*.d.ts',
      // 后端 Java 工程由独立门禁（Maven/SpotBugs）管控，前端 ESLint 不扫描
      'server-v2/**',
      '**/target/**',
      // IDE/工具生成物与根目录临时调试文件
      '.qoder/**',
      'test-hook.ts',
      'test-import.ts',
      'apps/admin/dist/**',
      'apps/mini-program/dist/**',
      // B12: weapp 构建产物按 TARO_ENV 分离到独立 outputRoot（8e5a21eb）
      'apps/mini-program/dist-weapp/**',
      // weapp 原生自定义 tabBar（.gitignore 在册的构建产物，由 src 编译生成）
      'apps/mini-program/custom-tab-bar/**',
      // 覆盖率/临时排查脚本（未入库）
      'apps/mini-program/tmp/**',
      // k6 性能测试脚本运行在 k6 运行时（非 Node/浏览器），使用 __ENV/__VU 等全局变量
      'scripts/perf/**',
      // vue-tsc emits this runtime config from vite.config.ts; lint the source only.
      'apps/admin/vite.config.js',
    ],
  },

  // 项目通用规则
  {
    rules: {
      // RC-1防护: 禁止在条件表达式中赋值（if (data.code = 200) 赋值Bug）
      'no-cond-assign': 'error',
      // RC-1防护: 强制使用 === 而非 ==（防止赋值/比较混淆）
      'eqeqeq': ['error', 'always'],
      // 禁止 console（允许 console.warn/error）
      'no-console': ['warn', { allow: ['warn', 'error'] }],
      // 禁止空代码块 catch {}
      'no-empty': ['error', { allowEmptyCatch: false }],
      // 未使用变量（允许带 _ 前缀的参数）
      '@typescript-eslint/no-unused-vars': ['error', {
        argsIgnorePattern: '^_',
        varsIgnorePattern: '^_',
      }],
      // 门禁增强: 禁止未使用表达式
      '@typescript-eslint/no-unused-expressions': 'error',
      // 门禁增强: 禁止require
      '@typescript-eslint/no-require-imports': 'error',
      // 门禁增强: 禁止空函数(构造函数除外)
      '@typescript-eslint/no-empty-function': ['error', { allow: ['constructors'] }],
      // 约束②: 禁止显式any（降级为warn，避免大规模重构unknown导致TS编译失败）
      '@typescript-eslint/no-explicit-any': 'warn',
      // BUG-5防护: 禁止在 import 语句之前使用 const/let（ES module import 会被提升，但代码可读性和安全性需要 import 在前）
      // 见 ListBlocks/MediaBlocks import 顺序 bug
      // TBUG-8修复: eslint-plugin-import 未安装，此规则会导致 ESLint 启动报错
      // 安装 eslint-plugin-import 后可恢复此规则
      // 'import/first': 'error',
      // BUG-4防护: 禁止使用未定义的变量（如 useI18n 在 import 之前调用）
      'no-use-before-define': ['error', {
        functions: false,
        variables: true,
        classes: true,
        allowNamedExports: true,
      }],
      // Vue 特定规则
      'vue/multi-word-component-names': 'off',
      'vue/no-unused-vars': 'warn',
      'vue/require-default-prop': 'off',
      'vue/attributes-order': 'warn',
      // 格式类规则交给 Prettier 处理（避免 ESLint 与 Prettier 冲突，清除纯格式 warning）
      'vue/singleline-html-element-content-newline': 'off',
      'vue/multiline-html-element-content-newline': 'off',
      'vue/max-attributes-per-line': 'off',
      'vue/html-indent': 'off',
      'vue/html-self-closing': 'off',
      'vue/first-attribute-linebreak': 'off',
      'vue/html-closing-bracket-newline': 'off',
      'vue/html-closing-bracket-spacing': 'off',
      // v-html 已用 DOMPurify 净化，关闭 XSS 警告
      'vue/no-v-html': 'off',
      // 模板变量遮蔽不影响运行时
      'vue/no-template-shadow': 'off',
      // BUG-9/10防护: Vue script setup 中 import 必须在最顶部
      'vue/block-order': ['error', {
        // Taro pages in this repository intentionally keep the template first.
        // This is also the order emitted by the project scaffolding.
        order: ['template', 'script', 'style'],
      }],
      // Vue <script setup> callbacks are registered before their const
      // implementations execute; the generic rule reports these valid refs.
      'no-irregular-whitespace': 'off',
      // 强制使用单引号
      'quotes': ['warn', 'single', { avoidEscape: true, allowTemplateLiterals: true }],
      // 分号
      'semi': ['warn', 'never'],
      // 缩进由 Prettier 管，ESlint 不重复
      'indent': 'off',
    },
  },

  // 小程序环境: Taro 编译时通过 defineConstants 注入 process.env，需声明全局变量
  {
    files: ['apps/mini-program/**/*.ts', 'apps/mini-program/**/*.vue'],
    languageOptions: {
      globals: {
        ...globals.browser,
        process: 'readonly',
      },
    },
  },

  // 管理后台（浏览器应用）：eslint 10 起不再隐式认识 console/document 等宿主全局
  {
    files: ['apps/admin/**/*.ts', 'apps/admin/**/*.vue'],
    languageOptions: {
      globals: globals.browser,
    },
  },

  // 管理后台的 Node 工具脚本（i18n 提取/生成等 .mjs）
  {
    files: ['apps/admin/scripts/**/*.mjs', 'apps/admin/scripts/**/*.cjs'],
    languageOptions: {
      globals: globals.node,
    },
  },

  // 小程序的 Node 工具脚本（i18n 提取等）
  {
    files: ['apps/mini-program/scripts/**/*.mjs', 'apps/mini-program/scripts/**/*.cjs'],
    languageOptions: {
      globals: globals.node,
    },
  },

  // 共享包的全局声明：eslint 10 起不再隐式认识 console/document 等宿主全局
  {
    // Node 运行时（i18n 构建脚本）
    files: [
      'packages/i18n/**/*.ts',
      'packages/i18n/**/*.js',
      'packages/i18n/**/*.mjs',
      'packages/i18n/**/*.cjs',
    ],
    languageOptions: {
      globals: globals.node,
    },
  },
  {
    // 浏览器运行时（ui 组件库）
    files: ['packages/ui/**/*.ts', 'packages/ui/**/*.vue'],
    languageOptions: {
      globals: globals.browser,
    },
  },

  // Node.js 配置文件: babel.config.js / vitest.config.ts 等需要 Node.js 全局变量
  {
    files: ['**/babel.config.js', '**/vitest.config.ts', '**/vitest.setup.ts'],
    languageOptions: {
      globals: {
        module: 'readonly',
        require: 'readonly',
        process: 'readonly',
        __dirname: 'readonly',
        __filename: 'readonly',
        exports: 'readonly',
      },
    },
  },

  // Node.js 脚本目录: 根 scripts/、各 package 与 app 的 scripts/ 及根配置文件
  {
    files: [
      'scripts/**/*.mjs',
      'scripts/**/*.cjs',
      'packages/*/scripts/**',
      'apps/*/scripts/**',
      'eslint.config.js',
      '**/vite.config.js',
      '**/playwright.config.ts',
    ],
    languageOptions: {
      globals: {
        process: 'readonly',
        require: 'readonly',
        module: 'readonly',
        exports: 'readonly',
        __dirname: 'readonly',
        __filename: 'readonly',
        Buffer: 'readonly',
        URL: 'readonly',
        console: 'readonly',
      },
    },
    rules: {
      // 脚本文件使用 console 输出进度/日志是正常的
      'no-console': 'off',
    },
  },

  // CommonJS 脚本（.cjs）天然使用 require，豁免 no-require-imports（文件级 override）
  {
    files: ['**/*.cjs'],
    rules: {
      '@typescript-eslint/no-require-imports': 'off',
    },
  },

  // Vue 文件特定配置
  {
    files: ['**/*.vue'],
    languageOptions: {
      parserOptions: {
        parser: tseslint.parser,
      },
    },
    rules: {
        'no-use-before-define': 'off',
        'vue/block-order': 'off',
      },
  },
  // Test stubs intentionally colocate several lightweight components and use
  // broad values to model third-party UI contracts.
  {
    files: ['**/*.spec.ts', '**/*.test.ts', 'apps/admin/src/test/**/*.ts'],
    rules: {
      'vue/one-component-per-file': 'off',
      'vue/require-prop-types': 'off',
      '@typescript-eslint/no-explicit-any': 'off',
    },
  },
)
