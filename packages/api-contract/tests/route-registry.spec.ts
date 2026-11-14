/**
 * 低代码路由安全契约测试（工程手册 §6.3 / §6.4 恶意用例矩阵）。
 * 必须全部被拒并有明确错误码：未知 pageKey、未登记路由、白名单外外链、
 * 租户上下文参数、页面白名单外参数、开放重定向登录链、登录链成环。
 */
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import {
  findPageRoute,
  isAllowedExternalUrl,
  LOWCODE_PAGE_ROUTES,
  validateSchemaRoutes,
} from '../src/lowcode/route-registry'
import { instantiateTemplate } from '../src/lowcode/templates'
import type { LowcodePageSchemaV3 } from '../src/lowcode/page-schema-v3'

/** 从小程序 app.config.ts 现读"真实注册过的页面路径全集"（主包 pages + 各分包 root/页）。 */
function registeredMiniPages(): Set<string> {
  const path = join(dirname(fileURLToPath(import.meta.url)),
    '..', '..', '..', 'apps', 'mini-program', 'src', 'app.config.ts')
  const text = readFileSync(path, 'utf8')
  // 一律用绝对偏移：数组体与游标都在同一坐标轴上，否则会把主包数组读成分分包内容。
  const arrayAt = (from: number): { body: string; start: number; end: number } | null => {
    const open = text.indexOf('[', from)
    if (open < 0) return null
    let depth = 0
    for (let i = open; i < text.length; i++) {
      if (text[i] === '[') depth++
      else if (text[i] === ']') {
        depth--
        if (depth === 0) return { body: text.slice(open + 1, i), start: open + 1, end: i }
      }
    }
    return null
  }
  const quoted = (body: string) => [...body.matchAll(/'([^']+)'/g)].map((m) => m[1])
  const pages = new Set<string>()
  const main = arrayAt(text.indexOf('pages:'))
  if (main) for (const p of quoted(main.body)) pages.add(p)
  const subAnchor = text.indexOf('subPackages:')
  const sub = subAnchor < 0 ? null : arrayAt(subAnchor)
  if (sub) {
    let cursor = sub.start
    while (cursor < sub.end) {
      const rootMatch = /root:\s*'([^']+)'/.exec(text.slice(cursor, sub.end))
      if (!rootMatch) break
      const rootAbs = cursor + rootMatch.index
      const inner = arrayAt(text.indexOf('pages:', rootAbs))
      if (!inner || inner.end > sub.end) break
      for (const p of quoted(inner.body)) pages.add(`${rootMatch[1]}/${p}`)
      cursor = inner.end + 1
    }
  }
  return pages
}

function schemaWithActions(actions: unknown): LowcodePageSchemaV3 {
  return { actions } as unknown as LowcodePageSchemaV3
}

function codesOf(actions: unknown): string[] {
  return validateSchemaRoutes(schemaWithActions(actions)).map((i) => i.code)
}

