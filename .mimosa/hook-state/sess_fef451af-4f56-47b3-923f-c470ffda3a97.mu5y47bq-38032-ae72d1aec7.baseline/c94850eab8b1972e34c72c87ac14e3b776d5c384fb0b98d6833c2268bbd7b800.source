declare module 'vue-echarts' {
  import type { DefineComponent } from 'vue'
  const VChart: DefineComponent<Record<string, unknown>, Record<string, unknown>, unknown>
  export default VChart
}

declare module 'echarts/core' {
  export function use(components: readonly unknown[]): void
}

declare module 'echarts/renderers' {
  export const CanvasRenderer: unknown
}

declare module 'echarts/charts' {
  export const BarChart: unknown
  export const LineChart: unknown
  export const PieChart: unknown
}

declare module 'echarts/components' {
  export const GridComponent: unknown
  export const TooltipComponent: unknown
  export const LegendComponent: unknown
}

declare module 'dompurify' {
  export interface Config {
    USE_PROFILES?: Record<string, boolean>
    ALLOWED_TAGS?: string[]
    ALLOWED_ATTR?: string[]
    ALLOW_DATA_ATTR?: boolean
  }

  export interface DOMPurifyInstance {
    sanitize(source: string, config?: Config): string
  }

  const DOMPurify: DOMPurifyInstance
  export default DOMPurify
}
