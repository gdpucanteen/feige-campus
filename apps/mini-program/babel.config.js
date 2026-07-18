// babel.config.js — Taro 4.2 + Vue 3 + TypeScript
// 解决 <script setup lang="ts"> 编译后渲染函数中的 TypeScript 注解无法被 babel-loader 解析的问题
module.exports = {
  presets: [
    ['taro', {
      framework: 'vue3',
      ts: true,
      compiler: 'webpack5',
    }],
  ],
}
