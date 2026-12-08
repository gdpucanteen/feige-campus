/**
 * 低代码页面模板契约测试（工程手册 §5.2）。
 *
 * 钉住四件事：模板全部可发布校验、快照实例化隔离、模板结构含关键业务入口、
 * 未知模板显式报错。
 */
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import {
  instantiateTemplate,
  LOWCODE_SHELL_TEMPLATES,
  LOWCODE_TEMPLATES,
  LowcodeTemplateNotFoundError,
  shellTemplateCatalog,
  templateCatalog,
  validateLowcodeTemplates,
} from '../src/lowcode/templates'
import { LOWCODE_SCHEMA_LIMITS } from '../src/lowcode/page-schema-v3'

describe('低代码模板集', () => {
  it('三十模板齐备且 key 冻结（首页/活动/商品 + 列表/图文/个人中心 + 论坛/跑腿/二手 + 信息流/搜索/发布/帖子详情/私信/会话 + 通知/设置/收藏/地址/话题/话题流 + 钱包/邀请/反馈/帮助/跑腿订单/二手订单/骑手入驻 + 访客主页 + 全站搜索）', () => {
    expect(LOWCODE_TEMPLATES.map((t) => t.templateKey)).toEqual([
      'campus-home-v1', 'activity-detail-v1', 'product-detail-v1',
      'generic-list-v1', 'content-article-v1', 'profile-v1',
      'forum-home-v1', 'errand-publish-v1', 'secondhand-list-v1',
      'feed-v1', 'search-v1', 'search-all-v1', 'publish-v1', 'content-detail-v1', 'dm-list-v1', 'chat-v1',
      'notifications-v1', 'settings-v1', 'favorites-v1', 'address-book-v1', 'topics-v1', 'topic-feed-v1',
      'wallet-v1', 'invite-v1', 'feedback-v1', 'help-v1', 'rider-onboarding-v1', 'secondhand-order-v1', 'errand-order-v1',
      'user-profile-public-v1',
    ])
  })

  it('壳模板十三件齐备且 key/pageKey/shellFor 对齐原生页（不混进整页模板目录）', () => {
    expect(LOWCODE_SHELL_TEMPLATES.map((t) => t.templateKey)).toEqual([
      'content-detail-shell-v1', 'dm-list-shell-v1', 'chat-shell-v1',
      'search-shell-v1', 'user-profile-shell-v1',
      'wallet-shell-v1', 'invite-shell-v1', 'feedback-shell-v1', 'help-shell-v1',
      'errand-order-shell-v1', 'secondhand-order-shell-v1', 'rider-onboarding-shell-v1', 'rider-invites-shell-v1',
    ])
    for (const shell of LOWCODE_SHELL_TEMPLATES) {
      expect(shell.schema.pageKey).toBe(`${shell.shellFor}-shell`)
      expect(LOWCODE_TEMPLATES.some((t) => t.templateKey === shell.templateKey)).toBe(false)
      const report = validateLowcodeTemplates()
      expect(report[shell.templateKey]).toEqual([])
    }
    const catalog = shellTemplateCatalog()
    expect(catalog).toHaveLength(13)
    for (const entry of catalog) expect(entry.shellFor).toBe(entry.pageKey.replace('-shell', ''))
  })

  it('P2 八个壳模板的提示文案四语言都有真实译文（不是把 key 显示到界面上）', () => {
    const localeRoot = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'packages', 'i18n', 'src', 'locales')
    const locales = ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']
    const p2 = LOWCODE_SHELL_TEMPLATES.filter((t) => t.templateKey.includes('-shell-v1') &&
      ['wallet', 'invite', 'feedback', 'help', 'errand-order', 'secondhand-order', 'rider-onboarding', 'rider-invites']
        .includes(t.templateKey.replace('-shell-v1', '')))
    expect(p2).toHaveLength(8)
    for (const shell of p2) {
      const node = shell.schema.regions[0].nodes[0]
      const key = (node.props as Record<string, unknown>).textI18nKey
      expect(typeof key, shell.templateKey).toBe('string')
      for (const locale of locales) {
        const tree = JSON.parse(readFileSync(join(localeRoot, locale, 'mini.json'), 'utf8')).mini
        const value = (key as string).replace(/^mini\./, '').split('.')
          .reduce<unknown>((cursor, part) => (cursor as Record<string, unknown>)?.[part], tree)
        expect(typeof value, `${shell.templateKey} / ${locale}`).toBe('string')
        expect(value, `${shell.templateKey} / ${locale}`).not.toBe(key)
        expect((value as string).length, `${shell.templateKey} / ${locale}`).toBeGreaterThan(10)
      }
    }
  })

  it('骑手入驻模板只读三端点，材料/考试/改档案全部回原生页', () => {
    const template = LOWCODE_TEMPLATES.find((t) => t.templateKey === 'rider-onboarding-v1')!
    const schema = template.schema
    expect(schema.pageKey).toBe('rider-onboarding-lowcode')
    expect(schema.pageMeta.titleI18nKey).toBe('mini.lcTpl.riderOnboarding.title')
    expect(schema.pageMeta.route).toEqual({ h5: '/rider-onboarding-lowcode', miniProgram: '/v2/pages/lowcode/index' })

    const nodes = schema.regions.flatMap((r) => r.nodes)
    expect(nodes.map((n) => n.componentType)).toEqual(['page-header', 'rider-onboarding-card'])
    expect(nodes.find((n) => n.componentType === 'rider-onboarding-card')!.nodes).toBeUndefined()
    expect(nodes.find((n) => n.componentType === 'rider-onboarding-card')!.props).not.toHaveProperty('items')

    const bindings = schema.dataBindings ?? []
    expect(bindings.map((b) => b.targetNodeId)).toEqual(['rider-onboarding', 'rider-onboarding', 'rider-onboarding'])
    expect(bindings.map((b) => b.sourceId)).toEqual(['ds-rider-profile', 'ds-rider-eligibility', 'ds-rider-earnings'])
    expect(bindings[0].fieldMapping).toEqual([
      { from: 'state', to: 'props.state' },
      { from: 'online', to: 'props.online' },
      { from: 'serviceAreas', to: 'props.serviceAreas' },
      { from: 'completedCount', to: 'props.completedCount' },
      { from: 'updatedAt', to: 'props.updatedAt' },
    ])
    expect(bindings[1].fieldMapping.map((m) => m.from)).toEqual([
      'eligible', 'reasons', 'requiredDocuments', 'submittedDocuments', 'deniedReason', 'evaluatedAt',
    ])
    expect(bindings[2].fieldMapping.map((m) => m.from)).toEqual(['today', 'week', 'month'])

    const actions = schema.actions ?? []
    expect(actions.map((a) => a.actionType)).toEqual(['back', 'navigate'])
    expect(actions[1].config).toMatchObject({
      target: 'mini-program-route',
      route: '/v2/pages-trade/rider-onboarding/index',
    })
    // 写动作一律不复制：材料上传/培训考试/条款勾选/档案编辑全部在原生页。
    expect(actions.filter((a) => a.actionType === 'native-business-action')).toHaveLength(0)
  })

  it('二手订单模板只读列表接真实端点，role 走同页路由参数，交易动作只回原生详情', () => {
    const template = LOWCODE_TEMPLATES.find((t) => t.templateKey === 'secondhand-order-v1')!
    const schema = template.schema
    expect(schema.pageKey).toBe('secondhand-order-lowcode')
    expect(schema.pageMeta.titleI18nKey).toBe('mini.lcTpl.secondhandOrder.title')
    expect(schema.pageMeta.route).toEqual({ h5: '/secondhand-order-lowcode', miniProgram: '/v2/pages/lowcode/index' })

    const bindings = schema.dataBindings ?? []
    expect(bindings).toEqual([
      { sourceId: 'ds-secondhand-orders', targetNodeId: 'secondhand-orders', fieldMapping: [{ from: 'items', to: 'props.items' }] },
    ])

    const actions = schema.actions ?? []
    const roleActions = actions.filter((a) => a.id === 'switch-buyer' || a.id === 'switch-seller')
    expect(roleActions.map((a) => (a.config as { pageKey?: string }).pageKey)).toEqual([
      'secondhand-order-lowcode', 'secondhand-order-lowcode',
    ])
    expect(roleActions.map((a) => (a.config as unknown as { params: { role: { value: string } } }).params.role.value)).toEqual(['BUYER', 'SELLER'])

    // 原生页已有的“发现 / 我的在售”入口不能因整页接管丢失，低代码补两个直达按钮
    expect(actions.find((a) => a.id === 'open-native-discover')?.config).toMatchObject({
      target: 'mini-program-route', route: '/v2/pages-trade/secondhand-order/index',
      params: { tab: { type: 'literal', value: 'DISCOVER' } },
    })
    expect(actions.find((a) => a.id === 'open-native-mine')?.config).toMatchObject({
      target: 'mini-program-route', route: '/v2/pages-trade/secondhand-order/index',
      params: { tab: { type: 'literal', value: 'MINE' } },
    })

    const open = actions.find((a) => a.id === 'open-order-native')!
    expect(open.actionType).toBe('navigate')
    expect(open.config).toMatchObject({
      target: 'mini-program-route',
      route: '/v2/pages-trade/secondhand-order/index',
      params: { id: { type: 'item', value: 'id' } },
    })

    // 写动作一律不复制：模板里没有任何 native-business-action 指向二手交易端点
    expect(actions.filter((a) => a.actionType === 'native-business-action')).toHaveLength(0)

    const nodes = schema.regions.flatMap((r) => r.nodes)
    expect(nodes.map((n) => n.componentType)).toEqual(['page-header', 'row', 'row', 'secondhand-order-card', 'load-more'])
    expect(nodes.find((n) => n.componentType === 'secondhand-order-card')!.nodes).toBeUndefined()
  })

  it('30 套整页模板的页面标题都有四语言译文（pageMeta.titleI18nKey 不再是单语字面值）', () => {
    const localeRoot = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'packages', 'i18n', 'src', 'locales')
    const locales = ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']
    const trees = Object.fromEntries(locales.map((locale) => [locale,
      JSON.parse(readFileSync(join(localeRoot, locale, 'mini.json'), 'utf8')).mini]))
    const keys = LOWCODE_TEMPLATES.map((template) => template.schema.pageMeta.titleI18nKey)
    expect(keys).toHaveLength(30)
    expect(new Set(keys).size).toBe(30)
    for (const template of LOWCODE_TEMPLATES) {
      const key = template.schema.pageMeta.titleI18nKey
      expect(typeof key, template.templateKey).toBe('string')
      expect(key, template.templateKey).toMatch(/^mini\.lcTpl\.[a-zA-Z]+\.title$/)
      for (const locale of locales) {
        const value = (key as string).replace(/^mini\./, '').split('.')
          .reduce<unknown>((cursor, part) => (cursor as Record<string, unknown>)?.[part], trees[locale])
        expect(typeof value, `${template.templateKey} / ${locale}`).toBe('string')
        expect(value, `${template.templateKey} / ${locale}`).not.toBe(key)
        expect((value as string).length, `${template.templateKey} / ${locale}`).toBeGreaterThan(1)
      }
    }
  })

  it('13 套壳模板的页面标题也有四语言译文（预览页头不再只显示中文）', () => {
    const localeRoot = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'packages', 'i18n', 'src', 'locales')
    const locales = ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']
    const trees = Object.fromEntries(locales.map((locale) => [locale,
      JSON.parse(readFileSync(join(localeRoot, locale, 'mini.json'), 'utf8')).mini]))
    const keys = LOWCODE_SHELL_TEMPLATES.map((template) => template.schema.pageMeta.titleI18nKey)
    expect(keys).toHaveLength(13)
    expect(new Set(keys).size).toBe(13)
    for (const template of LOWCODE_SHELL_TEMPLATES) {
      const key = template.schema.pageMeta.titleI18nKey
      expect(typeof key, template.templateKey).toBe('string')
      expect(key, template.templateKey).toMatch(/^mini\.lcTpl\.[a-zA-Z]+\.title$/)
      for (const locale of locales) {
        const value = (key as string).replace(/^mini\./, '').split('.')
          .reduce<unknown>((cursor, part) => (cursor as Record<string, unknown>)?.[part], trees[locale])
        expect(typeof value, `${template.templateKey} / ${locale}`).toBe('string')
        expect(value, `${template.templateKey} / ${locale}`).not.toBe(key)
        expect((value as string).length, `${template.templateKey} / ${locale}`).toBeGreaterThan(1)
      }
    }
  })

  it('30 套整页模板的可见文案都有四语言译文（按钮/空态/选项卡/设置说明）', () => {
    const localeRoot = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'packages', 'i18n', 'src', 'locales')
    const locales = ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']
    const trees = Object.fromEntries(locales.map((locale) => [locale,
      JSON.parse(readFileSync(join(localeRoot, locale, 'mini.json'), 'utf8')).mini]))
    const textProps = new Set([
      'content', 'label', 'text', 'title', 'emptyText', 'exhaustedText', 'description',
      'placeholder', 'headerTitle', 'rightText', 'prefixText', 'hint', 'name',
      'followStatus', 'alt', 'unit',
    ])
    const notCopy = /^(?:\d+|202\d-|Lv\.|时间：)/
    const seenKeys = new Set<string>()
    const problems: string[] = []

    const walkProps = (componentType: string, templateKey: string, value: Record<string, unknown>, path: string): void => {
      for (const [prop, raw] of Object.entries(value)) {
        if (prop.endsWith('I18nKey')) continue
        // post-card.content 是模板内的示例帖子数据，接真实内容源后会被服务端数据覆盖，故不锁成译文键。
        if (componentType === 'post-card' && prop === 'content') continue
        if (typeof raw === 'string' && textProps.has(prop) && raw.length > 0 && !notCopy.test(raw)) {
          const i18nKey = value[`${prop}I18nKey`]
          if (typeof i18nKey !== 'string' || i18nKey.length === 0) {
            problems.push(`${templateKey} ${path}.${prop} 缺少 ${prop}I18nKey（字面值：${raw}）`)
            continue
          }
          if (!/^mini\.lcTxt\.[a-zA-Z0-9_-]+$/.test(i18nKey)) {
            problems.push(`${templateKey} ${path}.${prop} 语言键形态非法：${i18nKey}`)
            continue
          }
          seenKeys.add(i18nKey)
          for (const locale of locales) {
            const translated: unknown = i18nKey.replace(/^mini\./, '').split('.')
              .reduce<unknown>((cursor, part) => (cursor as Record<string, unknown>)?.[part], trees[locale])
            if (typeof translated !== 'string' || translated.length < 1 || translated === i18nKey) {
              problems.push(`${templateKey} ${path}.${prop} / ${locale} 缺译文：${i18nKey}`)
            }
          }
        }
        if (Array.isArray(raw)) {
          for (const item of raw) {
            if (item && typeof item === 'object' && !Array.isArray(item)) {
              walkProps(componentType, templateKey, item as Record<string, unknown>, `${path}.${prop}[]`)
            }
          }
        }
      }
    }

    const walkNodes = (templateKey: string, nodes: readonly unknown[], path: string): void => {
      for (const raw of nodes) {
        if (!raw || typeof raw !== 'object') continue
        const node = raw as Record<string, unknown>
        if (node.props && typeof node.props === 'object') {
          walkProps(String(node.componentType), templateKey, node.props as Record<string, unknown>, `${path}.${String(node.id)}`)
        }
        if (Array.isArray(node.nodes)) walkNodes(templateKey, node.nodes, `${path}.${String(node.id)}`)
      }
    }

    for (const template of LOWCODE_TEMPLATES) {
      for (const region of template.schema.regions) walkNodes(template.templateKey, region.nodes, region.id)
    }
    expect(problems, problems.join('\n')).toEqual([])
    expect(seenKeys.size).toBeGreaterThan(160)
  })

  it('模板节点上限与字节上限都不低于契约上限，运营从模板新建后能真正扩到 1000 节点', () => {
    for (const template of LOWCODE_TEMPLATES) {
      expect(
        template.schema.compatibility.maxNodes,
        `${template.templateKey} 的 maxNodes 低于契约上限，页面会在编辑中途被拦`,
      ).toBe(LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL)
      expect(
        template.schema.compatibility.maxSchemaBytes,
        `${template.templateKey} 的 maxSchemaBytes 低于契约上限，1000 节点带样式会在发布层被拦`,
      ).toBe(LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES)
    }
  })

  it('templateCatalog 与 LOWCODE_TEMPLATES 一一对应且字段完整', () => {
    const catalog = templateCatalog()
    expect(catalog).toHaveLength(LOWCODE_TEMPLATES.length)
    for (const entry of catalog) {
      expect(entry.templateKey).toBeTruthy()
      expect(entry.displayName).toBeTruthy()
      expect(entry.pageKey).toBeTruthy()
      expect(entry.target.length).toBeGreaterThan(0)
    }
    // 新增三类高频原型均进入目录，编辑器"新建页面"总览可用
    expect(catalog.map((c) => c.templateKey)).toEqual(
      expect.arrayContaining(['generic-list-v1', 'content-article-v1', 'profile-v1']),
    )
  })

  it('每个模板通过 Page Schema v3 校验与注册表交叉校验（零阻断）', () => {
    const report = validateLowcodeTemplates()
    for (const [key, issues] of Object.entries(report)) {
      expect(issues, `${key} 应无校验问题`).toEqual([])
    }
  })

  it('campus-home-v1 含 Banner/快捷入口/列表/绑定', () => {
    const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'campus-home-v1')!
    const types = t.schema.regions.flatMap((r) => r.nodes.map((n) => n.componentType))
    expect(types).toContain('swiper-banner')
    expect(types).toContain('button')
    expect(types).toContain('data-list')
    expect(t.schema.dataBindings?.length).toBeGreaterThan(0)
    expect(t.schema.pageMeta.templateKey).toBe('campus-home-v1')
    // #16：校园入口走 internal-page（pageKey=campus，登记表按端解析），不再用 h5 短路径 h5-route。
    const goCampus = t.schema.actions?.find((a) => a.id === 'go-campus')
    expect(goCampus?.config).toMatchObject({ target: 'internal-page', pageKey: 'campus' })
    expect((goCampus?.config as Record<string, unknown> | undefined)?.route).toBeUndefined()
  })

  it('settings-v1 是整页六区域模板，四个设置语义区块与保存写回全部在模板内', () => {
    const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'settings-v1')!
    expect(t.schema.pageKey).toBe('settings-lowcode')
    expect(t.schema.regions.map((r) => r.id)).toEqual([
      'settings-header-region',
      'settings-notification-region',
      'settings-privacy-region',
      'settings-appearance-region',
      'settings-consent-region',
      'settings-account-region',
    ])
    const types = t.schema.regions.flatMap((r) => r.nodes.map((n) => n.componentType))
    expect(types).toEqual(expect.arrayContaining([
      'page-header',
      'settings-notification',
      'radio-group',
      'switch-row',
      'form-button',
      'notice-bar',
      'settings-appearance',
      'settings-consent',
      'settings-account',
    ]))
    // 原生 11 块的可编辑面：5 个展示开关全部是模板节点，不留在原生页
    const switchFields = t.schema.regions
      .flatMap((r) => r.nodes)
      .filter((n) => n.componentType === 'switch-row')
      .map((n) => n.props?.fieldKey)
    expect(switchFields).toEqual(['showFollowingList', 'showFavoritesList', 'showWalletEntry', 'allowSearchIndexing', 'showCampusBadge'])
    expect(t.schema.dataBindings?.length).toBe(6)
    expect(t.schema.actions?.map((a) => a.id)).toEqual(expect.arrayContaining(['save-privacy-settings']))
  })


  it('activity-detail-v1 含倒计时/报名入口/登录后继续链路，报名走原生活动页', () => {
    const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'activity-detail-v1')!
    const types = t.schema.regions.flatMap((r) => r.nodes.map((n) => n.componentType))
    expect(types).toContain('activity-countdown')
    expect(types).toContain('signup-entry')
    expect(types).toContain('login-gate')
    const loginAction = t.schema.actions?.find((a) => a.id === 'login-continue')
    expect(loginAction?.actionType).toBe('login-gate')
    expect(loginAction?.config.continueActionId).toBe('signup-activity')
    const signup = t.schema.actions?.find((a) => a.id === 'signup-activity')
    expect(signup?.actionType).toBe('native-business-action')
    expect((signup?.config as Record<string, unknown>)?.nativeActionKey).toBe('activity:signup:open')
    expect((signup?.config as Record<string, unknown>)?.params).toEqual({ activityId: { type: 'route', value: 'activityId' } })
    // 「立即报名」点击落在这个真实动作上，而不是只埋点
    const entry = t.schema.regions.flatMap((r) => r.nodes)
      .find((n) => n.componentType === 'signup-entry')
    expect((entry?.events as readonly { event: string; actionId: string }[])[0]).toEqual({ event: 'tap', actionId: 'signup-activity' })
  })

  it('product-detail-v1 含原生购买入口，且价格/库存不进 Schema', () => {
    const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'product-detail-v1')!
    const types = t.schema.regions.flatMap((r) => r.nodes.map((n) => n.componentType))
    expect(types).toContain('product-purchase-entry')
    expect(types).toContain('product-gallery')
    const purchase = t.schema.regions
      .flatMap((r) => r.nodes)
      .find((n) => n.componentType === 'product-purchase-entry')
    expect((purchase?.props as Record<string, unknown> | undefined)?.purchaseActionKey).toBe('trade:secondhand:order-create')
    // 红线：模板里不允许出现支付/库存/订单状态等任意编排字段
    const serialized = JSON.stringify(t.schema)
    expect(serialized).not.toContain('paySign')
    expect(serialized).not.toContain('stock')
  })

  it('P1 五套页面模板绑定真实数据源，写操作交回原生页（通知/收藏/地址簿）', () => {
    const expected = [
      ['notifications-v1', 'ds-notifications', '/v2/pages-trade/notifications/index'],
      ['favorites-v1', 'ds-favorite-folders', '/v2/pages-trade/favorites/index'],
      ['address-book-v1', 'ds-address-book', '/v2/pages-trade/address-book/index'],
      ['topics-v1', 'ds-topics', null],
      ['topic-feed-v1', 'ds-topic-feed', null],
    ] as const
    for (const [templateKey, sourceId, nativeRoute] of expected) {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === templateKey)!
      expect(t.schema.dataBindings?.[0]?.sourceId).toBe(sourceId)
      const types = t.schema.regions.flatMap((r) => r.nodes.map((n) => n.componentType))
      expect(types).toContain('page-header')
      expect(types).toContain('data-list')
      // 空态由 data-list 自己的 emptyText 表达，不再额外叠一个 empty-state（否则会双空态）
      const targetId = String(t.schema.dataBindings?.[0]?.targetNodeId)
      const listNode = (t.schema.regions.flatMap((r) => r.nodes) as readonly { id: string; props?: Record<string, unknown> }[]).find((n) => n.id === targetId)
      expect(String(listNode?.props?.emptyText ?? '')).not.toBe('')
      expect(types).not.toContain('empty-state')
      if (nativeRoute) {
        const handoff = t.schema.actions?.find((a) => (a.config as Record<string, unknown>).target === 'mini-program-route')
        expect((handoff?.config as Record<string, unknown>).route).toBe(nativeRoute)
      }
    }
  })

  it('话题模板把 route 参数传进下一层：topicId → topic-feed-lowcode → 内容详情', () => {
    const topics = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'topics-v1')!
    const goFeed = topics.schema.actions?.find((a) => a.id === 'go-topic-feed')
    if (!goFeed) throw new Error('topics-v1 缺 go-topic-feed 动作')
    expect((goFeed.config as Record<string, unknown>).pageKey).toBe('topic-feed-lowcode')
    expect((((goFeed.config as Record<string, unknown>).params as Record<string, unknown>).topicId)).toEqual({ type: 'item', value: 'id' })

    const feed = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'topic-feed-v1')!
    const goDetail = feed.schema.actions?.find((a) => a.id === 'go-content-detail')
    if (!goDetail) throw new Error('topic-feed-v1 缺 go-content-detail 动作')
    expect((goDetail.config as Record<string, unknown>).pageKey).toBe('content-detail-lowcode')
    expect((((goDetail.config as Record<string, unknown>).params as Record<string, unknown>).id)).toEqual({ type: 'item', value: 'id' })
  })

  describe('instantiateTemplate', () => {
    it('深拷贝隔离：改实例不影响模板', () => {
      const before = JSON.stringify(LOWCODE_TEMPLATES[0].schema)
      const page = instantiateTemplate('campus-home-v1')
      ;(page.regions[0].nodes[0].props as Record<string, unknown>).content = '被我改掉了'
      page.regions.splice(1, 1)
      expect(JSON.stringify(LOWCODE_TEMPLATES[0].schema)).toBe(before)
    })

    it('overrides 改写 pageKey/标题/路由，templateKey 保留', () => {
      const page = instantiateTemplate('activity-detail-v1', {
        pageKey: 'welcome-party',
        title: '迎新晚会',
        routeH5: '/activity/welcome-party',
        routeMiniProgram: '/v2/pages/activity-detail/index',
      })
      expect(page.pageKey).toBe('welcome-party')
      expect(page.pageMeta.title).toBe('迎新晚会')
      expect(page.pageMeta.route?.h5).toBe('/activity/welcome-party')
      expect(page.pageMeta.templateKey).toBe('activity-detail-v1')
    })

    it('实例化结果自身可过全部校验', () => {
      const page = instantiateTemplate('product-detail-v1', { pageKey: 'my-shop-item' })
      const report = validateLowcodeTemplates()
      void page
      expect(report['product-detail-v1']).toEqual([])
    })

    it('未知模板显式抛错', () => {
      expect(() => instantiateTemplate('nope-v1')).toThrow(LowcodeTemplateNotFoundError)
    })
  })

  describe('阶段五新增页面原型', () => {
    it('generic-list-v1：列表绑定活动数据源、点击跳活动详情', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'generic-list-v1')!
      const types = t.schema.regions.flatMap((r) => r.nodes.map((n) => n.componentType))
      expect(types).toContain('data-list')
      expect(types).toContain('tabs')
      expect(types).toContain('load-more')
      expect(types).not.toContain('empty-state')
      const listNode = (t.schema.regions.flatMap((r) => r.nodes) as readonly { id: string; props?: Record<string, unknown> }[]).find((n) => n.id === 'list-items')
      expect(String(listNode?.props?.emptyText ?? '')).not.toBe('')
      expect(t.schema.dataBindings?.some((b) => b.sourceId === 'ds-activity-list')).toBe(true)
      const goDetail = t.schema.actions?.find((a) => a.id === 'go-detail')
      expect(goDetail?.actionType).toBe('navigate')
      expect((goDetail?.config as Record<string, unknown>)?.pageKey).toBe('activity-detail')
      expect((goDetail?.config as Record<string, unknown>)?.params).toEqual({ activityId: { type: 'item', value: 'id' } })
    })

    it('content-article-v1：正文富文本 + 推荐列表 + 返回首页/分享', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'content-article-v1')!
      const types = t.schema.regions.flatMap((r) => r.nodes.map((n) => n.componentType))
      expect(types).toContain('rich-text')
      expect(types).toContain('image')
      expect(types).toContain('data-list')
      const goHome = t.schema.actions?.find((a) => a.id === 'go-home')
      expect((goHome?.config as Record<string, unknown>)?.pageKey).toBe('home')
      expect(t.schema.actions?.some((a) => a.actionType === 'share')).toBe(true)
    })

    it('profile-v1：头像/昵称 + 统计卡片 + 八宫格业务入口（订单/收藏/钱包/地址簿/会员/发布/通知/设置）', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'profile-v1')!
      const collect = (nodes: readonly { componentType: string; nodes?: readonly unknown[] }[]): string[] =>
        nodes.flatMap((n) => [n.componentType, ...(n.nodes ? collect(n.nodes as never) : [])])
      const types = collect(t.schema.regions.flatMap((r) => r.nodes))
      expect(types).toContain('image')
      expect(types).toContain('badge')
      expect(types).toContain('card')
      const menuActions = t.schema.actions?.filter((a) => a.id.startsWith('go-')) ?? []
      expect(menuActions).toHaveLength(8)
      const pageKeys = menuActions.map((a) => (a.config as Record<string, unknown>).pageKey)
      expect(pageKeys).toEqual(expect.arrayContaining(['secondhand-order', 'favorites', 'wallet', 'address-book', 'membership', 'publish', 'notifications', 'settings']))
    })
  })

  describe('2026-10-24 新增页面原型（论坛首页 / 跑腿下单 / 二手闲置列表）', () => {
    it('forum-home-v1：话题标签 + 发帖/广场入口 + 帖子卡片流', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'forum-home-v1')!
      const collect = (nodes: readonly { componentType: string; nodes?: readonly unknown[] }[]): string[] =>
        nodes.flatMap((n) => [n.componentType, ...(n.nodes ? collect(n.nodes as never) : [])])
      const types = collect(t.schema.regions.flatMap((r) => r.nodes))
      expect(types).toContain('topic-chip')
      expect(types).toContain('post-card')
      expect(types).toContain('button')
      const goPublish = t.schema.actions?.find((a) => a.id === 'go-publish')
      expect((goPublish?.config as Record<string, unknown>)?.nativeActionKey).toBe('content:post:create')
      const goFeed = t.schema.actions?.find((a) => a.id === 'go-feed')
      expect((goFeed?.config as Record<string, unknown>)?.pageKey).toBe('feed')
    })

    it('errand-publish-v1：保留地址/费用预填，未接本校报价时不承诺固定起价，交给原生页报价确认', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'errand-publish-v1')!
      const collect = (nodes: readonly { componentType: string; nodes?: readonly unknown[] }[]): string[] =>
        nodes.flatMap((n) => [n.componentType, ...(n.nodes ? collect(n.nodes as never) : [])])
      const types = collect(t.schema.regions.flatMap((r) => r.nodes))
      expect(types.filter((x) => x === 'address-picker')).toHaveLength(2)
      expect(types).toContain('form-input')
      expect(types).not.toContain('price-tag')
      expect(t.description).not.toContain('价格标签')
      expect(types).toContain('form-button')
      const goErrand = t.schema.actions?.find((a) => a.id === 'go-errand-form')
      expect((goErrand?.config as Record<string, unknown>)?.nativeActionKey).toBe('trade:errand:order-create')
      expect((goErrand?.config as Record<string, unknown>)?.fieldMapping).toEqual({
        pickupPoint: 'errandPickupPoint', deliverToPoint: 'errandDeliverToPoint',
        itemDescription: 'errandItemDescription', tipYuanText: 'errandTipYuan',
      })
    })

    it('secondhand-list-v1：闲置卡片流绑定真实数据源 + 分类选项卡 + 发布入口 + 详情跳转', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'secondhand-list-v1')!
      const collect = (nodes: readonly { componentType: string; nodes?: readonly unknown[] }[]): string[] =>
        nodes.flatMap((n) => [n.componentType, ...(n.nodes ? collect(n.nodes as never) : [])])
      const types = collect(t.schema.regions.flatMap((r) => r.nodes))
      expect(types).toContain('data-list')
      expect(types).toContain('tabs')
      expect(types).toContain('button')
      expect(types).not.toContain('empty-state')
      expect(t.schema.pageMeta.templateKey).toBe('secondhand-list-v1')
      expect(t.schema.pageMeta.route?.h5).toBe('/secondhand')
      const binding = t.schema.dataBindings?.find((b) => b.sourceId === 'ds-product-list')
      expect(binding?.targetNodeId).toBe('sh-items')
      const goDetail = t.schema.actions?.find((a) => a.id === 'go-detail')
      expect((goDetail?.config as Record<string, unknown>)?.pageKey).toBe('product-detail')
      // 列表行的真实商品 ID 从行数据取，模板里不再有示例占位 ID
      expect((goDetail?.config as Record<string, unknown>)?.params).toEqual({ listingId: { type: 'item', value: 'id' } })
      expect(JSON.stringify(t.schema)).not.toContain('0197aaaa')
      const goPublish = t.schema.actions?.find((a) => a.id === 'go-publish-listing')
      expect((goPublish?.config as Record<string, unknown>)?.pageKey).toBe('listing-publish')
      // 二手卡片价格/成色/标题样式全部可配（编辑器 props 通道）
      const listNode = (t.schema.regions.flatMap((r) => r.nodes) as readonly { id: string; props?: Record<string, unknown> }[]).find((n) => n.id === 'sh-items')
      expect(listNode?.props?.priceColor).toBe('token:danger')
      expect(listNode?.props?.priceSize).toBe(34)
      expect(listNode?.props?.statusColor).toBe('token:success')
      expect(listNode?.props?.cardRadius).toBe(16)
      expect(String(listNode?.props?.emptyText ?? '')).not.toBe('')
    })
  })

  describe('2026-11-09 高频内容与私信页（信息流 / 发布 / 帖子详情 / 私信 / 会话）', () => {
    it('feed-v1：绑定真实内容流，点击行跳帖子详情，发布走原生发布器', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'feed-v1')!
      const binding = t.schema.dataBindings?.find((b) => b.sourceId === 'ds-content-feed')
      expect(binding?.targetNodeId).toBe('feed-list')
      expect(binding?.fieldMapping).toEqual([{ from: 'items', to: 'props.items' }])
      const goContent = t.schema.actions?.find((a) => a.id === 'go-content')
      expect((goContent?.config as Record<string, unknown>)?.pageKey).toBe('content-detail-lowcode')
      expect((goContent?.config as Record<string, unknown>)?.params).toEqual({ id: { type: 'item', value: 'id' } })
      const publish = t.schema.actions?.find((a) => a.id === 'native-publish')
      expect((publish?.config as Record<string, unknown>)?.nativeActionKey).toBe('content:post:create')
      expect(t.schema.pageMeta.route?.h5).toBe('/feed-lowcode')
    })

    it('search-v1：输入框字段 q 驱动搜索数据源，结果行跳帖子详情', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'search-v1')!
      const input = (t.schema.regions.flatMap((r) => r.nodes) as readonly { id: string; componentType: string; props?: Record<string, unknown> }[])
        .find((n) => n.id === 'search-input')
      expect(input?.componentType).toBe('form-input')
      expect(input?.props?.fieldKey).toBe('q')
      const binding = t.schema.dataBindings?.find((b) => b.sourceId === 'ds-search-contents')
      expect(binding?.targetNodeId).toBe('search-items')
      expect(binding?.fieldMapping).toEqual([{ from: 'items', to: 'props.items' }])
      const listNode = (t.schema.regions.flatMap((r) => r.nodes) as readonly { id: string; props?: Record<string, unknown> }[]).find((n) => n.id === 'search-items')
      expect(listNode?.props?.emptyText).toBe('输入关键词开始搜索')
      const goContent = t.schema.actions?.find((a) => a.id === 'go-content')
      expect((goContent?.config as Record<string, unknown>)?.pageKey).toBe('content-detail-lowcode')
      expect((goContent?.config as Record<string, unknown>)?.params).toEqual({ id: { type: 'item', value: 'id' } })
      expect(t.schema.pageMeta.route?.h5).toBe('/search-lowcode')
    })

    it('content-detail-v1：标题/正文/评论三段真实绑定，正文与评论均可配样式', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'content-detail-v1')!
      const bindings = t.schema.dataBindings ?? []
      expect(bindings.find((b) => b.targetNodeId === 'content-title')?.sourceId).toBe('ds-content-detail')
      expect(bindings.find((b) => b.targetNodeId === 'content-body')?.sourceId).toBe('ds-content-detail')
      expect(bindings.find((b) => b.targetNodeId === 'content-comments')?.sourceId).toBe('ds-content-comments')
      const bodyNode = (t.schema.regions.flatMap((r) => r.nodes) as readonly { id: string; props?: Record<string, unknown> }[]).find((n) => n.id === 'content-body')
      expect(bodyNode?.props?.fontSize).toBe(28)
      expect(bodyNode?.props?.lineHeight).toBe(1.6)
    })

    it('dm-list-v1 / chat-v1：会话列表与消息记录绑定真实数据源，回复交回原生聊天页', () => {
      const dm = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'dm-list-v1')!
      const dmBinding = dm.schema.dataBindings?.find((b) => b.sourceId === 'ds-dm-conversations')
      expect(dmBinding?.targetNodeId).toBe('dm-list')
      const goChat = dm.schema.actions?.find((a) => a.id === 'go-chat')
      expect((goChat?.config as Record<string, unknown>)?.params).toEqual({
        conversationId: { type: 'item', value: 'id' },
        targetUserId: { type: 'item', value: 'peerUserId' },
      })
      expect((dm.schema.actions?.find((a) => a.id === 'native-dm-new')?.config as Record<string, unknown>)?.nativeActionKey).toBe('social:dm:new')

      const chat = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'chat-v1')!
      expect(chat.schema.dataBindings?.find((b) => b.targetNodeId === 'chat-messages')?.sourceId).toBe('ds-dm-messages')
      const reply = chat.schema.actions?.find((a) => a.id === 'native-reply')
      expect((reply?.config as Record<string, unknown>)?.nativeActionKey).toBe('social:dm:open')
      expect((reply?.config as Record<string, unknown>)?.params).toEqual({ targetUserId: { type: 'route', value: 'targetUserId' } })
    })

    it('publish-v1：只做发布入口，真实发布仍走原生发布器', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'publish-v1')!
      expect(t.schema.dataBindings).toEqual([])
      const publish = t.schema.actions?.find((a) => a.id === 'native-publish')
      expect((publish?.config as Record<string, unknown>)?.nativeActionKey).toBe('content:post:create')
      expect(t.schema.pageMeta.route?.h5).toBe('/publish-lowcode')
    })
    it('user-profile-public-v1：公开资料卡 + 帖子/闲置两段独立翻页，缺资料时用字母头像而不是伪造图片', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'user-profile-public-v1')!
      const nodes = t.schema.regions.flatMap((r) => r.nodes) as readonly { id: string; componentType: string; props?: Record<string, unknown> }[]
      const card = nodes.find((n) => n.id === 'user-profile-card')
      expect(card?.componentType).toBe('user-card')
      expect(card?.props?.avatar).toBeUndefined()
      expect(t.schema.dataBindings?.find((b) => b.targetNodeId === 'user-profile-card')?.fieldMapping).toEqual([
        { from: 'handle', to: 'props.name' },
        { from: 'verified', to: 'props.isVerified' },
        { from: 'disabled', to: 'props.disabled' },
      ])
      expect(t.schema.dataBindings?.find((b) => b.targetNodeId === 'user-profile-contents')?.sourceId).toBe('ds-user-contents')
      expect(t.schema.dataBindings?.find((b) => b.targetNodeId === 'user-profile-listings')?.sourceId).toBe('ds-user-listings')
      expect(nodes.find((n) => n.id === 'user-profile-contents-more')?.props?.sourceId).toBe('ds-user-contents')
      expect(nodes.find((n) => n.id === 'user-profile-listings-more')?.props?.sourceId).toBe('ds-user-listings')
      expect(t.schema.pageMeta.route?.h5).toBe('/user-profile-lowcode')
    })

    it('search-all-v1：一个输入框、三段独立数据源与翻页，用户/商品域按各自契约参数名取数', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'search-all-v1')!
      const nodes = t.schema.regions.flatMap((r) => r.nodes) as readonly { id: string; componentType: string; props?: Record<string, unknown> }[]
      const input = nodes.find((n) => n.id === 'search-all-input')
      expect(input?.componentType).toBe('form-input')
      expect(input?.props?.fieldKey).toBe('q')
      expect(t.schema.dataBindings?.map((b) => [b.sourceId, b.targetNodeId])).toEqual([
        ['ds-search-contents', 'search-all-contents'],
        ['ds-search-users', 'search-all-users'],
        ['ds-search-goods', 'search-all-goods'],
      ])
      expect(nodes.find((n) => n.id === 'search-all-contents-more')?.props?.sourceId).toBe('ds-search-contents')
      expect(nodes.find((n) => n.id === 'search-all-users-more')?.props?.sourceId).toBe('ds-search-users')
      expect(nodes.find((n) => n.id === 'search-all-goods-more')?.props?.sourceId).toBe('ds-search-goods')
      expect(t.schema.actions?.find((a) => a.id === 'go-goods')?.config).toMatchObject({
        target: 'internal-page',
        pageKey: 'secondhand-order',
        params: { listingId: { type: 'item', value: 'id' } },
      })
      expect(t.schema.pageMeta.route?.h5).toBe('/search-all-lowcode')
    })
    it('wallet-v1 / invite-v1 / feedback-v1：只读整页绑真实端点，写操作回原生页', () => {
      const wallet = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'wallet-v1')!
      const walletNode = wallet.schema.regions.flatMap((r) => r.nodes)
        .find((n) => n.id === 'wallet-ledger') as { componentType: string; props?: Record<string, unknown> } | undefined
      expect(walletNode?.componentType).toBe('wallet-ledger-list')
      expect(wallet.schema.dataBindings?.find((b) => b.sourceId === 'ds-wallet')?.fieldMapping).toEqual([
        { from: 'availableAmountMinor', to: 'props.availableAmountMinor' },
        { from: 'frozenAmountMinor', to: 'props.frozenAmountMinor' },
        { from: 'currency', to: 'props.currency' },
      ])
      expect(wallet.schema.dataBindings?.find((b) => b.sourceId === 'ds-wallet-ledger')?.fieldMapping)
        .toEqual([{ from: 'items', to: 'props.items' }])
      expect(wallet.schema.actions?.find((a) => a.id === 'open-native-wallet')?.config)
        .toMatchObject({ target: 'mini-program-route', route: '/v2/pages-trade/wallet/index' })
      // 钱包提现入口跟随原生能力开关：取数失败/关闭都隐藏（onMissing:'hide'），disabled=false 才显形
      const withdrawNode = wallet.schema.regions.flatMap((r) => r.nodes)
        .find((n) => n.id === 'wallet-withdraw') as { props?: Record<string, unknown>; visibleWhen?: unknown } | undefined
      expect(withdrawNode?.props?.disabled).toBe(true)
      expect(withdrawNode?.visibleWhen).toEqual({ fieldPath: 'disabled', operator: 'eq', value: false, onMissing: 'hide' })
      expect(wallet.schema.dataBindings?.find((b) => b.targetNodeId === 'wallet-withdraw')?.fieldMapping)
        .toEqual([{ from: 'disabled', to: 'props.disabled' }])
      expect(wallet.schema.actions?.find((a) => a.id === 'open-native-withdraw')?.config)
        .toMatchObject({ target: 'mini-program-route', route: '/v2/pages-trade/wallet-withdraw/index' })
      expect(wallet.schema.actions?.find((a) => a.id === 'open-native-withdrawals')?.config)
        .toMatchObject({ route: '/v2/pages-trade/withdrawals/index' })
      expect(wallet.schema.actions?.find((a) => a.id === 'open-native-payments')?.config)
        .toMatchObject({ route: '/v2/pages-trade/payments/index' })

      const invite = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'invite-v1')!
      expect(invite.schema.dataBindings?.find((b) => b.sourceId === 'ds-invite-summary')?.fieldMapping).toEqual([
        { from: 'code', to: 'props.code' },
        { from: 'invitedCount', to: 'props.invitedCount' },
        { from: 'pointsEarned', to: 'props.pointsEarned' },
        { from: 'tiers', to: 'props.tiers' },
      ])
      expect(invite.schema.actions?.find((a) => a.id === 'open-native-invite')?.config)
        .toMatchObject({ route: '/v2/pages-trade/invite/index' })

      const feedback = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'feedback-v1')!
      expect(feedback.schema.dataBindings?.find((b) => b.sourceId === 'ds-feedback-list')?.fieldMapping)
        .toEqual([{ from: 'items', to: 'props.items' }])
      expect(feedback.schema.actions?.find((a) => a.id === 'open-native-feedback')?.config)
        .toMatchObject({ route: '/v2/pages/feedback/index' })
      // 写操作没有对应白名单动作时不硬造 nativeActionKey，避免"配了能点、端上写不了"。
      expect(feedback.schema.actions?.some((a) => ['invite:redeem', 'feedback:submit'].includes(String((a.config as Record<string, unknown>)?.nativeActionKey)))).toBe(false)
    })

    it('help-v1：FAQ 与原生同源、提问把问题/分类预填给原生反馈页，不硬造低代码写动作', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'help-v1')!
      const node = t.schema.regions.flatMap((r) => r.nodes)
        .find((n) => n.id === 'help-faq') as { componentType: string; events?: readonly { event: string; actionId: string }[]; props?: Record<string, unknown> } | undefined
      expect(node?.componentType).toBe('help-faq-list')
      expect(node?.events).toEqual([{ event: 'tap', actionId: 'open-feedback-about' }])
      expect(node?.props?.showSearch).toBe(true)
      expect(t.schema.dataBindings).toEqual([])

      const ask = t.schema.actions?.find((a) => a.id === 'open-feedback-about')
      expect(ask?.config).toMatchObject({
        target: 'mini-program-route',
        route: '/v2/pages/feedback/index',
        params: {
          category: { type: 'item', value: 'category' },
          body: { type: 'item', value: 'question' },
        },
      })
      expect(t.schema.actions?.find((a) => a.id === 'open-native-feedback')?.config)
        .toMatchObject({ route: '/v2/pages/feedback/index' })
      expect(t.schema.actions?.find((a) => a.id === 'open-native-help')?.config)
        .toMatchObject({ route: '/v2/pages/help/index' })
      const service = t.schema.regions.flatMap((r) => r.nodes)
        .find((n) => n.id === 'help-native-service') as { componentType: string; props?: Record<string, unknown> } | undefined
      expect(service?.componentType).toBe('button')
      expect(service?.props?.labelI18nKey).toBe('mini.lcTxt.contact-support')
      expect(t.schema.pageMeta.route?.h5).toBe('/help-lowcode')
      expect(t.schema.pageMeta.titleI18nKey).toBe('mini.lcTpl.help.title')
    })

    it('errand-order-v1：真实订单列表走 ds-errand-orders，点卡片带 id 回原生详情，写动作不硬造', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'errand-order-v1')!
      const node = t.schema.regions.flatMap((r) => r.nodes)
        .find((n) => n.id === 'errand-orders') as { componentType: string; events?: readonly { event: string; actionId: string }[]; props?: Record<string, unknown> } | undefined
      expect(node?.componentType).toBe('errand-order-card')
      expect(node?.events).toEqual([{ event: 'tap', actionId: 'open-order-detail' }])
      expect(node?.props?.showRiderNet).toBe(true)
      expect(node?.props?.openLabelI18nKey).toBe('mini.lcTxt.errand-order-open')

      expect(t.schema.dataBindings?.find((b) => b.sourceId === 'ds-errand-orders')?.fieldMapping)
        .toEqual([{ from: 'items', to: 'props.items' }])

      const detail = t.schema.actions?.find((a) => a.id === 'open-order-detail')
      expect(detail?.config).toMatchObject({
        target: 'mini-program-route',
        route: '/v2/pages-trade/errand-order/index',
        params: { id: { type: 'item', value: 'id' } },
      })
      expect(t.schema.actions?.find((a) => a.id === 'open-native-publish')?.config)
        .toMatchObject({ route: '/v2/pages-trade/errand-publish/index' })
      // 原生页的三个 tab（我发布的 / 我接的 / 接单广场）在整页接管后仍要可达
      const roleSwitches = t.schema.actions?.filter((a) => a.id === 'switch-publisher' || a.id === 'switch-rider') ?? []
      expect(roleSwitches.map((a) => (a.config as { pageKey?: string }).pageKey)).toEqual([
        'errand-order-lowcode', 'errand-order-lowcode',
      ])
      expect(roleSwitches.map((a) => (a.config as unknown as { params: { role: { value: string } } }).params.role.value))
        .toEqual(['PUBLISHER', 'RIDER'])
      expect(t.schema.actions?.find((a) => a.id === 'open-native-board')?.config).toMatchObject({
        target: 'mini-program-route', route: '/v2/pages-trade/errand-order/index',
        params: { tab: { type: 'literal', value: 'OPEN' } },
      })
      // 接单/取货/送达/收货码/取消/争议等写动作在原生页，低代码不造 nativeActionKey。
      expect(t.schema.actions?.some((a) => (a.config as Record<string, unknown>)?.nativeActionKey)).toBe(false)
      expect(t.schema.pageMeta.route?.h5).toBe('/errand-order-lowcode')
      expect(t.schema.pageMeta.titleI18nKey).toBe('mini.lcTpl.errandOrder.title')
    })
  })
})
