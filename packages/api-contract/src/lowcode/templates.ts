/**
 * 低代码页面模板资产（阶段三，工程手册 §5.2）。
 *
 * - 新建页面必须从模板实例化，不允许创建空白且不可控的未知结构；
 * - 模板是版本化快照：instantiateTemplate 深拷贝，模板后续演进不隐式改变已建页面；
 * - validateLowcodeTemplates 保证每个模板既过 Page Schema v3 校验、又过注册表交叉校验，
 *   因此从模板实例化出来的页面天然"发布可校验"。
 */
import type { components } from '../../generated/typescript/schema'
import { checkSchemaAgainstRegistry } from './component-registry'
import { validateSchemaDataSources } from './data-source-registry'
import { validateLowcodePageSchema, type LowcodeSchemaIssue } from './page-schema-v3'
import { validateSchemaRoutes } from './route-registry'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export interface LowcodePageTemplate {
  templateKey: string
  displayName: string
  description: string
  /** 模板快照（冻结的 Page Schema v3）。 */
  schema: LowcodePageSchemaV3
}

export interface LowcodeTemplateInstantiateOptions {
  pageKey?: string
  title?: string
  routeH5?: string
  routeMiniProgram?: string
}

const THEME_CAMPUS = 'theme-campus-default-v1'

const CAMPUS_HOME_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'home',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '校园首页',
    titleI18nKey: 'mini.lcTpl.campusHome.title',
    route: { h5: '/home', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'campus-home-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        {
          id: 'home-title', componentType: 'text', componentVersion: '1.0.0',
          props: { content: '飞鸽校园', contentI18nKey: 'mini.lcTxt.feige-campus', lines: 1 },
          style: { fontSize: 40, fontWeight: 'bold', color: 'token:primary', margin: { value: 24, unit: 'rpx' } },
          events: [], visibleWhen: null,
        },
        { id: 'home-lead', componentType: 'text', componentVersion: '1.0.0', props: { content: '二手 · 跑腿 · 活动，校园生活一站搞定', contentI18nKey: 'mini.lcTxt.secondhand-errands-and-events-campus-life-in-one', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'banner-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'home-banner', componentType: 'swiper-banner', componentVersion: '1.0.0',
          props: {
            autoplay: true, intervalMs: 4000, height: 300,
            slides: [
              { assetId: 'asset_home_banner_1', alt: '校园活动', altI18nKey: 'mini.lcTxt.campus-events' },
              { assetId: 'asset_home_banner_2', alt: '社团招新', altI18nKey: 'mini.lcTxt.club-recruitment' },
            ],
          },
          style: { height: 300, borderRadius: 16 },
          events: [{ event: 'tap', actionId: 'go-activity' }], visibleWhen: null,
        },
      ],
    },
    {
      id: 'quick-entry-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' }, columns: undefined },
      nodes: [
        { id: 'entry-activity', componentType: 'button', componentVersion: '1.0.0', props: { label: '活动广场', labelI18nKey: 'mini.lcTxt.event-plaza', size: 'medium', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'go-activity' }], visibleWhen: null },
        { id: 'entry-announcement', componentType: 'button', componentVersion: '1.0.0', props: { label: '校园公告', labelI18nKey: 'mini.lcTxt.campus-notices', size: 'medium', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'go-campus' }], visibleWhen: null },
        { id: 'entry-share', componentType: 'button', componentVersion: '1.0.0', props: { label: '分享平台', labelI18nKey: 'mini.lcTxt.share-platform', size: 'medium', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'share-home' }], visibleWhen: null },
      ],
    },
    {
      id: 'list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'list-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '最新活动', contentI18nKey: 'mini.lcTxt.latest-events', lines: 1 }, style: { fontSize: 32, fontWeight: 'bold' }, events: [], visibleWhen: null },
        {
          id: 'activity-list', componentType: 'data-list', componentVersion: '1.0.0',
          props: { itemLayout: 'card', showDivider: true }, style: {}, events: [{ event: 'tap', actionId: 'go-activity-item' }], visibleWhen: null,
        },
      ],
    },
    {
      id: 'footer-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' }, columns: undefined },
      nodes: [
        { id: 'footer-call', componentType: 'button', componentVersion: '1.0.0', props: { label: '联系客服', labelI18nKey: 'mini.lcTxt.contact-support', size: 'small', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'call-service' }], visibleWhen: null },
        { id: 'footer-publish', componentType: 'button', componentVersion: '1.0.0', props: { label: '我要发布', labelI18nKey: 'mini.lcTxt.create-post', size: 'small', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'native-publish' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'go-activity', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { from: { type: 'literal', value: 'home' } } } },
    { id: 'go-activity-item', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { activityId: { type: 'item', value: 'id' }, from: { type: 'literal', value: 'home' } } } },
    { id: 'go-campus', actionType: 'navigate', config: { target: 'h5-route', route: '/campus' } },
    { id: 'share-home', actionType: 'share', config: { title: '飞鸽校园' } },
    { id: 'call-service', actionType: 'call-phone', config: { phoneNumber: '0755-1234567' } },
    { id: 'native-publish', actionType: 'native-business-action', config: { nativeActionKey: 'content:post:create' } },
  ],
  dataBindings: [
    { sourceId: 'ds-activity-list', targetNodeId: 'activity-list', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '页面暂时无法加载' },
  releaseMeta: { createdBy: 'template:campus-home-v1', createdAt: '2026-09-30T00:00:00Z' },
}

const ACTIVITY_DETAIL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'activity-detail',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '活动详情',
    titleI18nKey: 'mini.lcTpl.activityDetail.title',
    route: { h5: '/activity', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'activity-detail-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'cover-region',
      layout: { type: 'stack' },
      nodes: [
        {
          id: 'activity-cover', componentType: 'image', componentVersion: '1.0.0',
          props: { asset: { assetId: 'asset_activity_cover', alt: '活动封面' }, fit: 'cover', lazy: false },
          style: { height: 360, borderRadius: 16 }, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'title-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'activity-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '活动标题（点击编辑）', contentI18nKey: 'mini.lcTxt.event-title-tap-to-edit', lines: 2 }, style: { fontSize: 36, fontWeight: 'bold' }, events: [], visibleWhen: null },
        { id: 'activity-badge', componentType: 'badge', componentVersion: '1.0.0', props: { text: '报名中', textI18nKey: 'mini.lcTxt.registration-open', tone: 'primary' }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'time-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        { id: 'activity-time', componentType: 'text', componentVersion: '1.0.0', props: { content: '时间：2026-10-01 09:00 - 18:00', lines: 1 }, style: { color: 'token:text-secondary' }, events: [], visibleWhen: null },
        {
          id: 'activity-countdown', componentType: 'activity-countdown', componentVersion: '1.0.0',
          props: { endsAt: '2026-10-01T18:00:00+08:00', prefixText: '距报名截止', prefixTextI18nKey: 'mini.lcTxt.time-left-to-register' },
          style: { color: 'token:warning' }, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'content-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'activity-content', componentType: 'rich-text', componentVersion: '1.0.0', props: { markdown: '## 活动介绍\n（在此编辑活动详情，支持受限 Markdown，不允许原始 HTML）' }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'signup-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        {
          id: 'activity-gate', componentType: 'login-gate', componentVersion: '1.0.0',
          props: { hint: '登录后即可报名', hintI18nKey: 'mini.lcTxt.sign-in-to-register', gateActionKey: 'auth:login:start' },
          style: {}, events: [{ event: 'tap', actionId: 'login-continue' }], visibleWhen: null,
        },
        {
          id: 'activity-signup', componentType: 'signup-entry', componentVersion: '1.0.0',
          props: { label: '立即报名', labelI18nKey: 'mini.lcTxt.register-now', signupActionKey: 'activity:signup:open', requireVerified: true },
          style: { height: 88, borderRadius: 16 }, events: [{ event: 'tap', actionId: 'signup-activity' }], visibleWhen: null,
        },
      ],
    },
    {
      id: 'recommend-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'recommend-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '猜你喜欢', contentI18nKey: 'mini.lcTxt.you-may-also-like', lines: 1 }, style: { fontSize: 32, fontWeight: 'bold' }, events: [], visibleWhen: null },
        { id: 'recommend-list', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'plain', showDivider: true }, style: {}, events: [], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'login-continue', actionType: 'login-gate', config: { continueActionId: 'signup-activity' } },
    {
      id: 'signup-activity',
      actionType: 'native-business-action',
      config: {
        nativeActionKey: 'activity:signup:open',
        params: { activityId: { type: 'route', value: 'activityId' } },
      },
    },
  ],
  dataBindings: [
    { sourceId: 'ds-activity-detail', targetNodeId: 'activity-countdown', fieldMapping: [{ from: 'endsAt', to: 'props.endsAt' }] },
    { sourceId: 'ds-activity-list', targetNodeId: 'recommend-list', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '活动详情暂时无法加载' },
  releaseMeta: { createdBy: 'template:activity-detail-v1', createdAt: '2026-09-30T00:00:00Z' },
}

const PRODUCT_DETAIL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'product-detail',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '商品详情',
    titleI18nKey: 'mini.lcTpl.productDetail.title',
    route: { h5: '/product', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'product-detail-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'gallery-region',
      layout: { type: 'stack' },
      nodes: [
        {
          id: 'product-gallery-node', componentType: 'product-gallery', componentVersion: '1.0.0',
          props: { showThumbs: true, autoplay: false },
          style: { height: 480 }, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'title-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        {
          id: 'product-info-node', componentType: 'product-info', componentVersion: '1.0.0',
          props: { title: '商品标题（点击编辑）', titleI18nKey: 'mini.lcTxt.product-title-tap-to-edit', sellingPoints: ['成色 95 新', '校内当面交易'], showSellingPoints: true, titleLines: 2 },
          style: {}, events: [], visibleWhen: null,
        },
        { id: 'price-note', componentType: 'text', componentVersion: '1.0.0', props: { content: '价格与优惠以结算页为准', contentI18nKey: 'mini.lcTxt.price-and-discounts-are-final-at-checkout', lines: 1 }, style: { fontSize: 22, color: 'token:text-secondary' }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'promise-region',
      layout: { type: 'row', gap: { value: 8, unit: 'rpx' }, columns: undefined },
      nodes: [
        { id: 'promise-refund', componentType: 'badge', componentVersion: '1.0.0', props: { text: '7天可退', textI18nKey: 'mini.lcTxt.7-day-returns', tone: 'success' }, style: {}, events: [], visibleWhen: null },
        { id: 'promise-verify', componentType: 'badge', componentVersion: '1.0.0', props: { text: '学生认证', textI18nKey: 'mini.lcTxt.student-verification', tone: 'primary' }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'detail-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'product-detail-content', componentType: 'rich-text', componentVersion: '1.0.0', props: { markdown: '## 商品详情\n（在此编辑商品描述，支持受限 Markdown）' }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'recommend-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'recommend-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '看了又看', contentI18nKey: 'mini.lcTxt.more-for-you', lines: 1 }, style: { fontSize: 32, fontWeight: 'bold' }, events: [], visibleWhen: null },
        { id: 'recommend-list', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: false }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'purchase-region',
      layout: { type: 'stack' },
      nodes: [
        {
          id: 'purchase-entry', componentType: 'product-purchase-entry', componentVersion: '1.0.0',
          props: { purchaseActionKey: 'trade:secondhand:order-create', label: '立即购买', labelI18nKey: 'mini.lcTxt.buy-now' },
          style: { height: 88, borderRadius: 16 }, events: [{ event: 'tap', actionId: 'buy-product' }], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [
    {
      id: 'buy-product',
      actionType: 'native-business-action',
      config: {
        nativeActionKey: 'trade:secondhand:order-create',
        params: { listingId: { type: 'route', value: 'listingId' } },
      },
    },
    { id: 'share-product', actionType: 'share', config: { title: '校园好物' } },
  ],
  dataBindings: [
    { sourceId: 'ds-product-summary', targetNodeId: 'product-gallery-node', fieldMapping: [{ from: 'mediaIds', to: 'props.images' }] },
    { sourceId: 'ds-product-summary', targetNodeId: 'product-info-node', fieldMapping: [{ from: 'title', to: 'props.title' }] },
    { sourceId: 'ds-product-list', targetNodeId: 'recommend-list', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '商品详情暂时无法加载' },
  releaseMeta: { createdBy: 'template:product-detail-v1', createdAt: '2026-09-30T00:00:00Z' },
}

// ---------- 新增页面原型（阶段五扩展：覆盖更多可自由定制/自建的页面类型） ----------

/**
 * 通用列表页：标题 + 搜索 + 分类选项卡 + 数据列表 + 加载更多 + 空态。
 * 列表绑定 ds-activity-list（活动列表白名单数据源），点击条目跳活动详情。
 */
const GENERIC_LIST_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'activity-list',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '通用列表页',
    titleI18nKey: 'mini.lcTpl.genericList.title',
    route: { h5: '/list', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'generic-list-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'list-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '列表标题（点击编辑）', contentI18nKey: 'mini.lcTxt.list-title-tap-to-edit', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold', margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'list-search', componentType: 'button', componentVersion: '1.0.0', props: { label: '搜索', labelI18nKey: 'mini.lcTxt.search', size: 'medium', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'track-search' }], visibleWhen: null },
      ],
    },
    {
      id: 'tabs-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'list-tabs', componentType: 'tabs', componentVersion: '1.0.0', props: { items: [{ key: 'all', label: '全部', labelI18nKey: 'mini.lcTxt.all' }, { key: 'hot', label: '热门', labelI18nKey: 'mini.lcTxt.popular' }] }, style: {}, events: [{ event: 'tap', actionId: 'track-tab' }], visibleWhen: null },
      ],
    },
    {
      id: 'list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'list-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: false, emptyText: '暂无内容，点击下方按钮发布第一条', emptyTextI18nKey: 'mini.lcTxt.no-content-yet-tap-the-button-below-to' }, style: {}, events: [{ event: 'tap', actionId: 'go-detail' }], visibleWhen: null },
      ],
    },
    {
      id: 'loadmore-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'list-loadmore', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more', state: 'idle', sourceId: 'ds-activity-list' }, style: {}, events: [{ event: 'tap', actionId: 'track-loadmore' }], visibleWhen: null },
      ],
    },
    {
      id: 'empty-region',
      layout: { type: 'stack' },
      nodes: [
      ],
    },
  ],
  actions: [
    { id: 'go-detail', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { activityId: { type: 'item', value: 'id' } } } },
    { id: 'track-search', actionType: 'track-event', config: { eventKey: 'list.search.tap' } },
    { id: 'track-tab', actionType: 'track-event', config: { eventKey: 'list.tab.switch' } },
    { id: 'track-loadmore', actionType: 'track-event', config: { eventKey: 'list.loadmore.tap' } },
  ],
  dataBindings: [
    { sourceId: 'ds-activity-list', targetNodeId: 'list-items', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '列表页暂时无法加载' },
  releaseMeta: { createdBy: 'template:generic-list-v1', createdAt: '2026-10-14T00:00:00Z' },
}

/**
 * 图文内容页：封面 + 标题/作者/日期 + 受限 Markdown 正文 + 相关推荐 + 返回/分享。
 */
