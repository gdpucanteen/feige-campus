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
          props: { content: '飞鸽校园', lines: 1 },
          style: { fontSize: 40, fontWeight: 'bold', color: 'token:primary', margin: { value: 24, unit: 'rpx' } },
          events: [], visibleWhen: null,
        },
        { id: 'home-lead', componentType: 'text', componentVersion: '1.0.0', props: { content: '二手 · 跑腿 · 活动，校园生活一站搞定', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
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
              { assetId: 'asset_home_banner_1', alt: '校园活动' },
              { assetId: 'asset_home_banner_2', alt: '社团招新' },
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
        { id: 'entry-activity', componentType: 'button', componentVersion: '1.0.0', props: { label: '活动广场', size: 'medium', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'go-activity' }], visibleWhen: null },
        { id: 'entry-announcement', componentType: 'button', componentVersion: '1.0.0', props: { label: '校园公告', size: 'medium', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'go-campus' }], visibleWhen: null },
        { id: 'entry-share', componentType: 'button', componentVersion: '1.0.0', props: { label: '分享平台', size: 'medium', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'share-home' }], visibleWhen: null },
      ],
    },
    {
      id: 'list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'list-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '最新活动', lines: 1 }, style: { fontSize: 32, fontWeight: 'bold' }, events: [], visibleWhen: null },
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
        { id: 'footer-call', componentType: 'button', componentVersion: '1.0.0', props: { label: '联系客服', size: 'small', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'call-service' }], visibleWhen: null },
        { id: 'footer-publish', componentType: 'button', componentVersion: '1.0.0', props: { label: '我要发布', size: 'small', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'native-publish' }], visibleWhen: null },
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
        { id: 'activity-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '活动标题（点击编辑）', lines: 2 }, style: { fontSize: 36, fontWeight: 'bold' }, events: [], visibleWhen: null },
        { id: 'activity-badge', componentType: 'badge', componentVersion: '1.0.0', props: { text: '报名中', tone: 'primary' }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'time-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        { id: 'activity-time', componentType: 'text', componentVersion: '1.0.0', props: { content: '时间：2026-10-01 09:00 - 18:00', lines: 1 }, style: { color: 'token:text-secondary' }, events: [], visibleWhen: null },
        {
          id: 'activity-countdown', componentType: 'activity-countdown', componentVersion: '1.0.0',
          props: { endsAt: '2026-10-01T18:00:00+08:00', prefixText: '距报名截止' },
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
          props: { hint: '登录后即可报名', gateActionKey: 'auth:login:start' },
          style: {}, events: [{ event: 'tap', actionId: 'login-continue' }], visibleWhen: null,
        },
        {
          id: 'activity-signup', componentType: 'signup-entry', componentVersion: '1.0.0',
          props: { label: '立即报名', signupActionKey: 'activity:signup:open', requireVerified: true },
          style: { height: 88, borderRadius: 16 }, events: [{ event: 'tap', actionId: 'signup-activity' }], visibleWhen: null,
        },
      ],
    },
    {
      id: 'recommend-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'recommend-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '猜你喜欢', lines: 1 }, style: { fontSize: 32, fontWeight: 'bold' }, events: [], visibleWhen: null },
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
          props: { title: '商品标题（点击编辑）', sellingPoints: ['成色 95 新', '校内当面交易'], showSellingPoints: true, titleLines: 2 },
          style: {}, events: [], visibleWhen: null,
        },
        { id: 'price-note', componentType: 'text', componentVersion: '1.0.0', props: { content: '价格与优惠以结算页为准', lines: 1 }, style: { fontSize: 22, color: 'token:text-secondary' }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'promise-region',
      layout: { type: 'row', gap: { value: 8, unit: 'rpx' }, columns: undefined },
      nodes: [
        { id: 'promise-refund', componentType: 'badge', componentVersion: '1.0.0', props: { text: '7天可退', tone: 'success' }, style: {}, events: [], visibleWhen: null },
        { id: 'promise-verify', componentType: 'badge', componentVersion: '1.0.0', props: { text: '学生认证', tone: 'primary' }, style: {}, events: [], visibleWhen: null },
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
        { id: 'recommend-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '看了又看', lines: 1 }, style: { fontSize: 32, fontWeight: 'bold' }, events: [], visibleWhen: null },
        { id: 'recommend-list', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: false }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'purchase-region',
      layout: { type: 'stack' },
      nodes: [
        {
          id: 'purchase-entry', componentType: 'product-purchase-entry', componentVersion: '1.0.0',
          props: { purchaseActionKey: 'trade:secondhand:order-create', label: '立即购买' },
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
    route: { h5: '/list', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'generic-list-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'list-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '列表标题（点击编辑）', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold', margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'list-search', componentType: 'button', componentVersion: '1.0.0', props: { label: '搜索', size: 'medium', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'track-search' }], visibleWhen: null },
      ],
    },
    {
      id: 'tabs-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'list-tabs', componentType: 'tabs', componentVersion: '1.0.0', props: { items: [{ key: 'all', label: '全部' }, { key: 'hot', label: '热门' }] }, style: {}, events: [{ event: 'tap', actionId: 'track-tab' }], visibleWhen: null },
      ],
    },
    {
      id: 'list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'list-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: false }, style: {}, events: [{ event: 'tap', actionId: 'go-detail' }], visibleWhen: null },
      ],
    },
    {
      id: 'loadmore-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'list-loadmore', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', exhaustedText: '没有更多了', state: 'idle' }, style: {}, events: [{ event: 'tap', actionId: 'track-loadmore' }], visibleWhen: null },
      ],
    },
    {
      id: 'empty-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'list-empty', componentType: 'empty-state', componentVersion: '1.0.0', props: { title: '暂无内容', description: '点击下方按钮发布第一条' }, style: {}, events: [], visibleWhen: null },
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
        { id: 'article-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '文章标题（点击编辑）', lines: 2 }, style: { fontSize: 40, fontWeight: 'bold' }, events: [], visibleWhen: null },
        {
          id: 'article-meta', componentType: 'row', componentVersion: '1.0.0', props: {}, style: {}, events: [], visibleWhen: null,
          nodes: [
            { id: 'article-author', componentType: 'text', componentVersion: '1.0.0', props: { content: '作者', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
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
        { id: 'article-recommend-heading', componentType: 'text', componentVersion: '1.0.0', props: { content: '相关推荐', lines: 1 }, style: { fontSize: 32, fontWeight: 'bold' }, events: [], visibleWhen: null },
        { id: 'article-recommend-list', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'plain', showDivider: true }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'action-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'article-back', componentType: 'button', componentVersion: '1.0.0', props: { label: '返回首页', size: 'medium', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'go-home' }], visibleWhen: null },
        { id: 'article-share', componentType: 'button', componentVersion: '1.0.0', props: { label: '分享', size: 'medium', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'share-article' }], visibleWhen: null },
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
        { id: 'profile-name', componentType: 'text', componentVersion: '1.0.0', props: { content: '用户名（点击编辑）', lines: 1 }, style: { fontSize: 36, fontWeight: 'bold' }, events: [], visibleWhen: null },
        {
          id: 'profile-badges', componentType: 'row', componentVersion: '1.0.0', props: { gap: 8 }, style: {}, events: [], visibleWhen: null,
          nodes: [
            { id: 'profile-verify', componentType: 'badge', componentVersion: '1.0.0', props: { text: '已认证', tone: 'primary' }, style: {}, events: [], visibleWhen: null },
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
          { id: 'profile-stat-publish-label', componentType: 'text', componentVersion: '1.0.0', props: { content: '发布', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
          { id: 'profile-stat-publish-value', componentType: 'text', componentVersion: '1.0.0', props: { content: '12', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold' }, events: [], visibleWhen: null },
        ] },
        { id: 'profile-stat-fans', componentType: 'card', componentVersion: '1.0.0', props: { padded: true }, style: {}, events: [], visibleWhen: null, nodes: [
          { id: 'profile-stat-fans-label', componentType: 'text', componentVersion: '1.0.0', props: { content: '粉丝', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
          { id: 'profile-stat-fans-value', componentType: 'text', componentVersion: '1.0.0', props: { content: '86', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold' }, events: [], visibleWhen: null },
        ] },
        { id: 'profile-stat-like', componentType: 'card', componentVersion: '1.0.0', props: { padded: true }, style: {}, events: [], visibleWhen: null, nodes: [
          { id: 'profile-stat-like-label', componentType: 'text', componentVersion: '1.0.0', props: { content: '获赞', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24 }, events: [], visibleWhen: null },
          { id: 'profile-stat-like-value', componentType: 'text', componentVersion: '1.0.0', props: { content: '204', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold' }, events: [], visibleWhen: null },
        ] },
      ],
    },
    {
      id: 'menu-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'profile-menu-order', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-order' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-order-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '我的订单', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-favorites', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-favorites' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-favorites-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '我的收藏', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-wallet', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-wallet' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-wallet-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '我的钱包', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-address', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-address' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-address-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '地址簿', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-membership', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-membership' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-membership-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '会员中心', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-publish', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-publish' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-publish-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '我的发布', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-notifications', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-notifications' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-notifications-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '通知中心', lines: 1 }, style: {}, events: [], visibleWhen: null },
        ] },
        { id: 'profile-menu-settings', componentType: 'card', componentVersion: '1.0.0', props: {}, style: {}, events: [{ event: 'tap', actionId: 'go-settings' }], visibleWhen: null, nodes: [
          { id: 'profile-menu-settings-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '设置', lines: 1 }, style: {}, events: [], visibleWhen: null },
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
    route: { h5: '/forum', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'forum-home-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        { id: 'forum-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '校园论坛', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold', margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'forum-lead', componentType: 'text', componentVersion: '1.0.0', props: { content: '热点话题 · 互助答疑 · 组队拼单', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24, margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'topics-region',
      layout: { type: 'row', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'topic-hot', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '热门', count: 128 }, style: {}, events: [], visibleWhen: null },
        { id: 'topic-help', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '求助', count: 36 }, style: {}, events: [], visibleWhen: null },
        { id: 'topic-secondhand', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '闲置', count: 52 }, style: {}, events: [], visibleWhen: null },
        { id: 'topic-group', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '组局', count: 18 }, style: {}, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'actions-region',
      layout: { type: 'row', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'forum-publish', componentType: 'button', componentVersion: '1.0.0', props: { label: '发帖', size: 'medium', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'go-publish' }], visibleWhen: null },
        { id: 'forum-feed', componentType: 'button', componentVersion: '1.0.0', props: { label: '去广场', size: 'medium', tone: 'ghost' }, style: {}, events: [{ event: 'tap', actionId: 'go-feed' }], visibleWhen: null },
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
    route: { h5: '/errand', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'errand-publish-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 8, unit: 'rpx' } },
      nodes: [
        { id: 'errand-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '校园跑腿', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold', margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'errand-lead', componentType: 'text', componentVersion: '1.0.0', props: { content: '校内取送 · 全程可追踪', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 24, margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
      ],
    },
    {
      id: 'form-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        {
          id: 'errand-form-card', componentType: 'card', componentVersion: '1.0.0', props: { padded: true, headerTitle: '下单信息' }, style: { borderRadius: 16 }, events: [], visibleWhen: null,
          nodes: [
            { id: 'errand-pickup', componentType: 'address-picker', componentVersion: '1.0.0', props: { label: '取件地址', placeholder: '请选择取件地址', fieldKey: 'errandPickupPoint', options: [{ value: 'dorm-a', label: '宿舍楼 A 栋' }, { value: 'dorm-b', label: '宿舍楼 B 栋' }, { value: 'lib', label: '图书馆' }, { value: 'canteen', label: '第一食堂' }, { value: 'express', label: '快递站' }], borderColor: 'token:primary', borderWidth: 1, radius: 12, height: 88, fontSize: 28 }, style: {}, events: [], visibleWhen: null },
            { id: 'errand-dropoff', componentType: 'address-picker', componentVersion: '1.0.0', props: { label: '送货地址', placeholder: '请选择送货地址', fieldKey: 'errandDeliverToPoint', options: [{ value: 'dorm-a', label: '宿舍楼 A 栋' }, { value: 'dorm-b', label: '宿舍楼 B 栋' }, { value: 'lib', label: '图书馆' }, { value: 'canteen', label: '第一食堂' }, { value: 'express', label: '快递站' }], borderColor: 'token:primary', borderWidth: 1, radius: 12, height: 88, fontSize: 28 }, style: {}, events: [], visibleWhen: null },
            { id: 'errand-desc', componentType: 'form-input', componentVersion: '1.0.0', props: { placeholder: '物品名称/规格（可选）', type: 'text', fieldKey: 'errandItemDescription', borderColor: 'token:border', borderWidth: 1, radius: 12, height: 96, fontSize: 28 }, style: {}, events: [], visibleWhen: null },
            { id: 'errand-fee', componentType: 'form-input', componentVersion: '1.0.0', props: { placeholder: '期望配送费（元）', type: 'number', fieldKey: 'errandTipYuan', borderColor: 'token:border', borderWidth: 1, radius: 12, height: 96, fontSize: 28 }, style: {}, events: [], visibleWhen: null },
          ],
        },
        {
          id: 'errand-price-row', componentType: 'row', componentVersion: '1.0.0', props: { gap: 12 }, style: {}, events: [], visibleWhen: null,
          nodes: [
            { id: 'errand-price', componentType: 'price-tag', componentVersion: '1.0.0', props: { price: 3, unit: ' 起', priceColor: 'token:warning', priceSize: 40, priceWeight: 700 }, style: {}, events: [], visibleWhen: null },
            { id: 'errand-price-note', componentType: 'text', componentVersion: '1.0.0', props: { content: '基础配送费，实际以接单页为准', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 22 }, events: [], visibleWhen: null },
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
          props: { label: '立即下单', bgColor: 'token:cta', textColor: '#ffffff', radius: 16, height: 96, fontSize: 32, fontWeight: '600' },
          style: {}, events: [{ event: 'tap', actionId: 'go-errand-form' }], visibleWhen: null,
        },
        { id: 'errand-tip', componentType: 'text', componentVersion: '1.0.0', props: { content: '发布后由校内跑腿员接单配送', lines: 1 }, style: { color: 'token:text-secondary', fontSize: 22, textAlign: 'center' }, events: [], visibleWhen: null },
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
    route: { h5: '/secondhand', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'secondhand-list-v1',
  },
  themeRef: THEME_CAMPUS,
  regions: [
    {
      id: 'header-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'sh-title', componentType: 'text', componentVersion: '1.0.0', props: { content: '二手闲置', lines: 1 }, style: { fontSize: 40, fontWeight: 'bold', margin: { value: 24, unit: 'rpx' } }, events: [], visibleWhen: null },
        { id: 'sh-search', componentType: 'button', componentVersion: '1.0.0', props: { label: '搜索', size: 'medium', tone: 'secondary' }, style: {}, events: [{ event: 'tap', actionId: 'track-search' }], visibleWhen: null },
      ],
    },
    {
      id: 'tabs-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'sh-tabs', componentType: 'tabs', componentVersion: '1.0.0', props: { items: [{ key: 'all', label: '全部' }, { key: 'digital', label: '数码' }, { key: 'book', label: '图书' }, { key: 'life', label: '生活' }] }, style: {}, events: [{ event: 'tap', actionId: 'track-tab' }], visibleWhen: null },
      ],
    },
    {
      id: 'list-region',
      layout: { type: 'stack', gap: { value: 16, unit: 'rpx' } },
      nodes: [
        { id: 'sh-items', componentType: 'data-list', componentVersion: '1.0.0', props: { itemLayout: 'card', showDivider: false, titleSize: 30, titleWeight: 700, priceSize: 34, priceColor: 'token:danger', priceWeight: 700, statusSize: 22, statusColor: 'token:success', cardRadius: 16, cardPadding: 24, cardBackground: 'token:surface' }, style: {}, events: [{ event: 'tap', actionId: 'go-detail' }], visibleWhen: null },
      ],
    },
    {
      id: 'publish-region',
      layout: { type: 'stack', gap: { value: 12, unit: 'rpx' } },
      nodes: [
        { id: 'sh-publish', componentType: 'button', componentVersion: '1.0.0', props: { label: '发布闲置', size: 'large', tone: 'primary' }, style: {}, events: [{ event: 'tap', actionId: 'go-publish-listing' }], visibleWhen: null },
      ],
    },
    {
      id: 'loadmore-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'sh-loadmore', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '加载更多', exhaustedText: '没有更多了', state: 'idle' }, style: {}, events: [{ event: 'tap', actionId: 'track-loadmore' }], visibleWhen: null },
      ],
    },
    {
      id: 'empty-region',
      layout: { type: 'stack' },
      nodes: [
        { id: 'sh-empty', componentType: 'empty-state', componentVersion: '1.0.0', props: { title: '还没有闲置', description: '点击下方按钮发布第一件' }, style: { fontSize: 28, color: 'token:text-tertiary' }, events: [], visibleWhen: null },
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
  const template = LOWCODE_TEMPLATES.find((t) => t.templateKey === templateKey)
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
  for (const template of LOWCODE_TEMPLATES) {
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
