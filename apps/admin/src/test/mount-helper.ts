/**
 * 测试辅助 — 提供通用的 mount 配置，避免每个测试文件重复 mock
 */
import { defineComponent, h, type Component } from 'vue'
import { createPinia } from 'pinia'
import type { MountingOptions } from '@vue/test-utils'

// 通用 icon 组件
function makeIcon(name: string) {
  return defineComponent({ name, render: () => h('i', { class: `el-icon-${name}` }) })
}

// 所有可能用到的 Element Plus 图标
const allIconNames = [
  'Refresh','Plus','Delete','Edit','View','Search','Upload','Download','Check','Close',
  'Warning','Setting','User','Lock','Loading','More','Document','Calendar','Coin','Wallet',
  'Star','Grid','Monitor','DataAnalysis','TrendCharts','Postcard','Medal','Cpu','Bell',
  'Tools','Operation','Notebook','School','Share','Iphone','Brush','EditPen','CircleCheck',
  'CircleClose','WarningFilled','UserFilled','HomeFilled','Odometer','Reading','ArrowDown',
  'ArrowRight','ArrowUp','Fold','Expand','FullScreen','Aim','Flag','Van','ShoppingBag',
  'ShoppingCart','GoldMedal','Money','Trophy','MagicStick','Timer','Ticket','Advertisement',
  'Sunny','DataLine','PieChart','List','CollectionTag','Goods','Checked','Phone','Files',
  'Minus','Picture','PictureFilled','VideoPlay','Pointer','ChatDotRound','ChatLineRound',
  'Collection','SwitchButton','Avatar',
  'TrophyBase','Switch','Filter','Sort','BackTop','Bottom','Top','Right','Left','Menu',
  'Histogram','Help','Hide','Link','Location','Magnet','Male','Microphone','Minus',
  'MobilePhone','Moon','Mouse','Mute','Notification','OfficeBuilding','Open','Opportunity',
  'Paperclip','PartlyCloudy','Pause','PhoneFilled','Peach','Pear','Phone','PickSpatula',
  'Pig','Pomegranate','Position','PostageStamp','Pouring','Present','PriceTag','Promotion',
  'Connection','ArrowLeft','ArrowBack','ArrowForward','DArrowLeft','DArrowRight','Rank',
  'SetUp','Tools','Tickets','Compass','ChatLineSquare','EditPen','Remove','Plus','ZoomIn','ZoomOut',
  'FullScreen','CopyDocument','Stamp','Eleme','Element','Apple','Burger','Cherry','Coffee','Dish',
  'Football','Goblet','Grape','HotWater','IceCreamRound','IceCreamSquare','Lemon','Lollipop',
  'Mug','Orange','Pear','PotatoStu','Sugar','Sunrise','TakeawayBox','Trousers','IceTea',
  'Watermelon','WindPower','Watch','Umbrella','Triangle','Trophy','TurnOff','Unlock','Upload',
  'Upload2','User','UserFilled','Van','VideoCamera','VideoPause','VideoPlay','View','Wallet',
  'WarnTriangle','Warning','WarningFilled','Watch','WindPower','ZoomIn','Eleme','Fill',
  'Headset','Help','House','Ice','InfoFilled','Iphone','Key','KnifeFork','Lady','Lightning',
  'List','Loading','Lock','MagicStick','Magnet','Male','MapLocation','MatureMarket',
  'Memo','Micon','Mime','Microphone','Minus','MobilePhone','Moon','More','MoreFilled',
  'Mountain','Mouse','Mug','Mute','Notification','Notebook','OfficeBuilding','Odometer',
  'Open','Operation','Opportunity','Orange','Paperclip','PartlyCloudy','Pause','Pear',
  'Pencil','Phone','PickSpatula','Pie','Pig','Pineapple','Place','Platform','Plus',
  'Pomegranate','Position','PostageStamp','Pouring','Present','PriceTag','Printer',
  'Promotion','QuartzWatch','QuestionFilled','Rank','Rate','Reading','RefreshLeft',
  'Finished',
  'RefreshRight','Refrigerator','Remove','Right','ScaleToOriginal','School','Search',
  'Select','Sell','SemiSelect','Service','Setting','SetUp','Share','Ship','Shopping',
  'ShoppingBag','ShoppingCart','ShoppingFull','Silhouettes','Soccer','Sort','SortDown',
  'SortUp','Stamp','Star','StarFilled','Stopwatch','SuccessFilled','Sugar','Suitcase',
  'Sunrise','Switch','TakeawayBox','Tennis','Ticket','TimePicker','Timer','Tickets',
  'Tools','Top','Tophat','TrendCharts','Trophy','TrophyBase','TurnOff','Umbrella',
  'Unlock','Upload','Upload2','User','UserFilled','Van','VideoCamera','VideoPause',
  'VideoPlay','View','Wallet','WarnTriangle','Warning','WarningFilled','Watch','WindPower',
  'ZoomIn','ZoomOut','Fries','GobletFull','GobletSquare','GoldMedal','GoodsInfo',
  'Headset','Help','House','Ice','InfoFilled','Iphone','Key','KnifeFork','Lady',
  'Lightning','List','Loading','Lock','MagicStick','Magnet','Male','MapLocation',
  'Memo','Micon','Mime','Microphone','Minus','MobilePhone','Moon','More','MoreFilled',
]

