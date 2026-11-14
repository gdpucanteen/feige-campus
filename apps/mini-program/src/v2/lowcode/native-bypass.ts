/**
 * 整页低代码的“回原生写”旁路。
 *
 * 背景：钱包/邀请/反馈/帮助/跑腿订单/二手订单/骑手入驻的原生页外层都挂了
 * `<LowcodeShell page-key="*-lowcode">`。一旦该页整页方案发布，模板里的
 * “回原生写”动作如果只跳到同一个原生路由，会被宿主再次接管，形成
 * “低代码 → 原生 → 低代码”的死循环，用户永远到不了原生提交表单。
 *
 * 约定：整页低代码模板发起的原生跳转统一带 `__lc=native`；
 * 原生页里的 LowcodeShell 看到该参数就只渲染默认插槽，不再拉取/渲染低代码。
 * 该参数只关闭低代码渲染，不改变原生页参数白名单，也不构成权限绕过。
 */
export const NATIVE_BYPASS_PARAM = '__lc'
export const NATIVE_BYPASS_VALUE = 'native'

export function isNativeBypass(params: Record<string, string | undefined> | null | undefined): boolean {
  return params?.[NATIVE_BYPASS_PARAM] === NATIVE_BYPASS_VALUE
}
