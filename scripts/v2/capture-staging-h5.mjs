// Capture real staging-backed H5 pages (published lowcode pages) for G7 evidence.
// Usage: node scripts/v2/capture-staging-h5.mjs --token-file=audit-evidence/g7-token.txt
import { createRequire } from 'node:module'
import { readFileSync, mkdirSync } from 'node:fs'
import { resolve } from 'node:path'

const require = createRequire(resolve('apps/admin/package.json'))
const { chromium } = require('@playwright/test')

const BASE = process.env.H5_BASE ?? 'http://127.0.0.1:10086'
const OUT = resolve('audit-evidence/lowcode-staging-h5')
const tokenFile = process.argv.find((a) => a.startsWith('--token-file='))?.split('=')[1] ?? 'audit-evidence/g7-token.txt'
const token = readFileSync(resolve(tokenFile), 'utf8').trim()
const THEME = process.env.H5_THEME === 'dark' ? 'dark' : 'light'

const PAGES = [
  // 详情页必须带 staging 真实业务 ID，否则模板只渲染数据源失败态，不能作为发布页证据。
  { key: 'activity-detail', path: '/#/activity?activityId=01a0f9d0-d930-77c8-86e7-73f5a942b71e', title: '活动详情模板（staging 实发 activity-detail）' },
  { key: 'product-detail', path: '/#/product?listingId=01a19430-c807-7000-b514-f3842df6d994', title: '商品详情模板（staging 实发 product-detail）' },
  { key: 'settings-lowcode', path: '/#/settings-lowcode', title: '设置（staging 实发 settings-lowcode）' },
  { key: 'help-lowcode', path: '/#/help-lowcode', title: '帮助与客服（staging 实发 help-lowcode）' },
  { key: 'feedback-lowcode', path: '/#/feedback-lowcode', title: '我的反馈（staging 实发 feedback-lowcode）' },
  { key: 'wallet-lowcode', path: '/#/wallet-lowcode', title: '钱包（staging 实发 wallet-lowcode）' },
  { key: 'invite-lowcode', path: '/#/invite-lowcode', title: '邀请有礼（staging 实发 invite-lowcode）' },
  { key: 'errand-order-lowcode', path: '/#/errand-order-lowcode', title: '跑腿订单（staging 实发 errand-order-lowcode）' },
  { key: 'secondhand-order-lowcode', path: '/#/secondhand-order-lowcode', title: '二手订单（staging 实发 secondhand-order-lowcode）' },
  { key: 'rider-onboarding-lowcode', path: '/#/rider-onboarding-lowcode', title: '骑手入驻（staging 实发 rider-onboarding-lowcode）' },
  // 底部第二运营位（2026-11-29，7 个独立 pageKey，staging 实发）：必须截宿主原生页底部。
  { key: 'feed-bottom-slot', path: '/#/v2/pages/feed/index', title: '信息流底部运营位（staging 实发 feed-bottom-slot）' },
  { key: 'topics-bottom-slot', path: '/#/v2/pages/topics/index', title: '话题广场底部运营位（staging 实发 topics-bottom-slot）' },
  { key: 'favorites-bottom-slot', path: '/#/v2/pages-trade/favorites/index', title: '收藏底部运营位（staging 实发 favorites-bottom-slot）' },
  { key: 'notifications-bottom-slot', path: '/#/v2/pages-trade/notifications/index', title: '通知底部运营位（staging 实发 notifications-bottom-slot）' },
  { key: 'membership-bottom-slot', path: '/#/v2/pages-trade/membership/index', title: '会员底部运营位（staging 实发 membership-bottom-slot）' },
  { key: 'feedback-bottom-slot', path: '/#/v2/pages/feedback/index', title: '反馈底部运营位（staging 实发 feedback-bottom-slot）' },
  { key: 'errand-order-bottom-slot', path: '/#/v2/pages-trade/errand-order/index', title: '跑腿订单底部运营位（staging 实发 errand-order-bottom-slot）' },
  // 2026-11-29 晚补齐余下 5 个底部槽，目标 12/12。
  { key: 'topic-feed-bottom-slot', path: '/#/v2/pages/topic-feed/index?id=01a10d88-9dbb-7ea4-b793-a3a340f29531&name=%E6%A0%A1%E5%9B%BE%E6%B4%BB%E5%8A%A8', title: '话题详情底部运营位（staging 实发 topic-feed-bottom-slot）' },
  { key: 'content-detail-bottom-slot', path: '/#/v2/pages/content-detail/index?id=01a10293-c9e9-77ee-a616-15dfab0302d9', title: '内容详情底部运营位（staging 实发 content-detail-bottom-slot）' },
  { key: 'user-profile-bottom-slot', path: '/#/v2/pages/user-profile/index?userId=01a1028a-e3ee-710c-a3ba-c7c9ef8b5cd4', title: '用户主页底部运营位（staging 实发 user-profile-bottom-slot）' },
  { key: 'search-bottom-slot', path: '/#/v2/pages-trade/search/index?q=%E7%94%A8%E5%8D%95%E8%BD%A6', title: '搜索底部运营位（staging 实发 search-bottom-slot）' },
  { key: 'chat-bottom-slot', path: '/#/v2/pages/chat/index?id=01a22573-7fce-7000-957f-3fceb4d1a40b', title: '聊天页底部运营位（staging 实发 chat-bottom-slot）' },
  // 2026-11-29 晚：staging 逐模板补齐 19 个缺失页，使 29 个可达模板全部真发布；home 模板因 /#/home 落原生 feed 单列说明。
  { key: 'home', path: '/#/home', title: '校园首页模板（campus-home-v1，原生宿主内嵌低代码渲染）' },
  { key: 'activity-list', path: '/#/list', title: '通用列表模板（generic-list-v1）' },
  { key: 'article', path: '/#/article', title: '图文内容模板（content-article-v1）' },
  { key: 'profile', path: '/#/profile', title: '个人中心模板（profile-v1）' },
  { key: 'forum-home', path: '/#/forum', title: '论坛首页模板（forum-home-v1）' },
  { key: 'errand-publish', path: '/#/errand', title: '跑腿下单模板（errand-publish-v1）' },
  { key: 'secondhand-list', path: '/#/secondhand', title: '二手列表模板（secondhand-list-v1）' },
  { key: 'feed-lowcode', path: '/#/feed-lowcode', title: '信息流模板（feed-v1）' },
  { key: 'search-lowcode', path: '/#/search-lowcode', title: '内容搜索模板（search-v1）' },
  { key: 'search-all-lowcode', path: '/#/search-all-lowcode', title: '全站搜索模板（search-all-v1）' },
  { key: 'publish-lowcode', path: '/#/publish-lowcode', title: '发布入口模板（publish-v1）' },
  { key: 'content-detail-lowcode', path: '/#/content-detail-lowcode?id=01a10293-c9e9-77ee-a616-15dfab0302d9', title: '帖子详情模板（content-detail-v1）' },
  { key: 'dm-list-lowcode', path: '/#/dm-list-lowcode', title: '私信列表模板（dm-list-v1）' },
  { key: 'chat-lowcode', path: '/#/chat-lowcode?conversationId=01a22573-7fce-7000-957f-3fceb4d1a40b&targetUserId=01a1028a-e3ee-710c-a3ba-c7c9ef8b5cd4', title: '会话记录模板（chat-v1）' },
  { key: 'notifications-lowcode', path: '/#/notifications-lowcode', title: '通知中心模板（notifications-v1）' },
  { key: 'favorites-lowcode', path: '/#/favorites-lowcode', title: '我的收藏模板（favorites-v1）' },
  { key: 'address-book-lowcode', path: '/#/address-book-lowcode', title: '地址簿模板（address-book-v1）' },
  { key: 'topics-lowcode', path: '/#/topics-lowcode', title: '话题广场模板（topics-v1）' },
  { key: 'topic-feed-lowcode', path: '/#/topic-feed-lowcode?topicId=01a10d88-9dbb-7ea4-b793-a3a340f29531', title: '话题内容流模板（topic-feed-v1）' },
  { key: 'user-profile-lowcode', path: '/#/user-profile-lowcode?userId=01a1028a-e3ee-710c-a3ba-c7c9ef8b5cd4', title: '个人主页模板（user-profile-public-v1）' },
]

