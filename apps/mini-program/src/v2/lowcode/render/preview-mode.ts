import { computed, inject, provide, type ComputedRef, type InjectionKey } from 'vue'

/**
 * 编辑器 H5 预览态：只渲染画布，不向业务接口取数。
 *
 * 编辑器 iframe 没有小程序登录态，设置卡若照常 GET 会稳定拿到 401 并在页面上印
 * “缺少访问令牌”，这既不是真实页面状态，也会污染视觉基线。由 LowcodeNode 在
 * editorShell 子树里 provide，运行时页面（editorShell=false）完全不受影响。
 */
export const LOWCODE_PREVIEW_MODE: InjectionKey<ComputedRef<boolean>> = Symbol('lowcode-preview-mode')

export function provideLowcodePreviewMode(isPreview: () => boolean): void {
  provide(LOWCODE_PREVIEW_MODE, computed(isPreview))
}

export function useLowcodePreviewMode(): ComputedRef<boolean> {
  return inject(LOWCODE_PREVIEW_MODE, computed(() => false))
}
