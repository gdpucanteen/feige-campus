/**
 * 原生页低代码宿主管家：低代码发布后能接管页面，前提是原生页真的挂了宿主槽位。
 * 断的是"每个纳管原生页有低代码宿主且 LowcodeShell 没被重构删掉"这一事实，防止后台发布后毫无反应
 * （默认插槽的降级路径不会报错，只会静默）。
 * settings 自 0.18 起是整页宿主（settings-lowcode），不再是仅顶部壳的 settings-shell；
 * 0.39 起钱包/邀请/反馈/帮助/跑腿订单/二手订单/骑手入驻也加了整页宿主（*-lowcode），
 * 与既有 *-shell 顶部壳并存：整页未发布时仍落回带壳的原生页。
 */
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const SLOTS = [
  { file: '../pages/content-detail/index.vue', pageKey: 'content-detail-shell' },
  { file: '../pages/dm-list/index.vue', pageKey: 'dm-list-shell' },
  { file: '../pages/chat/index.vue', pageKey: 'chat-shell' },
  { file: '../pages/settings/index.vue', pageKey: 'settings-lowcode' },
  { file: '../pages-trade/search/index.vue', pageKey: 'search-shell' },
  { file: '../pages/user-profile/index.vue', pageKey: 'user-profile-shell' },
  { file: '../pages-trade/wallet/index.vue', pageKey: 'wallet-shell' },
  { file: '../pages-trade/invite/index.vue', pageKey: 'invite-shell' },
  { file: '../pages/feedback/index.vue', pageKey: 'feedback-shell' },
  { file: '../pages/help/index.vue', pageKey: 'help-shell' },
  { file: '../pages-trade/errand-order/index.vue', pageKey: 'errand-order-shell' },
  { file: '../pages-trade/rider-invites/index.vue', pageKey: 'rider-invites-shell' },
  { file: '../pages-trade/secondhand-order/index.vue', pageKey: 'secondhand-order-shell' },
  { file: '../pages-trade/rider-onboarding/index.vue', pageKey: 'rider-onboarding-shell' },
  // 3.4 第二批：原生页顶部运营位（只接管顶部可配区，业务芯保持硬编码）。
  { file: '../pages-trade/favorites/index.vue', pageKey: 'favorites-slot' },
  { file: '../pages-trade/notifications/index.vue', pageKey: 'notifications-slot' },
  { file: '../pages-trade/membership/index.vue', pageKey: 'membership-slot' },
  { file: '../pages/topics/index.vue', pageKey: 'topics-slot' },
  { file: '../pages/topic-feed/index.vue', pageKey: 'topic-feed-slot' },
  { file: '../pages-trade/listing-publish/index.vue', pageKey: 'listing-publish-slot' },
  { file: '../pages-trade/errand-publish/index.vue', pageKey: 'errand-publish-slot' },
  // 3.5 第三批：内容型页面底部第二运营位（独立发布，未发布为空）。
  { file: '../pages/feed/index.vue', pageKey: 'feed-bottom-slot' },
  { file: '../pages/topics/index.vue', pageKey: 'topics-bottom-slot' },
  { file: '../pages/topic-feed/index.vue', pageKey: 'topic-feed-bottom-slot' },
  { file: '../pages-trade/favorites/index.vue', pageKey: 'favorites-bottom-slot' },
  { file: '../pages-trade/notifications/index.vue', pageKey: 'notifications-bottom-slot' },
  { file: '../pages-trade/membership/index.vue', pageKey: 'membership-bottom-slot' },
  { file: '../pages/content-detail/index.vue', pageKey: 'content-detail-bottom-slot' },
  { file: '../pages/user-profile/index.vue', pageKey: 'user-profile-bottom-slot' },
  { file: '../pages-trade/search/index.vue', pageKey: 'search-bottom-slot' },
  { file: '../pages/chat/index.vue', pageKey: 'chat-bottom-slot' },
  { file: '../pages/feedback/index.vue', pageKey: 'feedback-bottom-slot' },
  { file: '../pages-trade/errand-order/index.vue', pageKey: 'errand-order-bottom-slot' },
] as const

const FULL_PAGE_HOSTS = [
  { file: '../pages-trade/wallet/index.vue', pageKey: 'wallet-lowcode', shell: 'wallet-shell' },
  { file: '../pages-trade/invite/index.vue', pageKey: 'invite-lowcode', shell: 'invite-shell' },
  { file: '../pages/feedback/index.vue', pageKey: 'feedback-lowcode', shell: 'feedback-shell' },
  { file: '../pages/help/index.vue', pageKey: 'help-lowcode', shell: 'help-shell' },
  { file: '../pages-trade/errand-order/index.vue', pageKey: 'errand-order-lowcode', shell: 'errand-order-shell' },
  { file: '../pages-trade/secondhand-order/index.vue', pageKey: 'secondhand-order-lowcode', shell: 'secondhand-order-shell' },
  { file: '../pages-trade/rider-onboarding/index.vue', pageKey: 'rider-onboarding-lowcode', shell: 'rider-onboarding-shell' },
] as const

describe('原生页壳槽位接线', () => {
  for (const slot of SLOTS) {
    it(`${slot.pageKey}：页面内挂了壳槽位且已 import LowcodeShell`, () => {
      const source = readFileSync(fileURLToPath(new URL(slot.file, import.meta.url)), 'utf8')
      expect(source).toContain(`<LowcodeShell page-key="${slot.pageKey}"`)
      expect(source).toMatch(/import LowcodeShell from ['"](?:\.\.\/)+lowcode\/render\/LowcodeShell\.vue['"]/)
    })
  }

  it('feed-slot：信息流顶部直接用 useLowcodePage 接管，且 pageKey 已登记为可渲染槽位', () => {
    const source = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), '../pages/feed/index.vue'), 'utf8')
    expect(source).toContain("useLowcodePage('feed-slot'")
    expect(source).toContain('reportRenderError(context.pageKey')
  })
})

describe('LowcodeShell 自身取数生命周期', () => {
  it('嵌入原生页的壳必须自己触发 refresh，不能只等整页宿主驱动', () => {
    const source = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), './render/LowcodeShell.vue'), 'utf8')
    expect(source).toContain('onMounted(')
    expect(source).toContain('void page.refresh()')
    expect(source).toContain(':data-page-key="pageKey"')
  })

  it('底部第二运营位为固定底栏预留高度，避免内容被盖住', () => {
    const source = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), './render/LowcodeShell.vue'), 'utf8')
    expect(source).toContain("[data-page-key$='-bottom-slot']")
    expect(source).toContain('var(--h5-bottomnav-h, 0px)')
  })
})

describe('整页低代码宿主接线（未发布时保留原生兜底）', () => {
  for (const host of FULL_PAGE_HOSTS) {
    it(`${host.pageKey}：整页宿主包裹原生页，内部保留 ${host.shell} 顶部壳`, () => {
      const source = readFileSync(fileURLToPath(new URL(host.file, import.meta.url)), 'utf8')
      expect(source).toContain(`<LowcodeShell page-key="${host.pageKey}">`)
      expect(source).toContain(`<LowcodeShell page-key="${host.shell}" />`)
      expect(source).toMatch(/<\/LowcodeShell>\s*(?:<!--[\s\S]*?-->\s*)?(?:<LowcodeShell page-key="[^"]+-bottom-slot" \/>\s*)?<\/template>/)
    })
  }
})
