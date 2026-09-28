/// <reference types="vite/client" />

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  const component: DefineComponent<Record<string, unknown>, Record<string, unknown>, unknown>
  export default component
}

interface ImportMetaEnv {
  readonly VITE_API_BASE: string
  /** V2 页面族的源；缺省不填 = 同源 /api/v2（见 src/v2/api/client.ts 的 resolveV2BaseUrl）。 */
  readonly VITE_V2_API_BASE?: string
  readonly VITE_MINI_H5_PREVIEW_URL?: string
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
