import type { ComponentConfig } from './types'
import { commonAdvancedProps } from './common-props'

export const layoutComponents: ComponentConfig[] = [
  {
    type: 'grid', name: '宫格导航', icon: 'Grid', category: 'layout', description: '图标式导航宫格',
    defaultProps: {
      columns: 4, items: [
        { icon: '🎒', text: '跑腿', url: '/package_errand/pages/errand-list/index' },
        { icon: '🎉', text: '组局', url: '/package_trade/pages/party-list/index' },
        { icon: '🛍️', text: '二手', url: '/package_trade/pages/secondhand/index' },
        { icon: '📝', text: '发帖', url: '/pages/publish/index' },
        { icon: '🏆', text: '评分', url: '/package_rating/pages/rating-list/index' },
        { icon: '🎰', text: '抽奖', url: '/pages/lottery/index' },
        { icon: '💬', text: '消息', url: '/pages/message/index' },
        { icon: '👤', text: '我的', url: '/pages/mine/index' },
      ],
      bgColor: '#ffffff', textColor: '#333', iconSize: 28, textSize: 12,
      marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0,
      paddingTop: 16, paddingBottom: 16, borderRadius: 0,
      borderColor: 'transparent', borderWidth: 0,
    },
    propsConfig: [
      { key: 'items', label: '导航项', type: 'list', default: [], group: '内容', itemFields: [
        { key: 'icon', label: '图标', type: 'icon-picker' }, { key: 'text', label: '文字', type: 'text' }, { key: 'url', label: '跳转链接', type: 'link-picker' },
      ]},
      { key: 'columns', label: '列数', type: 'slider', min: 2, max: 5, step: 1, default: 4, group: '样式' },
      { key: 'iconSize', label: '图标大小', type: 'slider', min: 16, max: 48, step: 1, default: 28, group: '样式' },
      { key: 'textSize', label: '文字大小', type: 'slider', min: 10, max: 16, step: 1, default: 12, group: '样式' },
      { key: 'textColor', label: '文字颜色', type: 'color', default: '#333', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'divider', name: '分割线', icon: 'Minus', category: 'layout', description: '视觉分隔',
    defaultProps: { color: '#e8e8e8', height: 1, margin: 8, dashed: false, marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, paddingTop: 0, paddingBottom: 0, borderRadius: 0, bgColor: 'transparent', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'color', label: '颜色', type: 'color', default: '#e8e8e8', group: '样式' },
      { key: 'height', label: '粗细', type: 'slider', min: 1, max: 20, step: 1, default: 1, group: '样式' },
      { key: 'margin', label: '上下间距', type: 'slider', min: 0, max: 40, step: 1, default: 8, group: '样式' },
      { key: 'dashed', label: '虚线', type: 'switch', default: false, group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'spacer', name: '间距', icon: 'Operation', category: 'layout', description: '空白间距',
    defaultProps: { height: 16, bgColor: '#f5f5f5', marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, paddingTop: 0, paddingBottom: 0, borderRadius: 0, borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'height', label: '高度', type: 'slider', min: 1, max: 100, step: 1, default: 16, group: '样式' },
      { key: 'bgColor', label: '背景色', type: 'color', default: '#f5f5f5', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'tabs', name: '标签页', icon: 'Files', category: 'layout', description: '可切换的标签页',
    defaultProps: { tabs: [{ text: '最新', url: '' }, { text: '热门', url: '' }, { text: '关注', url: '' }], activeColor: '#4f46e5', inactiveColor: '#999', type: 'line', fixed: false, marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, paddingTop: 0, paddingBottom: 0, borderRadius: 0, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'tabs', label: '标签列表', type: 'list', default: [], group: '内容', itemFields: [
        { key: 'text', label: '文字', type: 'text' }, { key: 'url', label: '跳转链接', type: 'link-picker' },
      ]},
      { key: 'type', label: '样式类型', type: 'select', options: [{ label: '线条', value: 'line' }, { label: '卡片', value: 'card' }, { label: '胶囊', value: 'pill' }], default: 'line', group: '样式' },
      { key: 'activeColor', label: '选中色', type: 'color', default: '#4f46e5', group: '样式' },
      { key: 'inactiveColor', label: '未选中色', type: 'color', default: '#999', group: '样式' },
      { key: 'fixed', label: '吸顶', type: 'switch', default: false, group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'card', name: '卡片容器', icon: 'Postcard', category: 'layout', description: '可嵌套内容的卡片',
    defaultProps: { title: '卡片标题', showTitle: true, titleColor: '#333', shadow: true, bodyPadding: 12, content: '卡片内容', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 12, paddingBottom: 12, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'showTitle', label: '显示标题', type: 'switch', default: true, group: '内容' },
      { key: 'title', label: '标题', type: 'text', default: '卡片标题', group: '内容' },
      { key: 'content', label: '内容', type: 'textarea', default: '卡片内容', group: '内容' },
      { key: 'shadow', label: '阴影', type: 'switch', default: true, group: '样式' },
      { key: 'bodyPadding', label: '内容内边距', type: 'slider', min: 0, max: 32, step: 1, default: 12, group: '样式' },
      { key: 'titleColor', label: '标题颜色', type: 'color', default: '#333', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'flex', name: '弹性布局', icon: 'Operation', category: 'layout', description: '横向 / 纵向弹性排列，支持嵌套子组件',
    defaultProps: { direction: 'row', justify: 'space-between', align: 'center', gap: 8, children: [{ text: '左', bgColor: '#e8f0ff', flex: 1 }, { text: '中', bgColor: '#fff0e6', flex: 1 }, { text: '右', bgColor: '#e8fff0', flex: 1 }], marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12, paddingTop: 12, paddingBottom: 12, borderRadius: 0, bgColor: 'transparent', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'children', label: '子元素', type: 'list', default: [], group: '内容', itemFields: [
        { key: 'text', label: '文字', type: 'text' },
        { key: 'bgColor', label: '背景色', type: 'color' },
        { key: 'flex', label: '弹性比例(0=固定宽度)', type: 'number', default: 1 },
        { key: 'width', label: '固定宽度(flex=0时生效)', type: 'number', default: 0 },
        { key: 'height', label: '高度', type: 'number', default: 0 },
        { key: 'align', label: '子元素对齐', type: 'select', options: [{ label: '默认', value: '' }, { label: '起始', value: 'flex-start' }, { label: '居中', value: 'center' }, { label: '末尾', value: 'flex-end' }], default: '' },
      ]},
      { key: 'direction', label: '方向', type: 'select', options: [{ label: '横向', value: 'row' }, { label: '纵向', value: 'column' }], default: 'row', group: '样式' },
      { key: 'justify', label: '主轴对齐', type: 'select', options: [{ label: '起始', value: 'flex-start' }, { label: '居中', value: 'center' }, { label: '末尾', value: 'flex-end' }, { label: '两端', value: 'space-between' }, { label: '均分', value: 'space-around' }], default: 'space-between', group: '样式' },
      { key: 'align', label: '交叉对齐', type: 'select', options: [{ label: '起始', value: 'flex-start' }, { label: '居中', value: 'center' }, { label: '末尾', value: 'flex-end' }], default: 'center', group: '样式' },
      { key: 'gap', label: '间距', type: 'slider', min: 0, max: 30, step: 1, default: 8, group: '样式' },
      ...commonAdvancedProps,
    ],
  },
]
