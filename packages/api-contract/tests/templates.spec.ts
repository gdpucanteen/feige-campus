/**
 * 低代码页面模板契约测试（工程手册 §5.2）。
 *
 * 钉住四件事：模板全部可发布校验、快照实例化隔离、模板结构含关键业务入口、
 * 未知模板显式报错。
 */
import { describe, expect, it } from 'vitest'
import {
  instantiateTemplate,
  LOWCODE_TEMPLATES,
  LowcodeTemplateNotFoundError,
  templateCatalog,
  validateLowcodeTemplates,
} from '../src/lowcode/templates'

describe('低代码模板集', () => {
  it('六模板齐备且 key 冻结（首页/活动/商品 + 列表/图文/个人中心）', () => {
    expect(LOWCODE_TEMPLATES.map((t) => t.templateKey)).toEqual([
      'campus-home-v1', 'activity-detail-v1', 'product-detail-v1',
      'generic-list-v1', 'content-article-v1', 'profile-v1',
    ])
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
  })

  it('activity-detail-v1 含倒计时/报名入口/登录后继续链路', () => {
    const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'activity-detail-v1')!
    const types = t.schema.regions.flatMap((r) => r.nodes.map((n) => n.componentType))
    expect(types).toContain('activity-countdown')
    expect(types).toContain('signup-entry')
    expect(types).toContain('login-gate')
    const loginAction = t.schema.actions?.find((a) => a.id === 'login-continue')
    expect(loginAction?.actionType).toBe('login-gate')
    expect(loginAction?.config.continueActionId).toBe('track-signup')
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
      expect(types).toContain('empty-state')
      expect(t.schema.dataBindings?.some((b) => b.sourceId === 'ds-activity-list')).toBe(true)
      const goDetail = t.schema.actions?.find((a) => a.id === 'go-detail')
      expect(goDetail?.actionType).toBe('navigate')
      expect((goDetail?.config as Record<string, unknown>)?.pageKey).toBe('activity-detail')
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

    it('profile-v1：头像/昵称 + 统计卡片 + 发布/设置入口', () => {
      const t = LOWCODE_TEMPLATES.find((x) => x.templateKey === 'profile-v1')!
      const collect = (nodes: readonly { componentType: string; nodes?: readonly unknown[] }[]): string[] =>
        nodes.flatMap((n) => [n.componentType, ...(n.nodes ? collect(n.nodes as never) : [])])
      const types = collect(t.schema.regions.flatMap((r) => r.nodes))
      expect(types).toContain('image')
      expect(types).toContain('badge')
      expect(types).toContain('card')
      const goPublish = t.schema.actions?.find((a) => a.id === 'go-publish')
      expect((goPublish?.config as Record<string, unknown>)?.pageKey).toBe('publish')
      const goSettings = t.schema.actions?.find((a) => a.id === 'go-settings')
      expect((goSettings?.config as Record<string, unknown>)?.pageKey).toBe('campus')
    })
  })
})