const CONTENT_ARTICLE_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'article',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '图文内容页',
    titleI18nKey: 'mini.lcTpl.contentArticle.title',
    route: { h5: '/article', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'content-article-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'cover-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'article-cover', componentType: 'image', componentVersion: '1.0.0', props: { asset: { assetId: 'asset_article_cover', alt: '封面图' }, fit: 'cover', lazy: false }, style: { height: 360, borderRadius: 16 }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'title-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'article-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '文章标题（点击编辑）', contentI18nKey: 'mini.lcTxt.article-title-tap-to-edit', lines: 2 }, style: { fontSize: 40, fontWeight: 'bold' }, events: [], visibleWhen: null },
        {
          id: 'article-meta', componentType: 'row', componentVersion: '1.0.0', props: {}, style: {}, events: [], visibleWhen: null,
          nodes: [
            { id: 'article-author', componentType: 'text', componentVersion: '1.0.0', props: { content: '作者', contentI18nKey: 'mini.lcTxt.author', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
            { id: 'article-date', componentType: 'text', componentVersion: '1.0.0', props: { content: '2026-10-14', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
          ],
        },
      ],
    },
    {
      id: 'content-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'article-body', componentType: 'rich-text', componentVersion: '1.0.0', props: { markdown: '## 正文\n（在此编辑图文内容，支持受限 Markdown）' }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'recommend-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'article-recommend-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '相关推荐', contentI18nKey: 'mini.lcTxt.related', lines: 1 }, style: { fontSize: 32, fontWeight: 'bold' }, events: [], visibleWhen: null },
        { id: 'article-recommend-list', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'plain', showDivider: true }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'action-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'article-back', componentType: 'button', componentVersion: '1.0.0', props: { label: '返回首页', labelI18nKey: 'mini.lcTxt.back-to-home', size: 'medium', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'go-home' }], visibleWhen: null },
        { id: 'article-share', componentType: 'button', componentVersion: '1.0.0', props: { label: '分享', labelI18nKey: 'mini.lcTxt.share', size: 'medium', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'share-article' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'go-home', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'home' } },
    { id: 'share-article', actionType: 'share', config: { title: '校园好文' } },
  ],
  dataBindings: [
    { sourceId: 'ds-activity-list', targetNodeId: 'article-recommend-list', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '内容页暂时无法加载' },
  releaseMeta: { createdBy: 'template:content-article-v1', createdAt: '2026-10-14T00:00:00Z' },
}

/**
 * 个人中心页：头像 + 昵称 + 认证标签 + 数据卡片统计 + 菜单入口（发布/设置）。
 */
const PROFILE_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'profile',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '个人中心页',
    titleI18nKey: 'mini.lcTpl.profile.title',
    route: { h5: '/profile', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'profile-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'profile-avatar', componentType: 'image', componentVersion: '1.0.0', props: { asset: { assetId: 'asset_avatar', alt: '头像' }, fit: 'cover', lazy: false }, style: { width: 120, height: 120, borderRadius: 60, margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'profile-name', componentType: 'text', componentVersion: '1.0.0', props: { content: '用户名（点击编辑）', contentI18nKey: 'mini.lcTxt.username-tap-to-edit', lines: 1 }, style: { fontSize: 36, fontWeight: 'bold' }, events: [], visibleWhen: null },
        {
          id: 'profile-badges', componentType: 'row', componentVersion: '1.0.0', props: { gap: 8 }, style: {}, events: [], visibleWhen: null,
          nodes: [
            { id: 'profile-verify', componentType: 'badge', componentVersion: '1.0.0', props: { text: '已认证', textI18nKey: 'mini.lcTxt.verified', tone: 'primary' }, style: {}, events: [], visibleWhen: null },
            { id: 'profile-level', componentType: 'badge', componentVersion: '1.0.0', props: { text: 'Lv.5', tone: 'success' }, style: {}, events: [], visibleWhen: null },
          ],
        },
      ],
    },
    {
      id: 'stats-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'profile-stat-publish', componentType: 'card', componentVersion: '1.0.0', props: { padded: true }, style: {}, events: [], visibleWhen: null, nodes: [
          { id: 'profile-stat-publish-label', componentType: 'text', componentVersion: '1.0.0', props: { content: '发布', contentI18nKey: 'mini.lcTxt.publish', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
          { id: 'profile-stat-publish-value', componentType: 'text', componentVersion: '1.0.0', props: { content: '12', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold' }, events: [], visibleWhen: null },
        ] },
        { id: 'profile-stat-fans', componentType: 'card', componentVersion: '1.0.0', props: { padded: true }, style: {}, events: [], visibleWhen: null, nodes: [
          { id: 'profile-stat-fans-label', componentType: 'text', componentVersion: '1.0.0', props: { content: '粉丝', contentI18nKey: 'mini.lcTxt.followers', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
          { id: 'profile-stat-fans-value', componentType: 'text', componentVersion: '1.0.0', props: { content: '86', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold' }, events: [], visibleWhen: null },
        ] },
        { id: 'profile-stat-like', componentType: 'card', componentVersion: '1.0.0', props: { padded: true }, style: {}, events: [], visibleWhen: null, nodes: [
          { id: 'profile-stat-like-label', componentType: 'text', componentVersion: '1.0.0', props: { content: '获赞', contentI18nKey: 'mini.lcTxt.likes', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
          { id: 'profile-stat-like-value', componentType: 'text', componentVersion: '1.0.0', props: { content: '204', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold' }, events: [], visibleWhen: null },
        ] },
      ],
    },
    {
      id: 'menu-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'profile-menu-order', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-order' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-order-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '我的订单', contentI18nKey: 'mini.lcTxt.my-orders', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-favorites', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-favorites' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-favorites-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '我的收藏', contentI18nKey: 'mini.lcTxt.my-favorites', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-wallet', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-wallet' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-wallet-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '我的钱包', contentI18nKey: 'mini.lcTxt.my-wallet', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-address', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-address' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-address-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '地址簿', contentI18nKey: 'mini.lcTxt.address-book', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-membership', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-membership' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-membership-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '会员中心', contentI18nKey: 'mini.lcTxt.membership', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-publish', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-publish' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-publish-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '我的发布', contentI18nKey: 'mini.lcTxt.my-posts', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-notifications', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-notifications' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-notifications-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '通知中心', contentI18nKey: 'mini.lcTxt.notifications', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-settings', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-settings' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-settings-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '设置', contentI18nKey: 'mini.lcTxt.settings', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
      ],
    },
  ],
  actions: [
    { id: 'go-order', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'secondhand-order' } },
    { id: 'go-favorites', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'favorites' } },
    { id: 'go-wallet', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'wallet' } },
    { id: 'go-address', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'address-book' } },
    { id: 'go-membership', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'membership' } },
    { id: 'go-publish', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'publish' } },
    { id: 'go-notifications', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'notifications' } },
    { id: 'go-settings', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'settings' } },
  ],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '个人中心暂时无法加载' },
  releaseMeta: { createdBy: 'template:profile-v1', createdAt: '2026-10-14T00:00:00Z' },
}


/**
 * 论坛首页：标题 + 话题标签行 + 发帖/广场入口 + 帖子卡片流（静态示例，帖子数据源见后续）。
 * 全部元素可自由编排/换色/改字号；发帖与广场跳转走登记动作。
 */
const FORUM_HOME_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'forum-home',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '论坛首页',
    titleI18nKey: 'mini.lcTpl.forumHome.title',
    route: { h5: '/forum', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'forum-home-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        { id: 'forum-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '校园论坛', contentI18nKey: 'mini.lcTxt.campus-forum', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold', margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'forum-lead', componentType: 'text', componentVersion: '1.0.0', props: { content: '热点话题 · 互助答疑 · 组队拼单', contentI18nKey: 'mini.lcTxt.trending-topics-peer-q-a-and-group-orders', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24, margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'topics-region',
      layout: { type: 'row', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'topic-hot', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '热门', nameI18nKey: 'mini.lcTxt.popular', count: 128 }, style: {}, events: [], visibleWhen: null },
        { id: 'topic-help', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '求助', nameI18nKey: 'mini.lcTxt.help', count: 36 }, style: {}, events: [], visibleWhen: null },
        { id: 'topic-secondhand', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '闲置', nameI18nKey: 'mini.lcTxt.secondhand', count: 52 }, style: {}, events: [], visibleWhen: null },
        { id: 'topic-group', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '组局', nameI18nKey: 'mini.lcTxt.group-up', count: 18 }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'actions-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'forum-publish', componentType: 'button', componentVersion: '1.0.0', props: { label: '发帖', labelI18nKey: 'mini.lcTxt.new-post', size: 'medium', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'go-publish' }], visibleWhen: null },
        { id: 'forum-feed', componentType: 'button', componentVersion: '1.0.0', props: { label: '去广场', labelI18nKey: 'mini.lcTxt.go-to-plaza', size: 'medium', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'go-feed' }], visibleWhen: null },
      ],
    },
    {
      id: 'posts-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'forum-post-1', componentType: 'post-card', componentVersion: '1.0.0',
          props: {
            authorName: '校草', content: '有人一起去图书馆自习吗？组队打卡', time: '10 分钟前',
            likeCount: 23, commentCount: 5, nameColor: 'token:primary', contentSize: 28,
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'forum-post-2', componentType: 'post-card', componentVersion: '1.0.0',
          props: {
            authorName: '匿名同学', content: '求推荐食堂最好吃的窗口，在线等', time: '半小时前',
            likeCount: 11, commentCount: 8,
          },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [
    { id: 'go-publish', actionType: 'native-business-action', config: { nativeActionKey: 'content:post:create' } },
    { id: 'go-feed', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'feed' } },
  ],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '论坛首页暂时无法加载' },
  releaseMeta: { createdBy: 'template:forum-home-v1', createdAt: '2026-10-24T00:00:00Z' },
}

/**
 * 跑腿下单页：取件/送货地址选择器 + 物品描述/期望费用输入 + 价格标签 + 下单按钮。
 * 下单按钮走登记的原生业务动作（trade:errand:order-create），在低代码页定制完外观后
 * 仍能直达真实跑腿下单流程；边框/地址选项/价格颜色等全部可编辑。
 */
const ERRAND_PUBLISH_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'errand-publish',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '跑腿下单',
    titleI18nKey: 'mini.lcTpl.errandPublish.title',
    route: { h5: '/errand', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'errand-publish-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        { id: 'errand-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '校园跑腿', contentI18nKey: 'mini.lcTxt.campus-errands', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold', margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'errand-lead', componentType: 'text', componentVersion: '1.0.0', props: { content: '校内取送 · 全程可追踪', contentI18nKey: 'mini.lcTxt.campus-pickup-and-delivery-fully-trackable', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24, margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'form-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'errand-form-card', componentType: 'card', componentVersion: '1.0.0', props: { padded: true, headerTitle: '下单信息', headerTitleI18nKey: 'mini.lcTxt.order-details' }, style: { borderRadius: 16 }, events: [], visibleWhen: null,
          nodes: [
            { id: 'errand-pickup', componentType: 'address-picker', componentVersion: '1.0.0', props: { label: '取件地址', labelI18nKey: 'mini.lcTxt.pickup-address', placeholder: '请选择取件地址', placeholderI18nKey: 'mini.lcTxt.select-pickup-address', fieldKey: 'errandPickupPoint', options: [{ value: 'dorm-a', label: '宿舍楼 A 栋', labelI18nKey: 'mini.lcTxt.dormitory-a' }, { value: 'dorm-b', label: '宿舍楼 B 栋', labelI18nKey: 'mini.lcTxt.dormitory-b' }, { value: 'lib', label: '图书馆', labelI18nKey: 'mini.lcTxt.library' }, { value: 'canteen', label: '第一食堂', labelI18nKey: 'mini.lcTxt.canteen-1' }, { value: 'express', label: '快递站', labelI18nKey: 'mini.lcTxt.parcel-station' }], borderColor: 'token:primary', borderWidth: 1, radius: 12, height: 88, fontSize: 28 }, style: {}, events: [], visibleWhen: null },
            { id: 'errand-dropoff', componentType: 'address-picker', componentVersion: '1.0.0', props: { label: '送货地址', labelI18nKey: 'mini.lcTxt.delivery-address', placeholder: '请选择送货地址', placeholderI18nKey: 'mini.lcTxt.select-delivery-address', fieldKey: 'errandDeliverToPoint', options: [{ value: 'dorm-a', label: '宿舍楼 A 栋', labelI18nKey: 'mini.lcTxt.dormitory-a' }, { value: 'dorm-b', label: '宿舍楼 B 栋', labelI18nKey: 'mini.lcTxt.dormitory-b' }, { value: 'lib', label: '图书馆', labelI18nKey: 'mini.lcTxt.library' }, { value: 'canteen', label: '第一食堂', labelI18nKey: 'mini.lcTxt.canteen-1' }, { value: 'express', label: '快递站', labelI18nKey: 'mini.lcTxt.parcel-station' }], borderColor: 'token:primary', borderWidth: 1, radius: 12, height: 88, fontSize: 28 }, style: {}, events: [], visibleWhen: null },
            { id: 'errand-desc', componentType: 'form-input', componentVersion: '1.0.0', props: { placeholder: '物品名称/规格（可选）', placeholderI18nKey: 'mini.lcTxt.item-name-specs-optional', type: 'text', fieldKey: 'errandItemDescription', borderColor: 'token:border', borderWidth: 1, radius: 12, height: 96, fontSize: 28 }, style: {}, events: [], visibleWhen: null },
            { id: 'errand-fee', componentType: 'form-input', componentVersion: '1.0.0', props: { placeholder: '期望配送费（元）', placeholderI18nKey: 'mini.lcTxt.expected-delivery-fee-cny', type: 'number', fieldKey: 'errandTipYuan', borderColor: 'token:border', borderWidth: 1, radius: 12, height: 96, fontSize: 28 }, style: {}, events: [], visibleWhen: null },
          ],
        },
        {
          id: 'errand-price-row', componentType: 'row', componentVersion: '1.0.0', props: { gap: 12 }, style: {}, events: [], visibleWhen: null,
          nodes: [
            { id: 'errand-price', componentType: 'price-tag', componentVersion: '1.0.0', props: { price: 3, unit: ' 起', unitI18nKey: 'mini.lcTxt.from', priceColor: 'token:warning', priceSize: 40, priceWeight: 700 }, style: {}, events: [], visibleWhen: null },
            { id: 'errand-price-note', componentType: 'text', componentVersion: '1.0.0', props: { content: '基础配送费，实际以接单页为准', contentI18nKey: 'mini.lcTxt.base-fee-the-final-amount-is-shown-on', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 22 }, events: [], visibleWhen: null },
          ],
        },
      ],
    },
    {
      id: 'cta-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        {
          id: 'errand-submit', componentType: 'form-button', componentVersion: '1.0.0',
          props: { label: '立即下单', labelI18nKey: 'mini.lcTxt.place-order', bgColor: 'token:cta', textColor: '#ffffff', radius: 16, height: 96, fontSize: 32, fontWeight: '600' },
          style: {}, events: [{ event: 'tap', actionId: 'go-errand-form' }], visibleWhen: null,
        },
        { id: 'errand-tip', componentType: 'text', componentVersion: '1.0.0', props: { content: '发布后由校内跑腿员接单配送', contentI18nKey: 'mini.lcTxt.a-campus-rider-will-accept-and-deliver-after', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 22, textAlign: 'center' }, events: [], visibleWhen: null },
      ],
    },
  ],
  actions: [
    {
      id: 'go-errand-form',
      actionType: 'form-submit',
      config: {
        nativeActionKey: 'trade:errand:order-create',
        fieldMapping: {
          pickupPoint: 'errandPickupPoint',
          deliverToPoint: 'errandDeliverToPoint',
          itemDescription: 'errandItemDescription',
          tipYuanText: 'errandTipYuan',
        },
      },
    },
    { id: 'track-errand', actionType: 'track-event', config: { eventKey: 'errand.submit.tap' } },
  ],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '跑腿下单页暂时无法加载' },
  releaseMeta: { createdBy: 'template:errand-publish-v1', createdAt: '2026-10-24T00:00:00Z' },
}