mkdirSync(OUT, { recursive: true })
const browser = await chromium.launch()
const context = await browser.newContext({
  viewport: { width: 390, height: 844 },
  deviceScaleFactor: 2,
  isMobile: true,
  hasTouch: true,
  locale: 'zh-CN',
  ignoreHTTPSErrors: BASE.startsWith('https://'),
})
await context.addInitScript(({ t, theme }) => {
  // Taro H5 storage shape is localStorage[key] = JSON.stringify({ data })
  localStorage.setItem('v2_access_token', JSON.stringify({ data: t }))
  localStorage.setItem('feige.mini.locale', JSON.stringify({ data: 'zh-CN' }))
  localStorage.setItem('feige-theme-mode', JSON.stringify({ data: theme }))
}, { t: token, theme: THEME })

const results = []
for (const p of PAGES) {
  console.error(`[capture] start ${p.key}`)
  const page = await context.newPage()
  const errors = []
  page.on('pageerror', (e) => errors.push(String(e.message).slice(0, 200)))
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text().slice(0, 200))
  })
  let ok = false
  let shellNodes = 0
  let shellPresent = 0
  let runtimeStatus = 0
  page.on('response', (r) => {
    if (r.url().includes(`/api/v2/lowcode/pages/${p.key}/runtime`)) runtimeStatus = r.status()
  })
  let bodyText = ''
  let slotText = ''
  let slotTop = 0
  try {
    const runtimeResponse = page.waitForResponse((r) => r.url().includes(`/api/v2/lowcode/pages/${p.key}/runtime`), { timeout: 5_000 }).catch(() => null)
    await page.goto(BASE + p.path, { waitUntil: 'domcontentloaded', timeout: 45_000 })
    // staging 页会持续重连 /ws/chat（403 角色限制），networkidle 永远等不到；
    // 改为先挂等待再导航，捕获 runtime 响应；原生宿主页没有该请求，5s 后走兜底等待。
    await runtimeResponse
    await page.waitForTimeout(1200)
    const isBottomSlot = p.key.endsWith('-bottom-slot')
    if (isBottomSlot) {
      // 底部槽在文档流末尾；先把 Taro 页面容器滚到最底，证明它没有被固定底栏盖住。
      // 反馈/跑腿订单页同时有整页 `*-lowcode` 壳，必须按 data-page-key 精确定位底部槽。
      const selector = `.feige-lowcode-shell[data-page-key="${p.key}"]`
      await page.evaluate((sel) => {
        const slot = document.querySelector(sel)
        const scroller = slot?.closest('.taro_page')
        if (scroller) scroller.scrollTop = scroller.scrollHeight
      }, selector)
      await page.waitForTimeout(400)
      const slot = page.locator(selector).first()
      slotText = (await slot.innerText()).trim()
      slotTop = await slot.evaluate((el) => Math.round(el.getBoundingClientRect().top))
      await slot.screenshot({ path: `${OUT}/${p.key}-${THEME}-390x844-slot.png` })
    }
    shellNodes = await page.locator('[data-node-id]').count()
    shellPresent = await page.locator('.feige-lowcode-shell').count()
    bodyText = (await page.locator('body').innerText()).slice(0, 300)
    ok = runtimeStatus === 200 && !bodyText.includes('For you')
    await page.screenshot({ path: `${OUT}/${p.key}-${THEME}-390x844.png`, fullPage: !isBottomSlot })
  } catch (e) {
    errors.push(`NAV ${String(e.message).slice(0, 200)}`)
  }
  results.push({ key: p.key, path: p.path, ok, runtimeStatus, shellPresent, shellNodes, slotText, slotTop, errors, text: bodyText })
  console.error(`[capture] done ${p.key} ok=${ok} runtime=${runtimeStatus}`)
  await page.close()
}
await browser.close()
console.log(JSON.stringify({ base: BASE, theme: THEME, results }, null, 2))
