/**
 * Taro 运行时懒加载：低代码组件在 jsdom 单测里被静态导入时，直接 `import '@tarojs/taro'`
 * 会触发 Taro DOM 扩展的编译期全局（ENABLE_INNER_HTML 等）缺失，导致整套件收集失败。
 * 组件只在真正触发动作/提示时取运行时，静态导入保持零 Taro 依赖。
 */
type TaroRuntime = typeof import('@tarojs/taro')

export async function taroRuntime(): Promise<TaroRuntime> {
  const mod = await import('@tarojs/taro')
  return ((mod as unknown as { default?: TaroRuntime }).default ?? mod) as TaroRuntime
}
