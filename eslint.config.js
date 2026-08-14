/**
 * ESLint Flat Config — 肥哥校园项目统一配置
 * 覆盖 admin (Vue3) 和 mini-program (Taro)
 */
import js from '@eslint/js'
import vue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'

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
      'server/**',
      '**/target/**',
      // IDE/工具生成物与根目录临时调试文件
      '.qoder/**',
      'test-hook.ts',
      'test-import.ts',
      'apps/admin/dist/**',
      'apps/mini-program/dist/**',
    ],
  },

  // 项目通用规则
  {
    rules: {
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
        process: 'readonly',
      },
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
  },
)