// 通用 stubs
export const commonStubs: Record<string, Component> = {
  // stub 行的字段集是"各页面列插槽读过的字段的并集"：页面模板对 stub 行求值，
  // 缺谁谁就在渲染期抛 unhandled error（vitest --coverage 会把它判成失败）——
  // 新页面的列字段请顺手补进来。
  ElTable: defineComponent({
    data() { return { row: { changeType: 1, averageScore: 4.5, amount: 100, score: 10, balance: 100, status: 1, type: 'spam', level: 1, sort: 1, postCount: 0, direction: 'CREDIT', slot: 'AVAILABLE', sourceType: 'TOP_UP', amountMinor: 0, currency: 'CNY', balanceAfterMinor: 0, businessEventId: '', occurredAt: '', accountTail: '', reversalOfTail: '', metricDate: '', tenantId: '999901', metric: 'content_created', value: 3, actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }] } } },
    template: '<div class="el-table"><slot :row="row" :index="0" /><slot name="default" :row="row" /></div>',
  }),
  ElTableColumn: defineComponent({
    data() { return { row: { changeType: 1, averageScore: 4.5, amount: 100, score: 10, balance: 100, status: 1, type: 'spam', level: 1, sort: 1, postCount: 0, direction: 'CREDIT', slot: 'AVAILABLE', sourceType: 'TOP_UP', amountMinor: 0, currency: 'CNY', balanceAfterMinor: 0, businessEventId: '', occurredAt: '', accountTail: '', reversalOfTail: '', metricDate: '', tenantId: '999901', metric: 'content_created', value: 3, actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }] } } },
    template: '<div class="el-table-column"><slot :row="row" :index="0" /></div>',
  }),
  ElPagination: defineComponent({ template: '<div class="el-pagination" />' }),
  ElButton: defineComponent({ template: '<button @click="$emit(\'click\')"><slot /></button>' }),
  ElInput: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input v-bind="$attrs" />' }),
  ElSelect: defineComponent({ template: '<select><slot /></select>' }),
  ElOption: defineComponent({ template: '<option />' }),
  ElOptionGroup: defineComponent({ props: ['label'], template: '<optgroup :label="label"><slot /></optgroup>' }),
  ElTag: defineComponent({ template: '<span class="el-tag"><slot /></span>' }),
  ElCard: defineComponent({ template: '<div class="el-card"><slot /><template v-if="$slots.header"><div class="el-card__header"><slot name="header" /></div></template></div>' }),
  ElRow: defineComponent({ template: '<div class="el-row"><slot /></div>' }),
  ElCol: defineComponent({ template: '<div class="el-col"><slot /></div>' }),
  ElEmpty: defineComponent({ props: ['description'], template: '<div class="el-empty" />' }),
  ElDialog: defineComponent({ props: ['modelValue'], template: '<div class="el-dialog" v-if="modelValue"><slot /></div>' }),
  ElDrawer: defineComponent({ props: ['modelValue'], template: '<div class="el-drawer" v-if="modelValue"><slot /></div>' }),
  ElForm: defineComponent({ template: '<div class="el-form"><slot /></div>' }),
  ElFormItem: defineComponent({ template: '<div class="el-form-item"><slot /></div>' }),
  ElImage: defineComponent({ template: '<img />' }),
  ElUpload: defineComponent({ template: '<div><slot /></div>' }),
  ElIcon: defineComponent({ template: '<i><slot /></i>' }),
  ElTooltip: defineComponent({ template: '<span><slot /></span>' }),
  ElSwitch: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input type="checkbox" v-bind="$attrs" />' }),
  ElDatePicker: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input v-bind="$attrs" />' }),
  ElRadioGroup: defineComponent({ template: '<div class="el-radio-group"><slot /></div>' }),
  ElRadio: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input type="radio" v-bind="$attrs" />' }),
  // 渲染 value 为同名 attribute：筛选按钮排的值域门禁要逐枚断言（local-filter-gating）。
  ElRadioButton: defineComponent({
    props: { value: { type: String, default: '' } },
    template: '<label class="el-radio-button" :value="value"><slot /></label>',
  }),
  ElDescriptions: defineComponent({ template: '<div class="el-descriptions"><slot /></div>' }),
  ElDescriptionsItem: defineComponent({ template: '<div class="el-descriptions-item"><slot /></div>' }),
  ElStatistic: defineComponent({ inheritAttrs: false, props: ['value', 'title', 'prefix', 'suffix'], template: '<div class="el-statistic" />' }),
  ElProgress: defineComponent({ template: '<div class="el-progress" />' }),
  ElBadge: defineComponent({ template: '<span class="el-badge"><slot /></span>' }),
  ElTabs: defineComponent({ template: '<div class="el-tabs"><slot /></div>' }),
  ElTabPane: defineComponent({ template: '<div class="el-tab-pane"><slot /></div>' }),
  ElCollapse: defineComponent({ template: '<div class="el-collapse"><slot /></div>' }),
  ElCollapseItem: defineComponent({ template: '<div class="el-collapse-item"><slot /></div>' }),
  ElDivider: defineComponent({ template: '<hr />' }),
  ElAlert: defineComponent({ template: '<div class="el-alert"><slot /></div>' }),
  ElTree: defineComponent({ template: '<div class="el-tree" />' }),
  ElCheckboxGroup: defineComponent({ template: '<div><slot /></div>' }),
  ElCheckbox: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input type="checkbox" v-bind="$attrs" />' }),
  ElAvatar: defineComponent({ props: ['size'], template: '<div class="el-avatar"><slot /></div>' }),
  ElButtonGroup: defineComponent({ template: '<div class="el-button-group"><slot /></div>' }),
  ElSegmented: defineComponent({ props: ['modelValue', 'options'], template: '<div class="el-segmented"><slot /></div>' }),
  ElText: defineComponent({ template: '<span class="el-text"><slot /></span>' }),
  ElDropdown: defineComponent({ template: '<div class="el-dropdown"><slot /></div>' }),
  ElDropdownMenu: defineComponent({ template: '<div><slot /></div>' }),
  ElDropdownItem: defineComponent({ template: '<div><slot /></div>' }),
  ElConfigProvider: defineComponent({ template: '<div><slot /></div>' }),
  ElContainer: defineComponent({ template: '<div class="el-container"><slot /></div>' }),
  ElHeader: defineComponent({ template: '<div class="el-header"><slot /></div>' }),
  ElAside: defineComponent({ template: '<div class="el-aside"><slot /></div>' }),
  ElMain: defineComponent({ template: '<div class="el-main"><slot /></div>' }),
  ElFooter: defineComponent({ template: '<div class="el-footer"><slot /></div>' }),
  ElMenu: defineComponent({ template: '<div class="el-menu"><slot /></div>' }),
  ElMenuItem: defineComponent({ template: '<div class="el-menu-item"><slot /></div>' }),
  ElSubMenu: defineComponent({ template: '<div class="el-sub-menu"><slot /></div>' }),
  ElScrollbar: defineComponent({ template: '<div class="el-scrollbar"><slot /></div>' }),
  ElBreadcrumb: defineComponent({ template: '<div class="el-breadcrumb"><slot /></div>' }),
  ElBreadcrumbItem: defineComponent({ template: '<span class="el-breadcrumb-item"><slot /></span>' }),
  RouterView: defineComponent({ template: '<div class="router-view" />' }),
  CrudTable: defineComponent({ setup() { return { refresh: () => undefined, reset: () => undefined, loadData: () => undefined } }, template: '<div class="crud-table" />' }),
  ElSpace: defineComponent({ template: '<div class="el-space"><slot /></div>' }),
  ElInputNumber: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input type="number" v-bind="$attrs" />' }),
  ElRate: defineComponent({ template: '<div class="el-rate" />' }),
  ElSlider: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input type="range" v-bind="$attrs" />' }),
  ElColorPicker: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input type="color" v-bind="$attrs" />' }),
  ElTimePicker: defineComponent({ inheritAttrs: false, props: ['modelValue', 'size'], template: '<input v-bind="$attrs" />' }),
  ElCarousel: defineComponent({ template: '<div class="el-carousel"><slot /></div>' }),
  ElCarouselItem: defineComponent({ template: '<div><slot /></div>' }),
  ElSkeleton: defineComponent({ template: '<div><slot /></div>' }),
  ElResult: defineComponent({ template: '<div><slot /></div>' }),
  ElAffix: defineComponent({ template: '<div><slot /></div>' }),
  ElBacktop: defineComponent({ template: '<div />' }),
  ElSteps: defineComponent({ template: '<div class="el-steps"><slot /></div>' }),
  ElStep: defineComponent({ template: '<div class="el-step"><slot /></div>' }),
  ElTimeline: defineComponent({ template: '<div class="el-timeline"><slot /></div>' }),
  ElTimelineItem: defineComponent({ template: '<div class="el-timeline-item"><slot /></div>' }),
  ElCascade: defineComponent({ template: '<div><slot /></div>' }),
  ElPopover: defineComponent({ template: '<div><slot /></div>' }),
  ElPopconfirm: defineComponent({ inheritAttrs: false, props: ['title'], emits: ['confirm', 'cancel'], template: '<div class="el-popconfirm"><slot /><slot name="reference" /></div>' }),
  ElWatermark: defineComponent({ template: '<div><slot /></div>' }),
  ErrorBoundary: defineComponent({ template: '<div class="error-boundary"><slot /></div>' }),
  BlockRenderers: defineComponent({ template: '<div class="block-renderers" />' }),
}

// 通用 directives
export const commonDirectives = {
  loading: { mounted: () => undefined, updated: () => undefined, unmounted: () => undefined },
}

// 构建全局配置
export function createGlobalConfig(overrides: { stubs?: Record<string, Component> } = {}): MountingOptions<Record<string, unknown>> {
  return {
    global: {
      stubs: { ...commonStubs, ...overrides.stubs },
      directives: commonDirectives,
      // 每次 mount 独立 Pinia 实例：dashboard/布局等组件在 setup 中调用 useAppStore/useAuthStore
      // i18n 由 vitest.setup.ts 的 config.global.plugins 统一装（每 app 一个实例）
      plugins: [createPinia()],
    },
  }
}

// 通用 icon mock
export function createIconMock(): Record<string, Component> {
  const mock: Record<string, Component> = {}
  for (const name of allIconNames) {
    mock[name] = makeIcon(name)
  }
  return mock
}
