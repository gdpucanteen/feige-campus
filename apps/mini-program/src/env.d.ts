/// <reference types="@tarojs/taro" />

declare module '*.vue' {
  import { DefineComponent } from 'vue'
  const component: DefineComponent<{}, {}, any>
  export default component
}

// 匿名 persona 预设头像（v2/shared/anonymous-avatars.ts）：Taro 4.3 的类型包不含
// 资产模块声明（declare module '*.png' 只在 CLI 模板里），这里补上让 ES import
// 拿到 string（构建期由 webpack/vite 落成打包内 URL）。
declare module '*.png' {
  const src: string
  export default src
}

// TS 6 起 side-effect 导入未知扩展名报 TS2882：样式入口由构建链消费，类型面补空声明
declare module '*.scss'