/**
 * 二手闲置列表：标题 + 搜索入口 + 分类选项卡 + 闲置卡片流 + 发布入口（绑定 ds-product-list 真实契约数据源）。
 * 全部元素可自由编排/换色/改字号；点击卡片进二手商品详情，发布按钮进原生发布页。
 */
const SECONDHAND_LIST_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'secondhand-list',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '二手闲置',
    titleI18nKey: 'mini.lcTpl.secondhandList.title',
    route: { h5: '/secondhand', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'secondhand-list-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'sh-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '二手闲置', contentI18nKey: 'mini.lcTxt.secondhand-marketplace', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold', margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'sh-search', componentType: 'button', componentVersion: '1.0.0', props: { label: '搜索', labelI18nKey: 'mini.lcTxt.search', size: 'medium', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'track-search' }], visibleWhen: null },
      ],
    },
    {
      id: 'tabs-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'sh-tabs', componentType: 'tabs', componentVersion: '1.0.0', props: { items: [{ key: 'all', label: '全部', labelI18nKey: 'mini.lcTxt.all' }, { key: 'digital', label: '数码', labelI18nKey: 'mini.lcTxt.electronics' }, { key: 'book', label: '图书', labelI18nKey: 'mini.lcTxt.books' }, { key: 'life', label: '生活', labelI18nKey: 'mini.lcTxt.lifestyle' }] }, style: {}, events: [{ event: 'tap', actionId: 'track-tab' }], visibleWhen: null },
      ],
    },
    {
      id: 'list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'sh-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: false, titleSize: 30, titleWeight: 700, priceSize: 34, priceColor: 'token:danger', priceWeight: 700, statusSize: 22, statusColor: 'token:success', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', emptyText: '还没有闲置，点击下方按钮发布第一件', emptyTextI18nKey: 'mini.lcTxt.no-listings-yet-tap-the-button-below-to' }, style: {}, events: [{ event: 'tap', actionId: 'go-detail' }], visibleWhen: null },
      ],
    },
    {
      id: 'publish-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'sh-publish', componentType: 'button', componentVersion: '1.0.0', props: { label: '发布闲置', labelI18nKey: 'mini.lcTxt.post-listing', size: 'large', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'go-publish-listing' }], visibleWhen: null },
      ],
    },
    {
      id: 'loadmore-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'sh-loadmore', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more', state: 'idle', sourceId: 'ds-product-list' }, style: {}, events: [{ event: 'tap', actionId: 'track-loadmore' }], visibleWhen: null },
      ],
    },
    {
      id: 'empty-region',
      layout: { type: 'stack' },
      nodes: [
      ],
    },
  ],
  actions: [
    { id: 'go-detail', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'product-detail', params: { listingId: { type: 'item', value: 'id' } } } },
    { id: 'go-publish-listing', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'listing-publish' } },
    { id: 'track-search', actionType: 'track-event', config: { eventKey: 'secondhand.search.tap' } },
    { id: 'track-tab', actionType: 'track-event', config: { eventKey: 'secondhand.tab.switch' } },
    { id: 'track-loadmore', actionType: 'track-event', config: { eventKey: 'secondhand.loadmore.tap' } },
  ],
  dataBindings: [
    { sourceId: 'ds-product-list', targetNodeId: 'sh-items', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '二手闲置页暂时无法加载' },
  releaseMeta: { createdBy: 'template:secondhand-list-v1', createdAt: '2026-10-24T00:00:00Z' },
}

