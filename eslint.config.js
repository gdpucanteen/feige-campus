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
