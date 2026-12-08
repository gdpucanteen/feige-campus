import type { InjectionKey, Ref } from 'vue'

/**
 * 低代码页面“进行中动作”注入键。
 *
 * 单独成模块而不是挂在 use-lowcode-page 上：页面宿主/节点测试经常整模块 mock
 * useLowcodePage，键若和 composable 同模块，mock 后 provide/inject 会拿不到 Symbol
 * 而直接抛 “No export is defined on the mock”。键是纯契约，不应被业务 mock 波及。
 */
export const LOWCODE_PENDING_ACTIONS_KEY: InjectionKey<Ref<ReadonlySet<string>>> =
  Symbol('lowcodePendingActions')