const FEED_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'feed-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '内容信息流',
    titleI18nKey: 'mini.lcTpl.feed.title',
    route: { h5: '/feed-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'feed-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'feed-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'feed-header', componentType: 'page-header', componentVersion: '1.0.0',
          props: {
            title: '飞鸽校园', titleI18nKey: 'mini.lcTxt.feige-campus', showBack: false, rightText: '搜索', rightTextI18nKey: 'mini.lcTxt.search', rightIcon: 'search',
            bgColor: 'token:background', showBorder: true, height: 96,
          },
          style: {}, events: [{ event: 'tap', actionId: 'go-search' }], visibleWhen: null,
        },
        {
          id: 'feed-tabs', componentType: 'tabs', componentVersion: '1.0.0',
          props: { items: [{ key: 'recommend', label: '推荐', labelI18nKey: 'mini.lcTxt.for-you' }, { key: 'latest', label: '最新', labelI18nKey: 'mini.lcTxt.latest' }, { key: 'campus', label: '同校', labelI18nKey: 'mini.lcTxt.same-school' }] },
          style: { marginTop: { value: 8, unit: 'rpx' }, marginBottom: { value: 8, unit: 'rpx' }, fontSize: 26 }, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'feed-list-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        {
          id: 'feed-list', componentType: 'data-list', componentVersion: '1.0.0',
          props: {
            itemLayout: 'card', showDivider: true, titleSize: 30, titleColor: 'token:text', titleWeight: 700,
            descriptionSize: 24, descriptionColor: 'token:text-secondary',
            cardRadius: 16, cardPadding: 18, cardBackground: 'token:surface',
            emptyText: '还没有内容，发一条动态让同学看到你', emptyTextI18nKey: 'mini.lcTxt.no-posts-yet-share-an-update-so-classmates',
          },
          style: {}, events: [{ event: 'tap', actionId: 'go-content' }], visibleWhen: null,
        },
        { id: 'feed-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', sourceId: 'ds-content-feed' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [{ event: 'tap', actionId: 'load-more' }], visibleWhen: null },
      ],
    },
    {
      id: 'feed-footer-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' }, columns: undefined },
      nodes: [
        { id: 'feed-publish', componentType: 'button', componentVersion: '1.0.0', props: { label: '发布动态', labelI18nKey: 'mini.lcTxt.post-update', size: 'medium', tone: 'primary' }, style: { marginTop: { value: 16, unit: 'rpx' } }, events: [{ event: 'tap', actionId: 'native-publish' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'go-search', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'search' } },
    { id: 'go-content', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'content-detail-lowcode', params: { id: { type: 'item', value: 'id' } } } },
    { id: 'load-more', actionType: 'track-event', config: { eventKey: 'lowcode.feed.load-more', params: {} } },
    { id: 'native-publish', actionType: 'native-business-action', config: { nativeActionKey: 'content:post:create' } },
  ],
  dataBindings: [
    { sourceId: 'ds-content-feed', targetNodeId: 'feed-list', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '信息流暂时无法加载' },
  releaseMeta: { createdBy: 'template:feed-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const PUBLISH_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'publish-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '发布入口',
    titleI18nKey: 'mini.lcTpl.publish.title',
    route: { h5: '/publish-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'publish-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'publish-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'publish-header', componentType: 'page-header', componentVersion: '1.0.0',
          props: { title: '发布', titleI18nKey: 'mini.lcTxt.publish', showBack: false, bgColor: 'token:background', showBorder: true, height: 96 },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'publish-card-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'publish-card', componentType: 'card', componentVersion: '1.0.0',
          props: { headerTitle: '写点什么', headerTitleI18nKey: 'mini.lcTxt.write-something', padded: true },
          style: { backgroundColor: 'token:surface', borderRadius: 16, padding: { value: 20, unit: 'rpx' } },
          events: [], visibleWhen: null,
          nodes: [
            { id: 'publish-lead', componentType: 'text', componentVersion: '1.0.0', props: { content: '支持文字、图片、话题、投票与组局；草稿自动保存。', contentI18nKey: 'mini.lcTxt.text-images-topics-polls-and-group-posts-support', lines: 3 }, style: { fontSize: 26, color: 'token:text-secondary' }, events: [], visibleWhen: null },
            { id: 'publish-open', componentType: 'button', componentVersion: '1.0.0', props: { label: '打开发布器', labelI18nKey: 'mini.lcTxt.open-composer', size: 'large', tone: 'primary' }, style: { marginTop: { value: 20, unit: 'rpx' } }, events: [{ event: 'tap', actionId: 'native-publish' }], visibleWhen: null },
          ],
        },
      ],
    },
  ],
  actions: [
    { id: 'native-publish', actionType: 'native-business-action', config: { nativeActionKey: 'content:post:create' } },
  ],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '发布入口暂时无法加载' },
  releaseMeta: { createdBy: 'template:publish-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const CONTENT_DETAIL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'content-detail-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '帖子详情',
    titleI18nKey: 'mini.lcTpl.contentDetail.title',
    route: { h5: '/content-detail-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'content-detail-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'content-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'content-header', componentType: 'page-header', componentVersion: '1.0.0',
          props: { title: '帖子详情', titleI18nKey: 'mini.lcTxt.post-details', showBack: false, rightText: '信息流', rightTextI18nKey: 'mini.lcTxt.feed', rightIcon: 'chevron', bgColor: 'token:background', showBorder: true, height: 96 },
          style: {}, events: [{ event: 'tap', actionId: 'go-feed' }], visibleWhen: null,
        },
      ],
    },
    {
      id: 'content-body-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        {
          id: 'content-title', componentType: 'text', componentVersion: '1.0.0',
          props: { content: '帖子标题', contentI18nKey: 'mini.lcTxt.post-title', lines: 3 },
          style: { fontSize: 34, fontWeight: 'bold', color: 'token:text', marginTop: { value: 12, unit: 'rpx' } },
          events: [], visibleWhen: null,
        },
        {
          id: 'content-body', componentType: 'rich-text', componentVersion: '1.0.0',
          props: { markdown: '正文加载中…', fontSize: 28, lineHeight: 1.6, textColor: 'token:text' },
          style: {}, events: [], visibleWhen: null,
        },
        { id: 'content-divider', componentType: 'divider', componentVersion: '1.0.0', props: {}, style: { marginTop: { value: 16, unit: 'rpx' }, marginBottom: { value: 16, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'content-comments-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '评论', contentI18nKey: 'mini.lcTxt.comments', lines: 1 }, style: { fontSize: 28, fontWeight: 'bold', color: 'token:text' }, events: [], visibleWhen: null },
        {
          id: 'content-comments', componentType: 'data-list', componentVersion: '1.0.0',
          props: { itemLayout: 'plain', showDivider: true, titleSize: 26, titleColor: 'token:text', descriptionSize: 23, descriptionColor: 'token:text-tertiary', emptyText: '还没有评论，来说第一句', emptyTextI18nKey: 'mini.lcTxt.no-comments-yet-be-the-first-to-say' },
          style: {}, events: [], visibleWhen: null,
        },
        { id: 'content-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多评论', textI18nKey: 'mini.lcTxt.load-more-comments', exhaustedText: '没有更多评论了', exhaustedTextI18nKey: 'mini.lcTxt.no-more-comments', state: 'idle', sourceId: 'ds-content-comments' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'content-footer-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' }, columns: undefined },
      nodes: [
        { id: 'content-back', componentType: 'button', componentVersion: '1.0.0', props: { label: '回到信息流', labelI18nKey: 'mini.lcTxt.back-to-feed', size: 'medium', tone: 'secondary' }, style: { marginTop: { value: 20, unit: 'rpx' } }, events: [{ event: 'tap', actionId: 'go-feed' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'go-feed', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'feed-lowcode' } },
  ],
  dataBindings: [
    { sourceId: 'ds-content-detail', targetNodeId: 'content-title', fieldMapping: [{ from: 'title', to: 'props.content' }] },
    { sourceId: 'ds-content-detail', targetNodeId: 'content-body', fieldMapping: [{ from: 'body', to: 'props.markdown' }] },
    { sourceId: 'ds-content-comments', targetNodeId: 'content-comments', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '帖子暂时无法加载' },
  releaseMeta: { createdBy: 'template:content-detail-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const DM_LIST_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'dm-list-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '私信',
    titleI18nKey: 'mini.lcTpl.dmList.title',
    route: { h5: '/dm-list-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'dm-list-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'dm-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'dm-header', componentType: 'page-header', componentVersion: '1.0.0',
          props: { title: '消息', titleI18nKey: 'mini.lcTxt.messages', showBack: false, rightText: '发起私信', rightTextI18nKey: 'mini.lcTxt.new-message', rightIcon: 'compose', bgColor: 'token:background', showBorder: true, height: 96 },
          style: {}, events: [{ event: 'tap', actionId: 'native-dm-new' }], visibleWhen: null,
        },
      ],
    },
    {
      id: 'dm-list-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        {
          id: 'dm-list', componentType: 'data-list', componentVersion: '1.0.0',
          props: {
            itemLayout: 'plain', showDivider: true, titleSize: 28, titleColor: 'token:text', titleWeight: 600,
            descriptionSize: 23, descriptionColor: 'token:text-tertiary',
            emptyText: '还没有私信，从主页或商品详情发起对话', emptyTextI18nKey: 'mini.lcTxt.no-messages-yet-start-a-chat-from-a',
          },
          style: {}, events: [{ event: 'tap', actionId: 'go-chat' }], visibleWhen: null,
        },
        { id: 'dm-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more', state: 'idle', sourceId: 'ds-dm-conversations' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'native-dm-new', actionType: 'native-business-action', config: { nativeActionKey: 'social:dm:new' } },
    {
      id: 'go-chat', actionType: 'navigate',
      config: { target: 'internal-page', pageKey: 'chat-lowcode', params: { conversationId: { type: 'item', value: 'id' }, targetUserId: { type: 'item', value: 'peerUserId' } } },
    },
  ],
  dataBindings: [
    { sourceId: 'ds-dm-conversations', targetNodeId: 'dm-list', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '消息列表暂时无法加载' },
  releaseMeta: { createdBy: 'template:dm-list-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const CHAT_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'chat-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '会话记录',
    titleI18nKey: 'mini.lcTpl.chat.title',
    route: { h5: '/chat-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'chat-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'chat-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'chat-header', componentType: 'page-header', componentVersion: '1.0.0',
          props: { title: '聊天', titleI18nKey: 'mini.lcTxt.chat', showBack: false, rightText: '消息列表', rightTextI18nKey: 'mini.lcTxt.message-list', rightIcon: 'chevron', bgColor: 'token:background', showBorder: true, height: 96 },
          style: {}, events: [{ event: 'tap', actionId: 'go-dm-list' }], visibleWhen: null,
        },
      ],
    },
    {
      id: 'chat-messages-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        {
          id: 'chat-messages', componentType: 'data-list', componentVersion: '1.0.0',
          props: { itemLayout: 'plain', showDivider: true, titleSize: 26, titleColor: 'token:text', descriptionSize: 22, descriptionColor: 'token:text-tertiary', emptyText: '还没有消息，去原生聊天页发出第一条', emptyTextI18nKey: 'mini.lcTxt.no-messages-yet-open-the-chat-page-to' },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'chat-footer-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' }, columns: undefined },
      nodes: [
        { id: 'chat-reply', componentType: 'button', componentVersion: '1.0.0', props: { label: '去回复', labelI18nKey: 'mini.lcTxt.reply', size: 'large', tone: 'primary' }, style: { marginTop: { value: 20, unit: 'rpx' } }, events: [{ event: 'tap', actionId: 'native-reply' }], visibleWhen: null },
        { id: 'chat-back', componentType: 'button', componentVersion: '1.0.0', props: { label: '消息列表', labelI18nKey: 'mini.lcTxt.message-list', size: 'medium', tone: 'ghost' }, style: { marginTop: { value: 20, unit: 'rpx' } }, events: [{ event: 'tap', actionId: 'go-dm-list' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'go-dm-list', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'dm-list-lowcode' } },
    { id: 'native-reply', actionType: 'native-business-action', config: { nativeActionKey: 'social:dm:open', params: { targetUserId: { type: 'route', value: 'targetUserId' } } } },
  ],
  dataBindings: [
    { sourceId: 'ds-dm-messages', targetNodeId: 'chat-messages', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '会话暂时无法加载' },
  releaseMeta: { createdBy: 'template:chat-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const SEARCH_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'search-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '搜索',
    titleI18nKey: 'mini.lcTpl.search.title',
    route: { h5: '/search-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'search-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'search-header-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'search-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '搜索', titleI18nKey: 'mini.lcTxt.search', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
        {
          id: 'search-input', componentType: 'form-input', componentVersion: '1.0.0',
          props: {
            fieldKey: 'q', type: 'text', placeholder: '搜索帖子、话题，输入即搜', placeholderI18nKey: 'mini.lcTxt.search-posts-and-topics-as-you-type', value: '',
            height: 88, radius: 12, fontSize: 28, borderWidth: 1,
            borderColor: 'token:border', bgColor: 'token:surface', textColor: 'token:text',
          },
          style: { marginLeft: { value: 24, unit: 'rpx' }, marginRight: { value: 24, unit: 'rpx' } },
          events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'search-list-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        {
          id: 'search-items', componentType: 'data-list', componentVersion: '1.0.0',
          props: {
            itemLayout: 'card', showDivider: true, titleSize: 30, titleColor: 'token:text', titleWeight: 700,
            descriptionSize: 24, descriptionColor: 'token:text-secondary',
            cardRadius: 16, cardPadding: 18, cardBackground: 'token:surface',
            emptyText: '输入关键词开始搜索', emptyTextI18nKey: 'mini.lcTxt.enter-a-keyword-to-search',
          },
          style: {}, events: [{ event: 'tap', actionId: 'go-content' }], visibleWhen: null,
        },
        { id: 'search-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more', sourceId: 'ds-search-contents' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'go-content', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'content-detail-lowcode', params: { id: { type: 'item', value: 'id' } } } },
  ],
  dataBindings: [
    { sourceId: 'ds-search-contents', targetNodeId: 'search-items', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '搜索暂时不可用' },
  releaseMeta: { createdBy: 'template:search-v1', createdAt: '2026-11-09T00:00:00Z' },
}

/**
 * 全站聚合搜索：一个输入框，三段独立分页。
 *
 * 三域契约参数名不同（内容 q / 用户 query / 商品 keyword），但页面只摆一个表单字段 q；
 * 数据源用 contextParam.queryParam 把它分别映射到三个契约参数名。三段各绑一个 data-list
 * 与一个 load-more，游标互不串；空关键词三个源都短路为空页，不会打出三条 400。
 */
const SEARCH_ALL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'search-all-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '全站搜索',
    titleI18nKey: 'mini.lcTpl.searchAll.title',
    route: { h5: '/search-all-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'search-all-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'search-all-header-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'search-all-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '全站搜索', titleI18nKey: 'mini.lcTxt.site-search', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
        {
          id: 'search-all-input', componentType: 'form-input', componentVersion: '1.0.0',
          props: {
            fieldKey: 'q', type: 'text', placeholder: '搜索帖子、同学、闲置，输入即搜', placeholderI18nKey: 'mini.lcTxt.search-posts-classmates-and-listings-as-you-type', value: '',
            height: 88, radius: 12, fontSize: 28, borderWidth: 1,
            borderColor: 'token:border', bgColor: 'token:surface', textColor: 'token:text',
          },
          style: { marginLeft: { value: 24, unit: 'rpx' }, marginRight: { value: 24, unit: 'rpx' } },
          events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'search-all-contents-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'search-all-contents-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '帖子', contentI18nKey: 'mini.lcTxt.posts', lines: 1 }, style: { fontSize: 30, fontWeight: 'bold' }, events: [], visibleWhen: null },
        {
          id: 'search-all-contents', componentType: 'data-list', componentVersion: '1.0.0',
          props: {
            itemLayout: 'card', showDivider: true, titleSize: 30, titleColor: 'token:text', titleWeight: 700,
            descriptionSize: 24, descriptionColor: 'token:text-secondary',
            cardRadius: 16, cardPadding: 18, cardBackground: 'token:surface',
            emptyText: '没有匹配的帖子', emptyTextI18nKey: 'mini.lcTxt.no-matching-posts',
          },
          style: {}, events: [{ event: 'tap', actionId: 'go-content' }], visibleWhen: null,
        },
        { id: 'search-all-contents-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多帖子', textI18nKey: 'mini.lcTxt.load-more-posts', exhaustedText: '没有更多帖子了', exhaustedTextI18nKey: 'mini.lcTxt.no-more-posts', sourceId: 'ds-search-contents' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'search-all-users-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'search-all-users-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '同学', contentI18nKey: 'mini.lcTxt.classmates', lines: 1 }, style: { fontSize: 30, fontWeight: 'bold' }, events: [], visibleWhen: null },
        {
          id: 'search-all-users', componentType: 'data-list', componentVersion: '1.0.0',
          props: {
            itemLayout: 'card', showDivider: true, titleSize: 30, titleColor: 'token:text', titleWeight: 700,
            descriptionSize: 24, descriptionColor: 'token:text-secondary',
            cardRadius: 16, cardPadding: 18, cardBackground: 'token:surface',
            emptyText: '没有匹配的同学', emptyTextI18nKey: 'mini.lcTxt.no-matching-classmates',
          },
          style: {}, events: [{ event: 'tap', actionId: 'go-user' }], visibleWhen: null,
        },
        { id: 'search-all-users-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多同学', textI18nKey: 'mini.lcTxt.load-more-classmates', exhaustedText: '没有更多同学了', exhaustedTextI18nKey: 'mini.lcTxt.no-more-classmates', sourceId: 'ds-search-users' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'search-all-goods-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'search-all-goods-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '闲置', contentI18nKey: 'mini.lcTxt.secondhand', lines: 1 }, style: { fontSize: 30, fontWeight: 'bold' }, events: [], visibleWhen: null },
        {
          id: 'search-all-goods', componentType: 'data-list', componentVersion: '1.0.0',
          props: {
            itemLayout: 'card', showDivider: true, titleSize: 30, titleColor: 'token:text', titleWeight: 700,
            descriptionSize: 24, descriptionColor: 'token:text-secondary',
            cardRadius: 16, cardPadding: 18, cardBackground: 'token:surface',
            emptyText: '没有匹配的闲置', emptyTextI18nKey: 'mini.lcTxt.no-matching-listings',
          },
          style: {}, events: [{ event: 'tap', actionId: 'go-goods' }], visibleWhen: null,
        },
        { id: 'search-all-goods-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多闲置', textI18nKey: 'mini.lcTxt.load-more-listings', exhaustedText: '没有更多闲置了', exhaustedTextI18nKey: 'mini.lcTxt.no-more-listings', sourceId: 'ds-search-goods' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'go-content', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'content-detail-lowcode', params: { id: { type: 'item', value: 'id' } } } },
    { id: 'go-user', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'user-profile', params: { userId: { type: 'item', value: 'userId' } } } },
    { id: 'go-goods', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'secondhand-order', params: { listingId: { type: 'item', value: 'id' } } } },
  ],
  dataBindings: [
    { sourceId: 'ds-search-contents', targetNodeId: 'search-all-contents', fieldMapping: [{ from: 'items', to: 'props.items' }] },
    { sourceId: 'ds-search-users', targetNodeId: 'search-all-users', fieldMapping: [{ from: 'items', to: 'props.items' }] },
    { sourceId: 'ds-search-goods', targetNodeId: 'search-all-goods', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '全站搜索暂时不可用' },
  releaseMeta: { createdBy: 'template:search-all-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const NOTIFICATIONS_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'notifications-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '通知',
    titleI18nKey: 'mini.lcTpl.notifications.title',
    route: { h5: '/notifications-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'notifications-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'notifications-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'notifications-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '通知', titleI18nKey: 'mini.lcTxt.notifications-2', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'notifications-list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'notifications-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: true, titleSize: 30, titleWeight: 600, descriptionSize: 24, descriptionColor: 'token:text-secondary', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', emptyText: '暂无通知，互动与系统提醒会出现在这里', emptyTextI18nKey: 'mini.lcTxt.no-notifications-yet-interactions-and-system-ale' }, style: {}, events: [], visibleWhen: null },
        { id: 'notifications-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more', state: 'idle', sourceId: 'ds-notifications' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'notifications-manage-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'notifications-manage', componentType: 'button', componentVersion: '1.0.0', props: { label: '在原生通知中心处理', labelI18nKey: 'mini.lcTxt.manage-in-notifications', size: 'large', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-notifications' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'open-native-notifications', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/notifications/index' } },
  ],
  dataBindings: [
    { sourceId: 'ds-notifications', targetNodeId: 'notifications-items', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '通知暂时无法加载' },
  releaseMeta: { createdBy: 'template:notifications-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const SETTINGS_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'settings-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '设置',
    titleI18nKey: 'mini.lcTpl.settings.title',
    route: { h5: '/settings-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'settings-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'settings-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'settings-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '设置', titleI18nKey: 'mini.lcTxt.settings', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'settings-notification-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'settings-notification', componentType: 'settings-notification', componentVersion: '1.0.0',
          props: {
            title: '通知与消息', titleI18nKey: 'mini.lcTxt.notifications-and-messages', description: '总开关、免打扰时段与按类型退订；保存即时生效。', descriptionI18nKey: 'mini.lcTxt.master-switch-quiet-hours-and-per-type-opt',
            showEntry: true, showKinds: true,
            bgColor: 'token:surface', borderColor: 'token:border', borderWidth: 1, radius: 16,
            textColor: 'token:text', hintColor: 'token:text-secondary', accentColor: 'token:primary',
            dividerColor: 'token:border', rowBgColor: '',
          },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'settings-privacy-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        {
          id: 'settings-dm-policy', componentType: 'radio-group', componentVersion: '1.0.0',
          props: {
            label: '谁可以给我发私信', labelI18nKey: 'mini.lcTxt.who-can-message-me', description: '不符合条件的用户在你的主页与帖子里看不到「私信」按钮。', descriptionI18nKey: 'mini.lcTxt.users-who-do-not-meet-the-criteria-will',
            fieldKey: 'directMessagePolicy', direction: 'vertical',
            options: [
              { value: 'EVERYONE', label: '所有人', labelI18nKey: 'mini.lcTxt.everyone', hint: '包括未登录访客之外的任何校园用户', hintI18nKey: 'mini.lcTxt.any-campus-user-except-signed-out-visitors' },
              { value: 'VERIFIED_ONLY', label: '仅认证用户', labelI18nKey: 'mini.lcTxt.verified-users-only', hint: '完成校园身份认证的用户', hintI18nKey: 'mini.lcTxt.users-who-completed-campus-verification' },
              { value: 'FOLLOWERS_ONLY', label: '仅我关注的人', labelI18nKey: 'mini.lcTxt.people-i-follow-only', hint: '你主动关注的人才能发起会话', hintI18nKey: 'mini.lcTxt.only-people-you-follow-can-start-a-conversation' },
              { value: 'NONE', label: '关闭私信', labelI18nKey: 'mini.lcTxt.messages-off', hint: '任何人都不显示私信入口', hintI18nKey: 'mini.lcTxt.no-message-entry-is-shown-to-anyone' },
            ],
            accentColor: 'token:primary', textColor: 'token:text', bgColor: 'token:surface',
            borderColor: 'token:border', borderWidth: 1, radius: 16,
            value: 'EVERYONE',
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'settings-show-following', componentType: 'switch-row', componentVersion: '1.0.0',
          props: {
            label: '展示我的关注列表', labelI18nKey: 'mini.lcTxt.show-my-following-list', description: '关闭后他人访问你的主页看不到你关注了谁；你自己的关注页不受影响。', descriptionI18nKey: 'mini.lcTxt.when-off-others-cannot-see-who-you-follow',
            fieldKey: 'showFollowingList', value: false,
            accentColor: 'token:primary', textColor: 'token:text', bgColor: 'token:surface',
            borderColor: 'token:border', borderWidth: 1, radius: 16,
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'settings-show-favorites', componentType: 'switch-row', componentVersion: '1.0.0',
          props: {
            label: '展示我的收藏夹', labelI18nKey: 'mini.lcTxt.show-my-favorites', description: '收藏夹当前没有对外查看入口，开启后也不会出现新的公开位置；保留此开关以同步服务端事实。', descriptionI18nKey: 'mini.lcTxt.favorites-has-no-public-entry-yet-so-enabling',
            fieldKey: 'showFavoritesList', value: false,
            accentColor: 'token:primary', textColor: 'token:text', bgColor: 'token:surface',
            borderColor: 'token:border', borderWidth: 1, radius: 16,
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'settings-show-wallet', componentType: 'switch-row', componentVersion: '1.0.0',
          props: {
            label: '在主页展示钱包入口', labelI18nKey: 'mini.lcTxt.show-wallet-entry-on-profile', description: '关闭后他人主页不再出现钱包入口，不影响你自己使用钱包。', descriptionI18nKey: 'mini.lcTxt.when-off-the-wallet-entry-disappears-from-your',
            fieldKey: 'showWalletEntry', value: true,
            accentColor: 'token:primary', textColor: 'token:text', bgColor: 'token:surface',
            borderColor: 'token:border', borderWidth: 1, radius: 16,
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'settings-search-indexing', componentType: 'switch-row', componentVersion: '1.0.0',
          props: {
            label: '允许通过昵称被搜索到', labelI18nKey: 'mini.lcTxt.allow-search-by-nickname', description: '关闭后你仍然可以用别人的昵称搜人，但别人搜不到你。', descriptionI18nKey: 'mini.lcTxt.when-off-you-can-still-search-others-by',
            fieldKey: 'allowSearchIndexing', value: true,
            accentColor: 'token:primary', textColor: 'token:text', bgColor: 'token:surface',
            borderColor: 'token:border', borderWidth: 1, radius: 16,
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'settings-campus-badge', componentType: 'switch-row', componentVersion: '1.0.0',
          props: {
            label: '展示校园认证标识', labelI18nKey: 'mini.lcTxt.show-campus-verification-badge', description: '关闭后主页不显示认证标识；认证状态本身不会被取消。', descriptionI18nKey: 'mini.lcTxt.when-off-the-badge-is-hidden-from-your',
            fieldKey: 'showCampusBadge', value: true,
            accentColor: 'token:primary', textColor: 'token:text', bgColor: 'token:surface',
            borderColor: 'token:border', borderWidth: 1, radius: 16,
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'settings-save-button', componentType: 'form-button', componentVersion: '1.0.0',
          props: {
            label: '保存隐私设置', labelI18nKey: 'mini.lcTxt.save-privacy-settings', bgColor: 'token:primary', textColor: '#ffffff', radius: 16, height: 88,
            fontSize: 30, fontWeight: '700',
          },
          style: { marginTop: { value: 12, unit: 'rpx' } },
          events: [{ event: 'tap', actionId: 'save-privacy-settings' }], visibleWhen: null,
        },
        {
          id: 'settings-save-notice', componentType: 'notice-bar', componentVersion: '1.0.0',
          props: { text: '保存后立即生效，并同步到服务端；换设备登录后仍按这里的设置执行。', textI18nKey: 'mini.lcTxt.changes-apply-immediately-and-sync-to-the-server', icon: '🔒', bgColor: 'token:surface', textColor: 'token:text-secondary' },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'settings-appearance-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'settings-appearance', componentType: 'settings-appearance', componentVersion: '1.0.0',
          props: {
            title: '外观与语言', titleI18nKey: 'mini.lcTxt.appearance-and-language', description: '语言、主题、字号只保存在本机，修改后立即生效。', descriptionI18nKey: 'mini.lcTxt.language-theme-and-text-size-are-stored-on',
            showLanguage: true, showTheme: true, showFont: true,
            bgColor: 'token:surface', borderColor: 'token:border', borderWidth: 1, radius: 16,
            textColor: 'token:text', hintColor: 'token:text-secondary', accentColor: 'token:primary',
            dividerColor: 'token:border', rowBgColor: '',
          },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'settings-consent-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'settings-consent', componentType: 'settings-consent', componentVersion: '1.0.0',
          props: {
            title: '协议同意记录', titleI18nKey: 'mini.lcTxt.consent-records', description: '当前必签协议与已同意版本；版本升级后可在这里重新同意。', descriptionI18nKey: 'mini.lcTxt.current-required-agreements-and-accepted-version',
            showHistory: true,
            bgColor: 'token:surface', borderColor: 'token:border', borderWidth: 1, radius: 16,
            textColor: 'token:text', hintColor: 'token:text-secondary', accentColor: 'token:primary',
            dividerColor: 'token:border', rowBgColor: '', actionBgColor: 'token:surface', actionTextColor: 'token:primary',
          },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'settings-account-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'settings-account', componentType: 'settings-account', componentVersion: '1.0.0',
          props: {
            title: '法律与账号', titleI18nKey: 'mini.lcTxt.legal-and-account', description: '用户协议、隐私政策、账号注销与退出登录。危险操作仍走二次确认。', descriptionI18nKey: 'mini.lcTxt.terms-privacy-policy-account-deletion-and-sign-o',
            showAgreements: true, showDeleteAccount: true, showLogout: true,
            bgColor: 'token:surface', borderColor: 'token:border', borderWidth: 1, radius: 16,
            textColor: 'token:text', hintColor: 'token:text-secondary', dangerColor: 'token:danger',
            dividerColor: 'token:border', rowBgColor: '', buttonBgColor: 'token:surface', buttonTextColor: 'token:danger',
          },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'save-privacy-settings', actionType: 'settings-save', config: { operationKey: 'profile-privacy' } },
  ],
  dataBindings: [
    { sourceId: 'ds-profile-privacy', targetNodeId: 'settings-dm-policy', fieldMapping: [{ from: 'directMessagePolicy', to: 'props.value' }] },
    { sourceId: 'ds-profile-privacy', targetNodeId: 'settings-show-following', fieldMapping: [{ from: 'showFollowingList', to: 'props.value' }] },
    { sourceId: 'ds-profile-privacy', targetNodeId: 'settings-show-favorites', fieldMapping: [{ from: 'showFavoritesList', to: 'props.value' }] },
    { sourceId: 'ds-profile-privacy', targetNodeId: 'settings-show-wallet', fieldMapping: [{ from: 'showWalletEntry', to: 'props.value' }] },
    { sourceId: 'ds-profile-privacy', targetNodeId: 'settings-search-indexing', fieldMapping: [{ from: 'allowSearchIndexing', to: 'props.value' }] },
    { sourceId: 'ds-profile-privacy', targetNodeId: 'settings-campus-badge', fieldMapping: [{ from: 'showCampusBadge', to: 'props.value' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '设置暂时无法加载' },
  releaseMeta: { createdBy: 'template:settings-v1', createdAt: '2026-11-10T00:00:00Z' },
}

const FAVORITES_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'favorites-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '我的收藏',
    titleI18nKey: 'mini.lcTpl.favorites.title',
    route: { h5: '/favorites-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'favorites-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'favorites-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'favorites-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '我的收藏', titleI18nKey: 'mini.lcTxt.my-favorites', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'favorites-list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'favorites-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: true, titleSize: 30, titleWeight: 600, descriptionSize: 24, descriptionColor: 'token:text-secondary', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', emptyText: '还没有收藏夹，在原生收藏页新建第一个', emptyTextI18nKey: 'mini.lcTxt.no-favorites-yet-create-the-first-one-in' }, style: {}, events: [], visibleWhen: null },
        { id: 'favorites-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more', state: 'idle', sourceId: 'ds-favorite-folders' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'favorites-manage-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'favorites-manage', componentType: 'button', componentVersion: '1.0.0', props: { label: '管理收藏夹', labelI18nKey: 'mini.lcTxt.manage-favorites', size: 'large', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-favorites' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'open-native-favorites', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/favorites/index' } },
  ],
  dataBindings: [
    { sourceId: 'ds-favorite-folders', targetNodeId: 'favorites-items', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '收藏夹暂时无法加载' },
  releaseMeta: { createdBy: 'template:favorites-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const ADDRESS_BOOK_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'address-book-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '地址簿',
    titleI18nKey: 'mini.lcTpl.addressBook.title',
    route: { h5: '/address-book-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'address-book-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'address-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'address-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '地址簿', titleI18nKey: 'mini.lcTxt.address-book', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'address-list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'address-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: true, titleSize: 30, titleWeight: 600, descriptionSize: 24, descriptionColor: 'token:text-secondary', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', emptyText: '还没有地址，新增后跑腿与二手自取可用', emptyTextI18nKey: 'mini.lcTxt.no-addresses-yet-add-one-to-use-errand' }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'address-empty-region',
      layout: { type: 'stack' },
      nodes: [
      ],
    },
    {
      id: 'address-manage-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'address-manage', componentType: 'button', componentVersion: '1.0.0', props: { label: '新增或管理地址', labelI18nKey: 'mini.lcTxt.add-or-manage-addresses', size: 'large', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-address-book' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'open-native-address-book', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/address-book/index' } },
  ],
  dataBindings: [
    { sourceId: 'ds-address-book', targetNodeId: 'address-items', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '地址簿暂时无法加载' },
  releaseMeta: { createdBy: 'template:address-book-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const TOPICS_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'topics-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '话题广场',
    titleI18nKey: 'mini.lcTpl.topics.title',
    route: { h5: '/topics-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'topics-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'topics-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'topics-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '话题广场', titleI18nKey: 'mini.lcTxt.topics', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'topics-list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'topics-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: true, titleSize: 30, titleWeight: 600, descriptionSize: 22, descriptionColor: 'token:text-tertiary', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', emptyText: '暂无话题，话题由管理侧维护，稍后再来', emptyTextI18nKey: 'mini.lcTxt.no-topics-yet-topics-are-managed-by-the' }, style: {}, events: [{ event: 'tap', actionId: 'go-topic-feed' }], visibleWhen: null },
        { id: 'topics-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more', state: 'idle', sourceId: 'ds-topics' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'go-topic-feed', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'topic-feed-lowcode', params: { topicId: { type: 'item', value: 'id' } } } },
  ],
  dataBindings: [
    { sourceId: 'ds-topics', targetNodeId: 'topics-items', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '话题广场暂时无法加载' },
  releaseMeta: { createdBy: 'template:topics-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const TOPIC_FEED_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'topic-feed-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '话题内容',
    titleI18nKey: 'mini.lcTpl.topicFeed.title',
    route: { h5: '/topic-feed-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'topic-feed-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'topic-feed-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'topic-feed-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '话题内容', titleI18nKey: 'mini.lcTxt.topic-feed', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'topic-feed-list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'topic-feed-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: false, titleSize: 30, titleWeight: 600, descriptionSize: 24, descriptionColor: 'token:text-secondary', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', emptyText: '话题下还没有内容，发布时带上该话题', emptyTextI18nKey: 'mini.lcTxt.no-posts-in-this-topic-yet-include-the' }, style: {}, events: [{ event: 'tap', actionId: 'go-content-detail' }], visibleWhen: null },
        { id: 'topic-feed-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more', state: 'idle', sourceId: 'ds-topic-feed' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'go-content-detail', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'content-detail-lowcode', params: { id: { type: 'item', value: 'id' } } } },
  ],
  dataBindings: [
    { sourceId: 'ds-topic-feed', targetNodeId: 'topic-feed-items', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '话题内容暂时无法加载' },
  releaseMeta: { createdBy: 'template:topic-feed-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const USER_PROFILE_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'user-profile-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '个人主页',
    titleI18nKey: 'mini.lcTpl.userProfilePublic.title',
    route: { h5: '/user-profile-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'user-profile-public-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'user-profile-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'user-profile-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '个人主页', titleI18nKey: 'mini.lcTxt.profile', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'user-profile-card-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'user-profile-card', componentType: 'user-card', componentVersion: '1.0.0',
          props: { name: '校园用户', nameI18nKey: 'mini.lcTxt.campus-user', isVerified: false, followStatus: '校园主页', followStatusI18nKey: 'mini.lcTxt.campus-profile', avatarSize: 120, nameSize: 34, padding: 24, bgColor: 'token:surface' },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'user-profile-contents-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'user-profile-contents-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '发布的帖子', contentI18nKey: 'mini.lcTxt.posts-2', lines: 1 }, style: { fontSize: 28, fontWeight: 'bold', marginTop: { value: 8, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'user-profile-contents', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: true, titleSize: 30, titleWeight: 600, descriptionSize: 24, descriptionColor: 'token:text-secondary', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', emptyText: 'TA 还没有发布内容', emptyTextI18nKey: 'mini.lcTxt.this-user-has-no-posts-yet' }, style: {}, events: [], visibleWhen: null },
        { id: 'user-profile-contents-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多帖子了', exhaustedTextI18nKey: 'mini.lcTxt.no-more-posts', state: 'idle', sourceId: 'ds-user-contents' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'user-profile-listings-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'user-profile-listings-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '在售闲置', contentI18nKey: 'mini.lcTxt.listings-for-sale', lines: 1 }, style: { fontSize: 28, fontWeight: 'bold', marginTop: { value: 8, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'user-profile-listings', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: true, titleSize: 30, titleWeight: 600, descriptionSize: 24, descriptionColor: 'token:text-secondary', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', emptyText: 'TA 还没有在售闲置', emptyTextI18nKey: 'mini.lcTxt.this-user-has-no-listings-yet' }, style: {}, events: [], visibleWhen: null },
        { id: 'user-profile-listings-more', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', textI18nKey: 'mini.lcTxt.load-more', exhaustedText: '没有更多闲置了', exhaustedTextI18nKey: 'mini.lcTxt.no-more-listings', state: 'idle', sourceId: 'ds-user-listings' }, style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
  ],
  dataBindings: [
    {
      sourceId: 'ds-user-profile',
      targetNodeId: 'user-profile-card',
      fieldMapping: [
        { from: 'handle', to: 'props.name' },
        { from: 'verified', to: 'props.isVerified' },
        { from: 'disabled', to: 'props.disabled' },
      ],
    },
    { sourceId: 'ds-user-contents', targetNodeId: 'user-profile-contents', fieldMapping: [{ from: 'items', to: 'props.items' }] },
    { sourceId: 'ds-user-listings', targetNodeId: 'user-profile-listings', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '个人主页暂时无法加载' },
  releaseMeta: { createdBy: 'template:user-profile-public-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const CONTENT_DETAIL_SHELL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'content-detail-shell',
  target: ['mini-program'],
  pageMeta: { title: '帖子详情运营位', titleI18nKey: 'mini.lcTpl.contentDetailShell.title', route: { miniProgram: '/v2/pages/content-detail/index' }, templateKey: 'content-detail-shell-v1' },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'content-detail-shell-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'content-detail-shell-notice', componentType: 'notice-bar', componentVersion: '1.0.0',
          props: { text: '公告：文明发言，友善交流。', textI18nKey: 'mini.lcTxt.notice-be-civil-and-kind', icon: '📢', bgColor: 'token:surface', textColor: 'token:text-secondary' },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '运营位暂时无法加载' },
  releaseMeta: { createdBy: 'template:content-detail-shell-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const DM_LIST_SHELL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'dm-list-shell',
  target: ['mini-program'],
  pageMeta: { title: '消息页头', titleI18nKey: 'mini.lcTpl.dmListShell.title', route: { miniProgram: '/v2/pages/dm-list/index' }, templateKey: 'dm-list-shell-v1' },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'dm-list-shell-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'dm-list-shell-header', componentType: 'page-header', componentVersion: '1.0.0',
          props: { title: '消息', titleI18nKey: 'mini.lcTxt.messages', showBack: false, rightText: '发起私信', rightTextI18nKey: 'mini.lcTxt.new-message', rightIcon: 'compose', bgColor: 'token:background', showBorder: true, height: 96 },
          style: {}, events: [{ event: 'tap', actionId: 'shell-dm-new' }], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [
    { id: 'shell-dm-new', actionType: 'native-business-action', config: { nativeActionKey: 'social:dm:new' } },
  ],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '页头暂时无法加载' },
  releaseMeta: { createdBy: 'template:dm-list-shell-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const CHAT_SHELL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'chat-shell',
  target: ['mini-program'],
  pageMeta: { title: '聊天运营位', titleI18nKey: 'mini.lcTpl.chatShell.title', route: { miniProgram: '/v2/pages/chat/index' }, templateKey: 'chat-shell-v1' },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'chat-shell-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'chat-shell-notice', componentType: 'notice-bar', componentVersion: '1.0.0',
          props: { text: '安全提示：涉及转账请务必核实身份。', textI18nKey: 'mini.lcTxt.safety-tip-always-verify-identity-before-any-tra', icon: '🛡️', bgColor: 'token:surface', textColor: 'token:text-secondary' },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '运营位暂时无法加载' },
  releaseMeta: { createdBy: 'template:chat-shell-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const SEARCH_SHELL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'search-shell',
  target: ['mini-program'],
  pageMeta: { title: '搜索页提示位', titleI18nKey: 'mini.lcTpl.searchShell.title', route: { miniProgram: '/v2/pages-trade/search/index' }, templateKey: 'search-shell-v1' },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'search-shell-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'search-shell-notice', componentType: 'notice-bar', componentVersion: '1.0.0',
          props: { text: '搜索支持内容、用户、闲置三个维度；结果页可继续筛选。', textI18nKey: 'mini.lcTxt.search-covers-posts-users-and-listings-refine-fu', icon: '🔎', bgColor: 'token:surface', textColor: 'token:text-secondary' },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '搜索页提示位暂时无法加载' },
  releaseMeta: { createdBy: 'template:search-shell-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const USER_PROFILE_SHELL_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'user-profile-shell',
  target: ['mini-program'],
  pageMeta: { title: '个人主页运营位', titleI18nKey: 'mini.lcTpl.userProfileShell.title', route: { miniProgram: '/v2/pages/user-profile/index' }, templateKey: 'user-profile-shell-v1' },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'user-profile-shell-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'user-profile-shell-notice', componentType: 'notice-bar', componentVersion: '1.0.0',
          props: { text: '资料由本人维护；如发现冒用请点右上角举报。', textI18nKey: 'mini.lcTxt.this-profile-is-maintained-by-the-user-report', icon: '👤', bgColor: 'token:surface', textColor: 'token:text-secondary' },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '个人主页运营位暂时无法加载' },
  releaseMeta: { createdBy: 'template:user-profile-shell-v1', createdAt: '2026-11-09T00:00:00Z' },
}

const WALLET_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'wallet-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '钱包',
    titleI18nKey: 'mini.lcTpl.wallet.title',
    route: { h5: '/wallet-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'wallet-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'wallet-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'wallet-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '钱包', titleI18nKey: 'mini.lcTxt.wallet-page-title', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'wallet-ledger-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'wallet-ledger', componentType: 'wallet-ledger-list', componentVersion: '1.0.0',
          props: {
            title: '账单', titleI18nKey: 'mini.lcTxt.wallet-ledger-title',
            emptyText: '暂无账单', emptyTextI18nKey: 'mini.lcTxt.wallet-ledger-empty',
            showAccount: true, showBalance: true,
            titleSize: 30, titleColor: 'token:text', categorySize: 22, categoryColor: 'token:text-secondary',
            amountSize: 30, amountColor: 'token:text', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface',
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'wallet-ledger-more', componentType: 'load-more', componentVersion: '1.0.0',
          props: {
            text: '加载更多', textI18nKey: 'mini.lcTxt.load-more',
            exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more',
            state: 'idle', sourceId: 'ds-wallet-ledger',
          },
          style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'wallet-actions-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        {
          id: 'wallet-withdraw', componentType: 'button', componentVersion: '1.0.0',
          // onMissing:'hide' 与原生钱包 catch 分支同口径：能力取数失败/未返回就不渲染入口；
          // 静态 disabled=true 只是二次兜底，能力接口返回 disabled=false 才显形并解除禁用。
          props: { label: '提现', labelI18nKey: 'mini.lcTxt.wallet-withdraw', size: 'large', tone: 'primary', disabled: true },
          style: {}, events: [{ event: 'tap', actionId: 'open-native-withdraw' }],
          visibleWhen: { fieldPath: 'disabled', operator: 'eq', value: false, onMissing: 'hide' },
        },
        { id: 'wallet-topup', componentType: 'button', componentVersion: '1.0.0', props: { label: '充值', labelI18nKey: 'mini.lcTxt.wallet-topup', size: 'large', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-wallet' }], visibleWhen: null },
        { id: 'wallet-withdrawals', componentType: 'button', componentVersion: '1.0.0', props: { label: '提现记录', labelI18nKey: 'mini.lcTxt.wallet-withdrawals', size: 'large', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-withdrawals' }], visibleWhen: null },
        { id: 'wallet-payments', componentType: 'button', componentVersion: '1.0.0', props: { label: '支付记录', labelI18nKey: 'mini.lcTxt.wallet-payments', size: 'large', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-payments' }], visibleWhen: null },
        { id: 'wallet-help', componentType: 'button', componentVersion: '1.0.0', props: { label: '帮助与客服', labelI18nKey: 'mini.lcTxt.help-and-customer-service', size: 'large', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'open-help' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'open-native-wallet', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/wallet/index' } },
    { id: 'open-native-withdraw', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/wallet-withdraw/index' } },
    { id: 'open-native-withdrawals', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/withdrawals/index' } },
    { id: 'open-native-payments', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/payments/index' } },
    { id: 'open-help', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/help/index' } },
  ],
  dataBindings: [
    { sourceId: 'ds-wallet', targetNodeId: 'wallet-ledger', fieldMapping: [{ from: 'availableAmountMinor', to: 'props.availableAmountMinor' }, { from: 'frozenAmountMinor', to: 'props.frozenAmountMinor' }, { from: 'currency', to: 'props.currency' }] },
    { sourceId: 'ds-wallet-ledger', targetNodeId: 'wallet-ledger', fieldMapping: [{ from: 'items', to: 'props.items' }] },
    { sourceId: 'ds-withdrawal-capability', targetNodeId: 'wallet-withdraw', fieldMapping: [{ from: 'disabled', to: 'props.disabled' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '钱包暂时无法加载' },
  releaseMeta: { createdBy: 'template:wallet-v1', createdAt: '2026-11-11T00:00:00Z' },
}

const INVITE_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'invite-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '邀请同学',
    titleI18nKey: 'mini.lcTpl.invite.title',
    route: { h5: '/invite-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'invite-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'invite-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'invite-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '邀请同学', titleI18nKey: 'mini.lcTxt.invite-page-title', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'invite-tier-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'invite-tier', componentType: 'invite-tier-list', componentVersion: '1.0.0',
          props: {
            title: '邀请阶梯奖励', titleI18nKey: 'mini.lcTxt.invite-tier-title',
            emptyText: '邀请信息加载失败', emptyTextI18nKey: 'mini.lcTxt.invite-load-failed',
            showCode: true, showStats: true, showTiers: true,
            titleSize: 30, titleColor: 'token:text', metaSize: 22, contentSize: 24,
            codeSize: 32, cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface',
          },
          style: {}, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'invite-action-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'invite-redeem', componentType: 'button', componentVersion: '1.0.0', props: { label: '兑换邀请码', labelI18nKey: 'mini.lcTxt.invite-redeem', size: 'large', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-invite' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'open-native-invite', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/invite/index' } },
  ],
  dataBindings: [
    {
      sourceId: 'ds-invite-summary', targetNodeId: 'invite-tier',
      fieldMapping: [
        { from: 'code', to: 'props.code' },
        { from: 'invitedCount', to: 'props.invitedCount' },
        { from: 'pointsEarned', to: 'props.pointsEarned' },
        { from: 'tiers', to: 'props.tiers' },
      ],
    },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '邀请信息暂时无法加载' },
  releaseMeta: { createdBy: 'template:invite-v1', createdAt: '2026-11-11T00:00:00Z' },
}

const FEEDBACK_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'feedback-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '我的反馈',
    titleI18nKey: 'mini.lcTpl.feedback.title',
    route: { h5: '/feedback-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'feedback-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'feedback-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'feedback-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '我的反馈', titleI18nKey: 'mini.lcTxt.feedback-page-title', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'feedback-list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'feedback-thread', componentType: 'feedback-thread-list', componentVersion: '1.0.0',
          props: {
            title: '反馈记录', titleI18nKey: 'mini.lcTxt.feedback-history-title',
            emptyText: '还没有提交过反馈', emptyTextI18nKey: 'mini.lcTxt.feedback-empty',
            replyLabel: '客服回复', replyLabelI18nKey: 'mini.lcTxt.feedback-reply-label',
            noReplyText: '暂无回复', noReplyTextI18nKey: 'mini.lcTxt.feedback-no-reply',
            titleSize: 30, titleColor: 'token:text', metaSize: 22, contentSize: 24, contentColor: 'token:text',
            cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface', replyBackground: 'token:background',
          },
          style: {}, events: [], visibleWhen: null,
        },
        {
          id: 'feedback-thread-more', componentType: 'load-more', componentVersion: '1.0.0',
          props: {
            text: '加载更多', textI18nKey: 'mini.lcTxt.load-more',
            exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more',
            state: 'idle', sourceId: 'ds-feedback-list',
          },
          style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'feedback-action-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'feedback-submit', componentType: 'button', componentVersion: '1.0.0', props: { label: '提交反馈', labelI18nKey: 'mini.lcTxt.feedback-submit', size: 'large', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-feedback' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    { id: 'open-native-feedback', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/feedback/index' } },
  ],
  dataBindings: [
    { sourceId: 'ds-feedback-list', targetNodeId: 'feedback-thread', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '反馈记录暂时无法加载' },
  releaseMeta: { createdBy: 'template:feedback-v1', createdAt: '2026-11-11T00:00:00Z' },
}

/**
 * 帮助页整页模板（2026-11-11，第 27 套）。
 *
 * FAQ 内容不是另抄一份：`help-faq-list` 默认读端内与原生帮助页同源的 12 条 q/a 键，
 * 因此模板只负责“标题 / 搜索 / 分类 / 手风琴 / 提问”的排版与样式，不承担文案维护。
 * “提问”走 `open-feedback-about`：把条目里的 question/category 作为原生反馈页的
 * `?category=&body=` 预填参数（该路由白名单本轮已补这两个参数）。
 * 微信客服二维码仍只在原生帮助页内展示：它要先拿 mediaId 再换签短时效 URL，
 * 低代码没有对应的媒体组件，不在这里造一个渲染不出图的空入口。
 */
const HELP_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'help-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '帮助与客服',
    titleI18nKey: 'mini.lcTpl.help.title',
    route: { h5: '/help-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'help-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'help-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'help-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '帮助与客服', titleI18nKey: 'mini.lcTxt.help-page-title', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'help-faq-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'help-faq', componentType: 'help-faq-list', componentVersion: '1.0.0',
          props: {
            title: '常见问题', titleI18nKey: 'mini.lcTxt.help-faq-title',
            searchPlaceholder: '搜索问题', searchPlaceholderI18nKey: 'mini.lcTxt.help-search-placeholder',
            emptyText: '没有找到相关问题', emptyTextI18nKey: 'mini.lcTxt.help-empty',
            askLabel: '就这个问题提问', askLabelI18nKey: 'mini.lcTxt.help-ask-this',
            showSearch: true, showCategories: true, showAsk: true,
            titleSize: 30, titleColor: 'token:text',
            searchHeight: 84, searchBackground: 'token:background', searchBorderWidth: 0, searchRadius: 42,
            chipBackground: 'token:surface', chipColor: 'token:text-secondary', chipActiveBackground: 'token:primary', chipActiveColor: 'token:background',
            chipRadius: 24,
            questionSize: 28, questionColor: 'token:text', answerSize: 25, answerColor: 'token:text-secondary',
            cardBackground: 'token:surface', cardBorderWidth: 0, cardRadius: 16, cardPadding: 24,
          },
          style: {}, events: [{ event: 'tap', actionId: 'open-feedback-about' }], visibleWhen: null,
        },
      ],
    },
    {
      id: 'help-action-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'help-submit-ticket', componentType: 'button', componentVersion: '1.0.0', props: { label: '提交反馈', labelI18nKey: 'mini.lcTxt.feedback-submit', size: 'large', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-feedback' }], visibleWhen: null },
        { id: 'help-native-service', componentType: 'button', componentVersion: '1.0.0', props: { label: '联系客服', labelI18nKey: 'mini.lcTxt.contact-support', size: 'large', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-help' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    {
      id: 'open-feedback-about', actionType: 'navigate',
      config: {
        target: 'mini-program-route', route: '/v2/pages/feedback/index',
        params: { category: { type: 'item', value: 'category' }, body: { type: 'item', value: 'question' } },
      },
    },
    { id: 'open-native-feedback', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/feedback/index' } },
    { id: 'open-native-help', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/help/index' } },
  ],
  dataBindings: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '帮助内容暂时无法加载' },
  releaseMeta: { createdBy: 'template:help-v1', createdAt: '2026-11-11T00:00:00Z' },
}

/**
 * 跑腿订单整页模板（2026-11-11，第 28 套）。
 *
 * 只做“我发布的 / 我接的”只读列表：`ds-errand-orders` 是真实 GET /api/v2/errand/orders，
 * role 从路由参数进入（缺省服务端按 PUBLISHER）。卡片展示 11 值状态、服务类型、悬赏、
 * 骑手净额、取送点、物品、要求送达时间和双方 handle，逐项来自契约，不是端上拼的假数据。
 *
 * 接单、取货、送达、收货码、取消、争议、转单、证据墙、联系方式、定位、接单广场
 * 全部仍在原生页：模板只给“打开原生详情”和“发布跑腿”两条真实入口。
 * 原生详情的 query 是 `?id=`，所以 `errand-order` 路由白名单本轮从从未被消费的
 * `orderNo` 改成 `id|role`——否则卡片点进去会被 NAV_PARAM_NOT_ALLOWED 拒掉。
 */
/**
 * 二手订单整页模板（2026-11-11，第 29 套）。
 *
 * 只做「我买的 / 我卖的」只读列表：`ds-secondhand-orders` 是真实
 * GET /api/v2/secondhand/orders，role/state 从路由参数进入（缺省服务端按 BUYER）。
 * 卡片展示 9 值状态、商品标题、订单号、双方 handle、金额与退款、交付方式与运单号、
 * 担保放款、时间线、自取地点、买家/发货留言、关联跑腿单号与仲裁态，逐项来自契约。
 *
 * 支付、发货、确认收货、退款申请/同意/拒绝/撤销、退货、完成放款、仲裁立案/举证
 * 全部仍在原生页：模板只给「打开原生订单详情」一条真实入口。
 * 原生页支持 `?id=` 直达订单详情（`?listingId=` 才是商品视图），所以
 * `secondhand-order` 路由白名单本轮补 `id`——否则卡片点进去会被
 * NAV_PARAM_NOT_ALLOWED 拒掉。
 */
const RIDER_ONBOARDING_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'rider-onboarding-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '骑手入驻',
    titleI18nKey: 'mini.lcTpl.riderOnboarding.title',
    route: { h5: '/rider-onboarding-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'rider-onboarding-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'rider-onboarding-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'rider-onboarding-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '骑手入驻', titleI18nKey: 'mini.lcTxt.rider-onboarding-page-title', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'rider-onboarding-body-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'rider-onboarding', componentType: 'rider-onboarding-card', componentVersion: '1.0.0',
          props: {
            title: '骑手入驻', titleI18nKey: 'mini.lcTxt.rider-onboarding-page-title',
            emptyText: '还没有骑手档案', emptyTextI18nKey: 'mini.lcTxt.rider-onboarding-empty',
            openLabel: '去入驻页处理', openLabelI18nKey: 'mini.lcTxt.rider-onboarding-open',
            showTitle: true, showEligibility: true, showProfile: true, showEarnings: true,
            showDocuments: true, showTimes: true,
            titleSize: 30, titleColor: 'token:text', cardBackground: 'token:surface',
            cardBorderWidth: 0, cardRadius: 16, cardPadding: 24,
            metaSize: 25, metaColor: 'token:text-secondary',
          },
          style: {}, events: [{ event: 'tap', actionId: 'open-onboarding-native' }], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    {
      id: 'open-onboarding-native', actionType: 'navigate',
      config: { target: 'mini-program-route', route: '/v2/pages-trade/rider-onboarding/index' },
    },
  ],
  dataBindings: [
    {
      sourceId: 'ds-rider-profile', targetNodeId: 'rider-onboarding',
      fieldMapping: [
        { from: 'state', to: 'props.state' },
        { from: 'online', to: 'props.online' },
        { from: 'serviceAreas', to: 'props.serviceAreas' },
        { from: 'completedCount', to: 'props.completedCount' },
        { from: 'updatedAt', to: 'props.updatedAt' },
      ],
    },
    {
      sourceId: 'ds-rider-eligibility', targetNodeId: 'rider-onboarding',
      fieldMapping: [
        { from: 'eligible', to: 'props.eligible' },
        { from: 'reasons', to: 'props.reasons' },
        { from: 'requiredDocuments', to: 'props.requiredDocuments' },
        { from: 'submittedDocuments', to: 'props.submittedDocuments' },
        { from: 'deniedReason', to: 'props.deniedReason' },
        { from: 'evaluatedAt', to: 'props.evaluatedAt' },
      ],
    },
    {
      sourceId: 'ds-rider-earnings', targetNodeId: 'rider-onboarding',
      fieldMapping: [
        { from: 'today', to: 'props.today' },
        { from: 'week', to: 'props.week' },
        { from: 'month', to: 'props.month' },
      ],
    },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '骑手入驻信息暂时无法加载' },
  releaseMeta: { createdBy: 'template-team', createdAt: '2026-11-11T00:00:00Z' },
}

const SECONDHAND_ORDER_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'secondhand-order-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '我的二手订单',
    titleI18nKey: 'mini.lcTpl.secondhandOrder.title',
    route: { h5: '/secondhand-order-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'secondhand-order-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'secondhand-order-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'secondhand-order-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '我的二手订单', titleI18nKey: 'mini.lcTxt.secondhand-order-page-title', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'secondhand-order-role-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'secondhand-order-roles',
          componentType: 'row', componentVersion: '1.0.0',
          props: { gap: 16, justify: 'start', wrap: false },
          style: { paddingLeft: { value: 24, unit: 'rpx' }, paddingRight: { value: 24, unit: 'rpx' }, paddingTop: { value: 12, unit: 'rpx' }, paddingBottom: { value: 12, unit: 'rpx' } },
          events: [], visibleWhen: null,
          nodes: [
            { id: 'secondhand-order-buyer-tab', componentType: 'button', componentVersion: '1.0.0', props: { label: '我买的', labelI18nKey: 'mini.lcTxt.secondhand-order-buy', size: 'small', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'switch-buyer' }], visibleWhen: null },
            { id: 'secondhand-order-seller-tab', componentType: 'button', componentVersion: '1.0.0', props: { label: '我卖的', labelI18nKey: 'mini.lcTxt.secondhand-order-sell', size: 'small', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'switch-seller' }], visibleWhen: null },
          ],
        },
      ],
    },
    {
      id: 'secondhand-order-entry-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'secondhand-order-entries',
          componentType: 'row', componentVersion: '1.0.0',
          props: { gap: 16, justify: 'start', wrap: false },
          style: { paddingLeft: { value: 24, unit: 'rpx' }, paddingRight: { value: 24, unit: 'rpx' }, paddingTop: { value: 0, unit: 'rpx' }, paddingBottom: { value: 12, unit: 'rpx' } },
          events: [], visibleWhen: null,
          nodes: [
            { id: 'secondhand-order-discover', componentType: 'button', componentVersion: '1.0.0', props: { label: '闲置市场', labelI18nKey: 'mini.lcTxt.secondhand-order-discover', size: 'small', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-discover' }], visibleWhen: null },
            { id: 'secondhand-order-mine', componentType: 'button', componentVersion: '1.0.0', props: { label: '我的在售', labelI18nKey: 'mini.lcTxt.secondhand-order-mine', size: 'small', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-mine' }], visibleWhen: null },
          ],
        },
      ],
    },
    {
      id: 'secondhand-order-list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'secondhand-orders', componentType: 'secondhand-order-card', componentVersion: '1.0.0',
          props: {
            titleI18nKey: 'mini.lcTxt.secondhand-order-page-title',
            emptyText: '暂无二手订单', emptyTextI18nKey: 'mini.lcTxt.secondhand-order-empty',
            openLabel: '查看并处理', openLabelI18nKey: 'mini.lcTxt.secondhand-order-open',
            showTitle: true, showOrderNo: true, showCounterparty: true, showAmount: true,
            showRefund: true, showDelivery: true, showEscrow: true, showTimes: true,
            showPickup: true, showArbitration: true, showErrand: true, showRemark: true,
            subjectSize: 30, titleSize: 30, titleColor: 'token:text',
            cardBackground: 'token:surface', cardBorderWidth: 0, cardRadius: 16, cardPadding: 24,
            stateSize: 24, stateColor: 'token:text', stateBackground: 'token:background', stateRadius: 24,
            metaSize: 25, metaColor: 'token:text-secondary',
            amountSize: 34, amountColor: 'token:text',
          },
          style: {}, events: [{ event: 'tap', actionId: 'open-order-native' }], visibleWhen: null,
        },
        {
          id: 'secondhand-order-more', componentType: 'load-more', componentVersion: '1.0.0',
          props: {
            text: '加载更多', textI18nKey: 'mini.lcTxt.load-more',
            exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more',
            state: 'idle', sourceId: 'ds-secondhand-orders',
          },
          style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null,
        },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    {
      id: 'switch-buyer', actionType: 'navigate',
      config: {
        target: 'internal-page', pageKey: 'secondhand-order-lowcode',
        params: { role: { type: 'literal', value: 'BUYER' } },
      },
    },
    {
      id: 'switch-seller', actionType: 'navigate',
      config: {
        target: 'internal-page', pageKey: 'secondhand-order-lowcode',
        params: { role: { type: 'literal', value: 'SELLER' } },
      },
    },
    {
      id: 'open-order-native', actionType: 'navigate',
      config: {
        target: 'mini-program-route', route: '/v2/pages-trade/secondhand-order/index',
        params: { id: { type: 'item', value: 'id' } },
      },
    },
    {
      id: 'open-native-discover', actionType: 'navigate',
      config: {
        target: 'mini-program-route', route: '/v2/pages-trade/secondhand-order/index',
        params: { tab: { type: 'literal', value: 'DISCOVER' } },
      },
    },
    {
      id: 'open-native-mine', actionType: 'navigate',
      config: {
        target: 'mini-program-route', route: '/v2/pages-trade/secondhand-order/index',
        params: { tab: { type: 'literal', value: 'MINE' } },
      },
    },
  ],
  dataBindings: [
    { sourceId: 'ds-secondhand-orders', targetNodeId: 'secondhand-orders', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '二手订单暂时无法加载' },
  releaseMeta: { createdBy: 'template-team', createdAt: '2026-11-11T00:00:00Z' },
}

const ERRAND_ORDER_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'errand-order-lowcode',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '我的跑腿订单',
    titleI18nKey: 'mini.lcTpl.errandOrder.title',
    route: { h5: '/errand-order-lowcode', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'errand-order-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'errand-order-header-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        { id: 'errand-order-header', componentType: 'page-header', componentVersion: '1.0.0', props: { title: '我的跑腿订单', titleI18nKey: 'mini.lcTxt.errand-order-page-title', showBack: true, bgColor: 'token:background', showBorder: true, height: 96 }, style: {}, events: [{ event: 'tap', actionId: 'page-back' }], visibleWhen: null },
      ],
    },
    {
      id: 'errand-order-role-region',
      layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
      nodes: [
        {
          id: 'errand-order-roles',
          componentType: 'row', componentVersion: '1.0.0',
          props: { gap: 16, justify: 'start', wrap: false },
          style: { paddingLeft: { value: 24, unit: 'rpx' }, paddingRight: { value: 24, unit: 'rpx' }, paddingTop: { value: 12, unit: 'rpx' }, paddingBottom: { value: 12, unit: 'rpx' } },
          events: [], visibleWhen: null,
          nodes: [
            { id: 'errand-order-publisher-tab', componentType: 'button', componentVersion: '1.0.0', props: { label: '我发布的', labelI18nKey: 'mini.lcTxt.errand-order-published', size: 'small', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'switch-publisher' }], visibleWhen: null },
            { id: 'errand-order-rider-tab', componentType: 'button', componentVersion: '1.0.0', props: { label: '我接的', labelI18nKey: 'mini.lcTxt.errand-order-accepted', size: 'small', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'switch-rider' }], visibleWhen: null },
          ],
        },
      ],
    },
    {
      id: 'errand-order-list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'errand-orders', componentType: 'errand-order-card', componentVersion: '1.0.0',
          props: {
            title: '订单', titleI18nKey: 'mini.lcTxt.errand-order-page-title',
            emptyText: '暂无跑腿订单', emptyTextI18nKey: 'mini.lcTxt.errand-order-empty',
            openLabel: '查看并处理', openLabelI18nKey: 'mini.lcTxt.errand-order-open',
            showTitle: true, showRiderNet: true, showLocations: true, showItem: true,
            showExpected: true, showCreated: true, showParties: true,
            titleSize: 30, titleColor: 'token:text',
            cardBackground: 'token:surface', cardBorderWidth: 0, cardRadius: 16, cardPadding: 24,
            stateSize: 24, stateColor: 'token:text', stateBackground: 'token:background', stateRadius: 24,
            metaSize: 25, metaColor: 'token:text-secondary',
            amountSize: 34, amountColor: 'token:text',
          },
          style: {}, events: [{ event: 'tap', actionId: 'open-order-detail' }], visibleWhen: null,
        },
        {
          id: 'errand-order-more', componentType: 'load-more', componentVersion: '1.0.0',
          props: {
            text: '加载更多', textI18nKey: 'mini.lcTxt.load-more',
            exhaustedText: '没有更多了', exhaustedTextI18nKey: 'mini.lcTxt.no-more',
            state: 'idle', sourceId: 'ds-errand-orders',
          },
          style: { marginTop: { value: 12, unit: 'rpx' } }, events: [], visibleWhen: null,
        },
      ],
    },
    {
      id: 'errand-order-action-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'errand-publish', componentType: 'button', componentVersion: '1.0.0', props: { label: '发布跑腿', labelI18nKey: 'mini.lcTxt.errand-order-publish', size: 'large', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-publish' }], visibleWhen: null },
        { id: 'errand-open-board', componentType: 'button', componentVersion: '1.0.0', props: { label: '接单广场', labelI18nKey: 'mini.lcTxt.errand-order-board', size: 'large', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'open-native-board' }], visibleWhen: null },
      ],
    },
  ],
  actions: [
    { id: 'page-back', actionType: 'back', config: {} },
    {
      id: 'switch-publisher', actionType: 'navigate',
      config: {
        target: 'internal-page', pageKey: 'errand-order-lowcode',
        params: { role: { type: 'literal', value: 'PUBLISHER' } },
      },
    },
    {
      id: 'switch-rider', actionType: 'navigate',
      config: {
        target: 'internal-page', pageKey: 'errand-order-lowcode',
        params: { role: { type: 'literal', value: 'RIDER' } },
      },
    },
    {
      id: 'open-order-detail', actionType: 'navigate',
      config: {
        target: 'mini-program-route', route: '/v2/pages-trade/errand-order/index',
        params: { id: { type: 'item', value: 'id' } },
      },
    },
    { id: 'open-native-publish', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/errand-publish/index' } },
    {
      id: 'open-native-board', actionType: 'navigate',
      config: {
        target: 'mini-program-route', route: '/v2/pages-trade/errand-order/index',
        params: { tab: { type: 'literal', value: 'OPEN' } },
      },
    },
  ],
  dataBindings: [
    { sourceId: 'ds-errand-orders', targetNodeId: 'errand-orders', fieldMapping: [{ from: 'items', to: 'props.items' }] },
  ],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '跑腿订单暂时无法加载' },
  releaseMeta: { createdBy: 'template:errand-order-v1', createdAt: '2026-11-11T00:00:00Z' },
}

/**
 * P2 原生页顶部运营位壳：只替换页面顶部公告，业务芯（余额/订单/工单/审核）保持原生。
 * 壳未发布时 `LowcodeShell` 渲染空插槽，页面与接线前逐像素一致；发布后即时接管。
 */
function topNoticeShellSchema(opts: {
  pageKey: string
  templateKey: string
  title: string
  titleI18nKey: string
  miniProgram: string
  text: string
  textI18nKey: string
  icon: string
}): LowcodePageSchemaV3 {
  return {
    schemaVersion: '3.0',
    pageKey: opts.pageKey,
    target: ['mini-program'],
    pageMeta: { title: opts.title, titleI18nKey: opts.titleI18nKey, route: { miniProgram: opts.miniProgram }, templateKey: opts.templateKey },
    themeRef: THEME_CAMPUS,
    regions: [
      {
        id: `${opts.pageKey}-region`,
        layout: { type: 'stack', gap: { value: 0, unit: 'rpx' } },
        nodes: [
          {
            id: `${opts.pageKey}-notice`, componentType: 'notice-bar', componentVersion: '1.0.0',
            props: {
              text: opts.text,
              textI18nKey: opts.textI18nKey,
              icon: opts.icon,
              bgColor: 'token:surface',
              textColor: 'token:text-secondary',
            },
            style: {}, events: [], visibleWhen: null,
          },
        ],
      },
    ],
    actions: [],
    dataBindings: [],
    compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
    fallback: { mode: 'page-safe-fallback', message: '页面提示位暂时无法加载' },
    releaseMeta: { createdBy: `template:${opts.templateKey}`, createdAt: '2026-11-09T00:00:00Z' },
  }
}

const WALLET_SHELL_SCHEMA = topNoticeShellSchema({
  pageKey: 'wallet-shell',
  templateKey: 'wallet-shell-v1',
  title: '钱包·顶部提示位',
  titleI18nKey: 'mini.lcTpl.walletShell.title',
  miniProgram: '/v2/pages-trade/wallet/index',
  text: '充值/提现异常时请先查看账单，不要重复提交；可在「帮助与客服」联系人工。',
  textI18nKey: 'mini.lcShell.walletNotice',
  icon: '💰',
})

const INVITE_SHELL_SCHEMA = topNoticeShellSchema({
  pageKey: 'invite-shell',
  templateKey: 'invite-shell-v1',
  title: '邀请·顶部提示位',
  titleI18nKey: 'mini.lcTpl.inviteShell.title',
  miniProgram: '/v2/pages-trade/invite/index',
  text: '邀请奖励以被邀请人完成首单为准；同一设备/账号重复注册不计入。',
  textI18nKey: 'mini.lcShell.inviteNotice',
  icon: '🎁',
})

const FEEDBACK_SHELL_SCHEMA = topNoticeShellSchema({
  pageKey: 'feedback-shell',
  templateKey: 'feedback-shell-v1',
  title: '反馈·顶部提示位',
  titleI18nKey: 'mini.lcTpl.feedbackShell.title',
  miniProgram: '/v2/pages/feedback/index',
  text: '提交后可在本页查看处理进度；紧急问题请走「帮助与客服」。',
  textI18nKey: 'mini.lcShell.feedbackNotice',
  icon: '📝',
})

const HELP_SHELL_SCHEMA = topNoticeShellSchema({
  pageKey: 'help-shell',
  templateKey: 'help-shell-v1',
  title: '帮助·顶部提示位',
  titleI18nKey: 'mini.lcTpl.helpShell.title',
  miniProgram: '/v2/pages/help/index',
  text: '先搜关键词；未解决再提交工单，附截图能显著缩短处理时间。',
  textI18nKey: 'mini.lcShell.helpNotice',
  icon: '🛟',
})

const ERRAND_ORDER_SHELL_SCHEMA = topNoticeShellSchema({
  pageKey: 'errand-order-shell',
  templateKey: 'errand-order-shell-v1',
  title: '跑腿订单·顶部提示位',
  titleI18nKey: 'mini.lcTpl.errandOrderShell.title',
  miniProgram: '/v2/pages-trade/errand-order/index',
  text: '订单状态以服务端为准；改地址/取消请在订单详情页操作。',
  textI18nKey: 'mini.lcShell.errandOrderNotice',
  icon: '🛵',
})

const SECONDHAND_ORDER_SHELL_SCHEMA = topNoticeShellSchema({
  pageKey: 'secondhand-order-shell',
  templateKey: 'secondhand-order-shell-v1',
  title: '二手订单·顶部提示位',
  titleI18nKey: 'mini.lcTpl.secondhandOrderShell.title',
  miniProgram: '/v2/pages-trade/secondhand-order/index',
  text: '交易请走平台担保支付；站外转账或脱离平台沟通不受保护。',
  textI18nKey: 'mini.lcShell.secondhandOrderNotice',
  icon: '🛡️',
})

const RIDER_ONBOARDING_SHELL_SCHEMA = topNoticeShellSchema({
  pageKey: 'rider-onboarding-shell',
  templateKey: 'rider-onboarding-shell-v1',
  title: '骑手入驻·顶部提示位',
  titleI18nKey: 'mini.lcTpl.riderOnboardingShell.title',
  miniProgram: '/v2/pages-trade/rider-onboarding/index',
  text: '入驻资料仅用于审核；证件照片请确保清晰、无遮挡。',
  textI18nKey: 'mini.lcShell.riderOnboardingNotice',
  icon: '🏍️',
})

/** 壳模板：不单独成页，发布后替换/插入原生页的顶部壳槽位。 */
export interface LowcodeShellTemplate extends LowcodePageTemplate {
  /** 承载该壳的原生页 pageKey（documentation / 后台展示用）。 */
  shellFor:
    | 'content-detail' | 'dm-list' | 'chat' | 'settings' | 'search' | 'user-profile'
    | 'wallet' | 'invite' | 'feedback' | 'help' | 'errand-order' | 'secondhand-order' | 'rider-onboarding'
}

export const LOWCODE_SHELL_TEMPLATES: readonly LowcodeShellTemplate[] = [
  {
    templateKey: 'content-detail-shell-v1',
    displayName: '帖子详情·顶部运营位',
    description: '在主帖卡上方插入公告条；默认不渲染，发布后即时生效',
    shellFor: 'content-detail',
    schema: CONTENT_DETAIL_SHELL_SCHEMA,
  },
  {
    templateKey: 'dm-list-shell-v1',
    displayName: '消息·自定义页头',
    description: '替换消息页头（标题/右侧发起私信/底部分隔线可配）',
    shellFor: 'dm-list',
    schema: DM_LIST_SHELL_SCHEMA,
  },
  {
    templateKey: 'chat-shell-v1',
    displayName: '聊天·顶部运营位',
    description: '在原生聊天栏上方插入安全提示/公告条；返回与搜索保留原生',
    shellFor: 'chat',
    schema: CHAT_SHELL_SCHEMA,
  },
  {
    templateKey: 'search-shell-v1',
    displayName: '搜索·顶部提示位',
    description: '在搜索栏上方插入搜索范围/活动提示；输入与结果保留原生',
    shellFor: 'search',
    schema: SEARCH_SHELL_SCHEMA,
  },
  {
    templateKey: 'user-profile-shell-v1',
    displayName: '个人主页·顶部运营位',
    description: '在用户信息卡上方插入公告/提示；头像、关注、举报保留原生',
    shellFor: 'user-profile',
    schema: USER_PROFILE_SHELL_SCHEMA,
  },
  {
    templateKey: 'wallet-shell-v1',
    displayName: '钱包·顶部提示位',
    description: '在余额卡上方插入充值/提现公告；余额、账单、充值提现保留原生',
    shellFor: 'wallet',
    schema: WALLET_SHELL_SCHEMA,
  },
  {
    templateKey: 'invite-shell-v1',
    displayName: '邀请·顶部提示位',
    description: '在邀请主视觉上方插入奖励规则提示；邀请码与分享保留原生',
    shellFor: 'invite',
    schema: INVITE_SHELL_SCHEMA,
  },
  {
    templateKey: 'feedback-shell-v1',
    displayName: '反馈·顶部提示位',
    description: '在反馈表单/记录上方插入处理时效提示；提交与进度保留原生',
    shellFor: 'feedback',
    schema: FEEDBACK_SHELL_SCHEMA,
  },
  {
    templateKey: 'help-shell-v1',
    displayName: '帮助·顶部提示位',
    description: '在帮助中心搜索框上方插入检索/工单提示；FAQ、客服、工单保留原生',
    shellFor: 'help',
    schema: HELP_SHELL_SCHEMA,
  },
  {
    templateKey: 'errand-order-shell-v1',
    displayName: '跑腿订单·顶部提示位',
    description: '在跑腿订单列表/详情上方插入状态与操作提示；订单数据与操作保留原生',
    shellFor: 'errand-order',
    schema: ERRAND_ORDER_SHELL_SCHEMA,
  },
  {
    templateKey: 'secondhand-order-shell-v1',
    displayName: '二手订单·顶部提示位',
    description: '在二手订单页上方插入担保交易提示；订单状态与协商保留原生',
    shellFor: 'secondhand-order',
    schema: SECONDHAND_ORDER_SHELL_SCHEMA,
  },
  {
    templateKey: 'rider-onboarding-shell-v1',
    displayName: '骑手入驻·顶部提示位',
    description: '在入驻流程上方插入资料要求提示；上传、考试、审核保留原生',
    shellFor: 'rider-onboarding',
    schema: RIDER_ONBOARDING_SHELL_SCHEMA,
  },
]

export const LOWCODE_TEMPLATES: readonly LowcodePageTemplate[] = [
  {
    templateKey: 'campus-home-v1',
    displayName: '校园首页',
    description: '头部、Banner、快捷入口、活动列表、底部操作',
    schema: CAMPUS_HOME_SCHEMA,
  },
  {
    templateKey: 'activity-detail-v1',
    displayName: '活动详情',
    description: '封面、标题、时间与倒计时、富文本、报名入口、推荐',
    schema: ACTIVITY_DETAIL_SCHEMA,
  },
  {
    templateKey: 'product-detail-v1',
    displayName: '商品详情',
    description: '图集、标题与卖点、服务承诺、详情、推荐、原生购买入口',
    schema: PRODUCT_DETAIL_SCHEMA,
  },
  {
    templateKey: 'generic-list-v1',
    displayName: '通用列表页',
    description: '标题、搜索、分类选项卡、数据列表、加载更多、空态',
    schema: GENERIC_LIST_SCHEMA,
  },
  {
    templateKey: 'content-article-v1',
    displayName: '图文内容页',
    description: '封面、标题与作者、受限 Markdown 正文、相关推荐、返回/分享',
    schema: CONTENT_ARTICLE_SCHEMA,
  },
  {
    templateKey: 'profile-v1',
    displayName: '个人中心页',
    description: '头像昵称、认证标签、数据统计卡片、订单/收藏/钱包/地址簿/会员/发布/通知/设置入口，全部可拖拽排序与改样式',
    schema: PROFILE_SCHEMA,
  },
  {
    templateKey: 'forum-home-v1',
    displayName: '论坛首页',
    description: '话题标签、发帖/广场入口、帖子卡片流，全部元素可自定义',
    schema: FORUM_HOME_SCHEMA,
  },
  {
    templateKey: 'errand-publish-v1',
    displayName: '跑腿下单页',
    description: '取件/送货地址选择器、费用输入、价格标签、下单按钮，边框与配色可自定义',
    schema: ERRAND_PUBLISH_SCHEMA,
  },
  {
    templateKey: 'secondhand-list-v1',
    displayName: '二手闲置列表',
    description: '标题、搜索、分类选项卡、闲置卡片列表（价格/成色/标题样式全可配）、发布入口、加载更多、空态',
    schema: SECONDHAND_LIST_SCHEMA,
  },
  {
    templateKey: 'feed-v1',
    displayName: '内容信息流',
    description: '顶栏搜索、推荐/最新/同校选项卡、帖子卡片流、发布入口；帖子卡片与间距逐节点可配',
    schema: FEED_SCHEMA,
  },
  {
    templateKey: 'search-v1',
    displayName: '内容搜索页',
    description: '搜索输入框、真实内容搜索结果、空态与帖子详情跳转；输入框与结果卡片逐节点可配',
    schema: SEARCH_SCHEMA,
  },
  {
    templateKey: 'search-all-v1',
    displayName: '全站聚合搜索',
    description: '一个搜索框同时查帖子、同学、闲置，三段各自翻页；三个契约参数名由数据源映射，页面只摆一个输入框',
    schema: SEARCH_ALL_SCHEMA,
  },
  {
    templateKey: 'publish-v1',
    displayName: '发布入口页',
    description: '发布顶栏与说明卡，一键进入原生发布器（保留图片/话题/投票/组局与草稿能力）',
    schema: PUBLISH_SCHEMA,
  },
  {
    templateKey: 'content-detail-v1',
    displayName: '帖子详情页',
    description: '详情顶栏、标题、富文本正文、评论列表、回到信息流；标题/正文/评论样式全可配',
    schema: CONTENT_DETAIL_SCHEMA,
  },
  {
    templateKey: 'dm-list-v1',
    displayName: '私信列表页',
    description: '消息顶栏、发起私信入口、会话列表、空态；会话行样式与分隔线可配',
    schema: DM_LIST_SCHEMA,
  },
  {
    templateKey: 'chat-v1',
    displayName: '会话记录页',
    description: '聊天顶栏、消息记录列表、去回复（交回原生聊天页发送）与消息列表入口',
    schema: CHAT_SCHEMA,
  },
  {
    templateKey: 'notifications-v1',
    displayName: '通知中心页',
    description: '通知顶栏、真实通知列表（标题/摘要/已读态）、空态与原生通知中心入口',
    schema: NOTIFICATIONS_SCHEMA,
  },
  {
    templateKey: 'settings-v1',
    displayName: '设置页·隐私设置',
    description: '设置顶栏、私信权限四档单选、五项隐私开关、保存到服务端与生效说明（读当前值并从服务端回填）',
    schema: SETTINGS_SCHEMA,
  },
  {
    templateKey: 'favorites-v1',
    displayName: '我的收藏页',
    description: '收藏顶栏、真实收藏夹列表（名称/可见性/条目数）、空态与原生收藏管理入口',
    schema: FAVORITES_SCHEMA,
  },
  {
    templateKey: 'address-book-v1',
    displayName: '地址簿页',
    description: '地址顶栏、真实地址列表（地点/门牌/联系人/脱敏电话/默认标记）、空态与原生地址管理入口',
    schema: ADDRESS_BOOK_SCHEMA,
  },
  {
    templateKey: 'topics-v1',
    displayName: '话题广场页',
    description: '话题顶栏、真实话题列表（名称/内容数）、空态；点击话题进话题内容流',
    schema: TOPICS_SCHEMA,
  },
  {
    templateKey: 'topic-feed-v1',
    displayName: '话题内容流页',
    description: '话题顶栏、真实话题内容列表（标题/摘要）、空态；点击进帖子详情',
    schema: TOPIC_FEED_SCHEMA,
  },
  {
    templateKey: 'wallet-v1',
    displayName: '钱包页',
    description: '钱包顶栏、可用/冻结余额、真实账单（方向/余额/分类中文化）与分页、充值/提现/提现记录/支付记录/客服入口；提现按能力开关条件显隐，账本行样式全可配',
    schema: WALLET_SCHEMA,
  },
  {
    templateKey: 'invite-v1',
    displayName: '邀请同学页',
    description: '邀请顶栏、我的邀请码（对象解包）、邀请统计、阶梯达成/差额、兑换回原生页；阶梯样式全可配',
    schema: INVITE_SCHEMA,
  },
  {
    templateKey: 'feedback-v1',
    displayName: '我的反馈页',
    description: '反馈顶栏、真实反馈会话（分类/状态/正文/客服回复）、分页、再提一条回原生提交；会话卡片样式全可配',
    schema: FEEDBACK_SCHEMA,
  },
  {
    templateKey: 'help-v1',
    displayName: '帮助与客服页',
    description: '帮助顶栏、与原生同源的 12 条 FAQ（检索/分类/手风琴）、就当前问题提问（预填原生反馈页）、提交反馈；FAQ 与按钮样式全可配',
    schema: HELP_SCHEMA,
  },
  {
    templateKey: 'rider-onboarding-v1',
    displayName: '骑手入驻页',
    description: '骑手顶栏、资格状态与原因、材料清单、我的骑手档案、今日/近 7 天/近 30 天收益、去原生页提交材料/考试/改档案；卡片样式全可配，写动作不复制',
    schema: RIDER_ONBOARDING_SCHEMA,
  },
  {
    templateKey: 'secondhand-order-v1',
    displayName: '我的二手订单页',
    description: '二手顶栏、我买的/我卖的切换、真实订单列表（9 值状态/商品标题/订单号/双方 handle/金额与退款/交付方式与运单号/担保放款/时间线/自取地点/留言/关联跑腿单/仲裁态）、分页、打开原生详情处理交易；卡片样式全可配',
    schema: SECONDHAND_ORDER_SCHEMA,
  },
  {
    templateKey: 'errand-order-v1',
    displayName: '我的跑腿订单页',
    description: '跑腿顶栏、真实订单列表（11 值状态/服务类型/悬赏与骑手净额/取送点/物品/时限/双方 handle）、分页、打开原生详情处理履约、发布跑腿；卡片样式全可配',
    schema: ERRAND_ORDER_SCHEMA,
  },
  {
    templateKey: 'user-profile-public-v1',
    displayName: '个人主页（访客视角）',
    description: '公开昵称与认证卡、TA 发布的帖子、在售闲置，两段独立翻页；不显示头像/简介等身份域不提供的字段',
    schema: USER_PROFILE_SCHEMA,
  },
]

/** 模板目录摘要：供编辑器"新建页面"总览与一键实例化（不含冻结 schema 本体）。 */
export interface LowcodeTemplateSummary {
  templateKey: string
  displayName: string
  description: string
  pageKey: string
  target: readonly ('h5' | 'mini-program')[]
}

export function templateCatalog(): LowcodeTemplateSummary[] {
  return LOWCODE_TEMPLATES.map((t) => ({
    templateKey: t.templateKey,
    displayName: t.displayName,
    description: t.description,
    pageKey: t.schema.pageKey,
    target: t.schema.target ?? [],
  }))
}

/** 壳模板目录：后台「新建页面」与页面模板中心共用，标明它挂在哪张原生页。 */
export function shellTemplateCatalog(): Array<LowcodeTemplateSummary & { shellFor: string }> {
  return LOWCODE_SHELL_TEMPLATES.map((t) => ({
    templateKey: t.templateKey,
    displayName: t.displayName,
    description: t.description,
    pageKey: t.schema.pageKey,
    target: t.schema.target ?? [],
    shellFor: t.shellFor,
  }))
}

export class LowcodeTemplateNotFoundError extends Error {
  constructor(templateKey: string) {
    super(`模板 "${templateKey}" 未登记`)
    this.name = 'LowcodeTemplateNotFoundError'
  }
}

/**
 * 从模板实例化页面快照：深拷贝（互不影响），并按 overrides 改写 pageKey/标题/路由。
 */
export function instantiateTemplate(templateKey: string, overrides: LowcodeTemplateInstantiateOptions = {}): LowcodePageSchemaV3 {
  const template = [...LOWCODE_TEMPLATES, ...LOWCODE_SHELL_TEMPLATES].find((t) => t.templateKey === templateKey)
  if (!template) throw new LowcodeTemplateNotFoundError(templateKey)
  const schema = JSON.parse(JSON.stringify(template.schema)) as LowcodePageSchemaV3
  if (overrides.pageKey !== undefined) schema.pageKey = overrides.pageKey
  if (overrides.title !== undefined) schema.pageMeta.title = overrides.title
  if (overrides.routeH5 !== undefined) {
    if (schema.pageMeta.route) schema.pageMeta.route.h5 = overrides.routeH5
  }
  if (overrides.routeMiniProgram !== undefined) {
    if (schema.pageMeta.route) schema.pageMeta.route.miniProgram = overrides.routeMiniProgram
  }
  return schema
}

/** 模板集自检：Schema 形状 + 组件注册表 + 数据源白名单 + 路由安全四重校验（测试与 CI 使用）。 */
export function validateLowcodeTemplates(): Record<string, LowcodeSchemaIssue[]> {
  const report: Record<string, LowcodeSchemaIssue[]> = {}
  for (const template of [...LOWCODE_TEMPLATES, ...LOWCODE_SHELL_TEMPLATES]) {
    const issues: LowcodeSchemaIssue[] = []
    const schemaResult = validateLowcodePageSchema(template.schema)
    if (!schemaResult.ok) issues.push(...schemaResult.issues)
    const { blocking } = checkSchemaAgainstRegistry(template.schema)
    issues.push(...blocking)
    issues.push(...validateSchemaDataSources(template.schema))
    issues.push(...validateSchemaRoutes(template.schema))
    report[template.templateKey] = issues
  }
  return report
}
