/**
 * 跑腿下单模板（从 templates.ts 拆出）：只有 errand-publish 页的预览态需要，
 * 留在 templates.ts 会让整个 30 模板目录被 import 进小程序/H5 公共包。
 */
import { LOWCODE_SCHEMA_LIMITS, type LowcodePageSchemaV3 } from '../page-schema-v3'
import { INHERIT_THEME_REF } from '../theme-registry'

// 与 templates.ts 同一口径：模板默认跟皮肤（2026-12-01 起，不再是校园蓝）。
const THEME_DEFAULT = INHERIT_THEME_REF

export const ERRAND_PUBLISH_SCHEMA: LowcodePageSchemaV3 = {
  schemaVersion: '3.0',
  pageKey: 'errand-publish',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '跑腿下单',
    titleI18nKey: 'mini.lcTpl.errandPublish.title',
    route: { h5: '/errand', miniProgram: '/v2/pages/lowcode/index' },
    templateKey: 'errand-publish-v1',
  },
  themeRef: THEME_DEFAULT,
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
            { id: 'errand-price-note', componentType: 'text', componentVersion: '1.0.0', props: { content: '下一步按本校规则报价，确认后再发布', contentI18nKey: 'mini.lcTxt.base-fee-the-final-amount-is-shown-on', lines: 2 }, style: { color: 'token:text-secondary', fontSize: 22 }, events: [], visibleWhen: null },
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
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL, maxSchemaBytes: LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES },
  fallback: { mode: 'page-safe-fallback', message: '跑腿下单页暂时无法加载' },
  releaseMeta: { createdBy: 'template:errand-publish-v1', createdAt: '2026-10-24T00:00:00Z' },
}
