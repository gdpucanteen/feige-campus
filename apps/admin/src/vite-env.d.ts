/// <reference types="vite/client" />

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  const component: DefineComponent<Record<string, unknown>, Record<string, unknown>, unknown>
  export default component
}

interface ImportMetaEnv {
  readonly VITE_API_BASE: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}

// RBAC: 扩展 vue-router 的 RouteMeta 类型
import 'vue-router'
declare module 'vue-router' {
  interface RouteMeta {
    title?: string
    i18nKey?: string
    icon?: string
    hidden?: boolean
    roles?: string[]
  }
}