describe('路由注册表', () => {
  it('登记路由覆盖低代码页与全部受控原生入口（2026-11-12 补登钱包提现/记录入口后共 62 条）', () => {
    expect(LOWCODE_PAGE_ROUTES.map((r) => r.pageKey)).toEqual([
      'home', 'activity-detail', 'product-detail', 'auth', 'campus', 'publish', 'chat', 'secondhand-order',
      'secondhand-list', 'forum-home', 'errand-publish', 'feed',
      'feed-lowcode', 'publish-lowcode', 'content-detail-lowcode', 'dm-list-lowcode', 'chat-lowcode',
      'search-lowcode', 'search-all-lowcode',
      'notifications-lowcode', 'settings-lowcode', 'favorites-lowcode', 'address-book-lowcode', 'topics-lowcode', 'topic-feed-lowcode',
      'profile', 'activity-list', 'article',
      'listing-publish',
      'wallet', 'wallet-withdraw', 'wallet-withdrawals', 'wallet-payments', 'address-book', 'favorites', 'membership', 'notifications', 'search', 'security', 'settings',
      'topics', 'topic-feed', 'content-detail', 'user-profile', 'user-profile-lowcode', 'errand-order', 'errand-publish-native', 'feedback',
      // 2026-11-11 整页低代码入口：钱包/邀请/反馈/帮助，与原生页 key 并存
      'wallet-lowcode', 'invite-lowcode', 'feedback-lowcode', 'help-lowcode', 'errand-order-lowcode',
      'secondhand-order-lowcode', 'rider-onboarding-lowcode',
      // 2026-11-10 壳页补齐：端侧模板 page-key= 用了这 7 个 key 却零登记，后台编辑器选不到 → 壳永远走默认插槽
      'publish-shell', 'chat-shell', 'content-detail-shell', 'dm-list-shell', 'user-profile-shell', 'search-shell',
      // 2026-11-10 P2 原生页顶部运营位壳
      'wallet-shell', 'invite-shell', 'feedback-shell', 'help-shell',
      'errand-order-shell', 'secondhand-order-shell', 'rider-onboarding-shell',
    ])
    expect(findPageRoute('activity-detail')?.allowedParams).toEqual(['activityId', 'from'])
    // 登录页消费 ?invite=（深链二维码/分享卡片）
    expect(findPageRoute('auth')?.allowedParams).toEqual(['invite'])
    // 原生发布页消费五个真实参数（楼中楼根、回复预填、类型预选）
    expect(findPageRoute('publish')?.allowedParams).toEqual(['threadRootId', 'replyTo', 'replyToHandle', 'replyToExcerpt', 'kind'])
    // 原生聊天页消费 ?id=（已有会话）/ ?targetUserId=（新建）/ 二手商品上下文
    expect(findPageRoute('chat')?.allowedParams).toEqual(['id', 'targetUserId', 'listingId', 'listingTitle'])
    expect(findPageRoute('home')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('activity-detail')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('product-detail')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('forum-home')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('errand-publish')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('feed')?.miniProgram).toBe('/v2/pages/feed/index')
    // 2026-10-24 补齐：二手闲置列表、个人中心、通用列表、图文内容 → 低代码宿主；
    // 原生发布页 listing-publish 登记为受控入口
    expect(findPageRoute('secondhand-list')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('secondhand-list')?.allowedParams).toEqual(['keyword', 'category', 'page'])
    expect(findPageRoute('profile')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('activity-list')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('article')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('listing-publish')?.miniProgram).toBe('/v2/pages-trade/listing-publish/index')
    // 编辑已有商品时页面读 ?listingId=；白名单为空会把编辑入口挡在门外
    expect(findPageRoute('listing-publish')?.allowedParams).toEqual(['listingId'])
    // 2026-10-24 极致打磨：模板可导航的全量受控原生入口（钱包/地址簿/收藏/会员/通知/搜索/安全/设置/话题/内容/用户主页/跑腿订单/反馈）
    expect(findPageRoute('wallet')?.miniProgram).toBe('/v2/pages-trade/wallet/index')
    expect(findPageRoute('wallet')?.requiresAuth).toBe(true)
    // 低代码钱包的提现/提现记录/支付记录直达原生子页，三条都必须登记且需要登录
    expect(findPageRoute('wallet-withdraw')?.miniProgram).toBe('/v2/pages-trade/wallet-withdraw/index')
    expect(findPageRoute('wallet-withdraw')?.requiresAuth).toBe(true)
    expect(findPageRoute('wallet-withdrawals')?.miniProgram).toBe('/v2/pages-trade/withdrawals/index')
    expect(findPageRoute('wallet-withdrawals')?.requiresAuth).toBe(true)
    expect(findPageRoute('wallet-payments')?.miniProgram).toBe('/v2/pages-trade/payments/index')
    expect(findPageRoute('wallet-payments')?.requiresAuth).toBe(true)
    expect(findPageRoute('address-book')?.miniProgram).toBe('/v2/pages-trade/address-book/index')
    expect(findPageRoute('favorites')?.miniProgram).toBe('/v2/pages-trade/favorites/index')
    expect(findPageRoute('membership')?.miniProgram).toBe('/v2/pages-trade/membership/index')
    expect(findPageRoute('notifications')?.miniProgram).toBe('/v2/pages-trade/notifications/index')
    expect(findPageRoute('search')?.miniProgram).toBe('/v2/pages-trade/search/index')
    expect(findPageRoute('security')?.miniProgram).toBe('/v2/pages-trade/security/index')
    expect(findPageRoute('settings')?.miniProgram).toBe('/v2/pages/settings/index')
    expect(findPageRoute('topics')?.miniProgram).toBe('/v2/pages/topics/index')
    expect(findPageRoute('topic-feed')?.miniProgram).toBe('/v2/pages/topic-feed/index')
    // 原生话题页读 ?id= 与 ?name=；旧白名单 topicId/page 页面从未消费
    expect(findPageRoute('topic-feed')?.allowedParams).toEqual(['id', 'name'])
    expect(findPageRoute('content-detail')?.miniProgram).toBe('/v2/pages/content-detail/index')
    // 原生详情页读 ?id=（不是 articleId）
    expect(findPageRoute('content-detail')?.allowedParams).toEqual(['id'])
    expect(findPageRoute('user-profile')?.miniProgram).toBe('/v2/pages/user-profile/index')
    // 原生主页只读 ?userId=；from 从未被消费
    expect(findPageRoute('user-profile')?.allowedParams).toEqual(['userId'])
    expect(findPageRoute('errand-order')?.miniProgram).toBe('/v2/pages-trade/errand-order/index')
    // 原生详情真的读 ?id=、角色切真的读 ?role=、tab 直达接单广场；旧白名单 orderNo 从未被消费
    expect(findPageRoute('errand-order')?.allowedParams).toEqual(['id', 'role', 'tab'])
    expect(findPageRoute('errand-publish-native')?.miniProgram).toBe('/v2/pages-trade/errand-publish/index')
    // 二手订单→跑腿代取：来源订单/商品 ID + 表单预填六键，均由页面 prefill(key) 真实消费
    expect(findPageRoute('errand-publish-native')?.allowedParams).toEqual([
      'sourceOrderId', 'listingId', 'pickupPoint', 'deliverToPoint',
      'itemType', 'itemDescription', 'itemValueYuanText', 'tipYuanText',
    ])
    expect(findPageRoute('feedback')?.miniProgram).toBe('/v2/pages/feedback/index')
    // 原生反馈页真的消费这两个预填参数；白名单为空会让“就这个问题提问”在动作执行器里被拦下
    expect(findPageRoute('feedback')?.allowedParams).toEqual(['category', 'body'])
    expect(findPageRoute('wallet-lowcode')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('invite-lowcode')?.requiresAuth).toBe(true)
    expect(findPageRoute('feedback-lowcode')?.h5).toBe('/feedback-lowcode')
    expect(findPageRoute('help-lowcode')?.h5).toBe('/help-lowcode')
    expect(findPageRoute('help-lowcode')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('errand-order-lowcode')?.h5).toBe('/errand-order-lowcode')
    expect(findPageRoute('errand-order-lowcode')?.allowedParams).toEqual(['pageKey', 'role'])
    // 二手详情：原生页 ?listingId=（商品）/ ?id=（订单兜底）/ ?tab=（列表轴）；mode 页面从未读取
    expect(findPageRoute('secondhand-order')?.allowedParams).toEqual(['listingId', 'id', 'tab'])
    expect(findPageRoute('secondhand-order-lowcode')?.h5).toBe('/secondhand-order-lowcode')
    expect(findPageRoute('secondhand-order-lowcode')?.allowedParams).toEqual(['pageKey', 'role', 'state'])
    // 壳页（2026-11-10）：key 必须能按 pageKey 解析，且指向真实宿主页；参数白名单跟着宿主页走
    expect(findPageRoute('publish-shell')?.miniProgram).toBe('/v2/pages/publish/index')
    expect(findPageRoute('publish-shell')?.requiresAuth).toBe(true)
    // 发布/聊天/内容详情/主页的壳参数必须与原生页真实读取一致（2026-11-11 校准）
    expect(findPageRoute('publish-shell')?.allowedParams).toEqual(['threadRootId', 'replyTo', 'replyToHandle', 'replyToExcerpt', 'kind'])
    expect(findPageRoute('chat-shell')?.allowedParams).toEqual(['id', 'targetUserId', 'listingId', 'listingTitle'])
    expect(findPageRoute('content-detail-shell')?.miniProgram).toBe('/v2/pages/content-detail/index')
    expect(findPageRoute('content-detail-shell')?.allowedParams).toEqual(['id'])
    expect(findPageRoute('dm-list-shell')?.miniProgram).toBe('/v2/pages/dm-list/index')
    expect(findPageRoute('user-profile-shell')?.allowedParams).toEqual(['userId'])
    expect(findPageRoute('search-shell')?.miniProgram).toBe('/v2/pages-trade/search/index')
    expect(findPageRoute('search-shell')?.allowedParams).toEqual(['scope'])
    // P2 壳页同样是导航目标：反馈/跑腿/二手的预填与直达参数不能被壳的空白名单挡掉
    expect(findPageRoute('feedback-shell')?.allowedParams).toEqual(['category', 'body'])
    expect(findPageRoute('errand-order-shell')?.allowedParams).toEqual(['id', 'role', 'tab'])
    expect(findPageRoute('secondhand-order-shell')?.allowedParams).toEqual(['listingId', 'id', 'tab'])
  })

  // 2026-10-10 主包瘦身把 7 个页面搬进 v2/pages-trade 分包，本注册表里的 campus 仍指旧路径：
  // 低代码页跳过去就是死路由，而 Java 侧发布预检同持旧值 ⇒ 放行死链、拒收正确路径。
  // 这条判据把"注册表指向的页面真实存在"变成会失败的断言。
  it('每条登记的 miniProgram 路由都指向 app.config.ts 里真实注册的页面', () => {
    const registered = registeredMiniPages()
    // 解析器空转防线：只断"每条都在集合里"时，一个读歪了的集合也能全绿，
    // 所以先钉住两侧都真的读到了成规模的面（主包 + 分包）。
    expect([...registered].filter((p) => p.startsWith('v2/pages/')).length, '主包页面数').toBeGreaterThanOrEqual(10)
    expect([...registered].filter((p) => p.startsWith('v2/pages-trade/')).length, 'pages-trade 分包页面数').toBeGreaterThanOrEqual(8)
    expect(registered.has('v2/pages-trade/campus/index')).toBe(true)
    for (const route of LOWCODE_PAGE_ROUTES) {
      const miniProgram = route.miniProgram ?? ''
      expect(miniProgram, `${route.pageKey} 没有登记 miniProgram 路径`).not.toBe('')
      expect(registered.has(miniProgram.replace(/^\//, '')),
        `${route.pageKey} 指向未注册页面 ${miniProgram}`).toBe(true)
    }
  })

  it('外链白名单：feige.com 及子域放行，其他一律拒绝', () => {
    expect(isAllowedExternalUrl('https://feige.com/help')).toBe(true)
    expect(isAllowedExternalUrl('https://docs.feige.com/guide')).toBe(true)
    expect(isAllowedExternalUrl('https://evil-feige.com')).toBe(false)
    expect(isAllowedExternalUrl('https://feige.com.evil.example.com')).toBe(false)
    expect(isAllowedExternalUrl('http://feige.com')).toBe(false)
    expect(isAllowedExternalUrl('javascript:alert(1)')).toBe(false)
  })
})

describe('恶意导航用例（§6.4）', () => {
  it('未知 pageKey 被拒', () => {
    expect(codesOf([
      { id: 'a1', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'secret-admin' } },
    ])).toContain('PAGE_KEY_NOT_REGISTERED')
  })

  it('未登记路由被拒（含协议形态路由——Schema 层拦截后此处双保险）', () => {
    expect(codesOf([
      { id: 'a2', actionType: 'navigate', config: { target: 'h5-route', route: '/evil-land' } },
      { id: 'a3', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/pay/bypass' } },
    ])).toEqual(['ROUTE_NOT_REGISTERED', 'ROUTE_NOT_REGISTERED'])
  })

  it('白名单外域名外链被拒', () => {
    expect(codesOf([
      { id: 'a4', actionType: 'navigate', config: { target: 'external-link', externalUrl: 'https://evil.example.com/x' } },
    ])).toContain('EXTERNAL_HOST_FORBIDDEN')
  })

  it('租户上下文参数被拒（越权切校防线）', () => {
    expect(codesOf([
      { id: 'a5', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { schoolId: { type: 'literal', value: '999' } } } },
    ])).toContain('NAV_PARAM_FORBIDDEN')
  })

  it('页面白名单外参数被拒', () => {
    expect(codesOf([
      { id: 'a6', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { callbackUrl: { type: 'literal', value: 'x' } } } },
    ])).toContain('NAV_PARAM_NOT_ALLOWED')
  })

  it('登录后继续链指向外链 = 开放重定向，被拒', () => {
    expect(codesOf([
      { id: 'g1', actionType: 'login-gate', config: { continueActionId: 'a7' } },
      { id: 'a7', actionType: 'navigate', config: { target: 'external-link', externalUrl: 'https://feige.com/ok' } },
    ])).toContain('LOGIN_CHAIN_OPEN_REDIRECT')
  })

  it('合法登录链（登录后去站内动作）放行', () => {
    expect(codesOf([
      { id: 'g2', actionType: 'login-gate', config: { continueActionId: 'a8' } },
      { id: 'a8', actionType: 'track-event', config: { eventKey: 'activity.signup.tap' } },
    ])).toEqual([])
  })

  it('登记路由 + 白名单参数的合法导航放行', () => {
    expect(codesOf([
      { id: 'a9', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { activityId: { type: 'literal', value: '0197aaaa' } } } },
      { id: 'a10', actionType: 'navigate', config: { target: 'h5-route', route: '/campus' } },
      { id: 'a11', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'campus', params: { activityId: { type: 'route', value: 'activityId' } } } },
    ])).toEqual([])
  })

  it('原生业务动作：item/route 参数按目标页白名单放行，未登记 key 与白名单外参数被拒', () => {
    expect(codesOf([
      { id: 'n1', actionType: 'native-business-action', config: { nativeActionKey: 'activity:signup:open', params: { activityId: { type: 'route', value: 'activityId' } } } },
      { id: 'n2', actionType: 'native-business-action', config: { nativeActionKey: 'trade:secondhand:order-create', params: { listingId: { type: 'item', value: 'id' } } } },
    ])).toEqual([])
    expect(codesOf([
      { id: 'n3', actionType: 'native-business-action', config: { nativeActionKey: 'activity:signup:hack' } },
    ])).toContain('NATIVE_ACTION_NOT_REGISTERED')
    expect(codesOf([
      { id: 'n4', actionType: 'native-business-action', config: { nativeActionKey: 'activity:signup:open', params: { schoolId: { type: 'literal', value: '42' } } } },
    ])).toContain('NAV_PARAM_FORBIDDEN')
    expect(codesOf([
      { id: 'n5', actionType: 'native-business-action', config: { nativeActionKey: 'activity:signup:open', params: { callback: { type: 'literal', value: 'x' } } } },
    ])).toContain('NAV_PARAM_NOT_ALLOWED')
  })

  it('form-submit：映射键必须在原生动作参数白名单内，未登记动作被拒', () => {
    expect(codesOf([
      { id: 'f1', actionType: 'form-submit', config: { nativeActionKey: 'trade:errand:order-create', fieldMapping: { pickupPoint: 'errandPickupPoint' } } },
    ])).toEqual([])
    expect(codesOf([
      { id: 'f2', actionType: 'form-submit', config: { nativeActionKey: 'trade:errand:order-create', fieldMapping: { callback: 'x' } } },
    ])).toContain('NAV_PARAM_NOT_ALLOWED')
    expect(codesOf([
      { id: 'f3', actionType: 'form-submit', config: { nativeActionKey: 'pay:hack', fieldMapping: { pickupPoint: 'x' } } },
    ])).toContain('NATIVE_ACTION_NOT_REGISTERED')
  })
})

describe('模板路由安全', () => {
  it('全部模板通过路由校验（站内跳转/登记路由/参数均在白名单内）', () => {
    for (const key of ['campus-home-v1', 'activity-detail-v1', 'product-detail-v1',
      'generic-list-v1', 'content-article-v1', 'profile-v1', 'forum-home-v1',
      'errand-publish-v1', 'secondhand-list-v1']) {
      expect(validateSchemaRoutes(instantiateTemplate(key)), key).toEqual([])
    }
  })
})
