import type { ComponentConfig } from './types'
import { commonAdvancedProps } from './common-props'

export const advancedComponents: ComponentConfig[] = [
  {
    type: 'float-button', name: '悬浮按钮', icon: 'Aim', category: 'advanced', description: '浮动操作按钮',
    defaultProps: { icon: '➕', text: '', bgColor: '#4f46e5', textColor: '#fff', position: 'bottom-right', offsetBottom: 80, offsetSide: 24, size: 48, actionType: 'navigate', actionUrl: '/pages/publish/index', marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, paddingTop: 0, paddingBottom: 0, borderRadius: 50, borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'icon', label: '图标', type: 'icon-picker', default: '➕', group: '内容' },
      { key: 'text', label: '文字(可选)', type: 'text', default: '', group: '内容' },
      { key: 'position', label: '位置', type: 'select', options: [{ label: '右下', value: 'bottom-right' }, { label: '左下', value: 'bottom-left' }, { label: '右上', value: 'top-right' }, { label: '左上', value: 'top-left' }], default: 'bottom-right', group: '位置' },
      { key: 'offsetBottom', label: '底部偏移', type: 'slider', min: 0, max: 200, step: 4, default: 80, group: '位置' },
      { key: 'offsetSide', label: '侧边偏移', type: 'slider', min: 0, max: 100, step: 4, default: 24, group: '位置' },
      { key: 'size', label: '按钮大小', type: 'slider', min: 32, max: 80, step: 4, default: 48, group: '样式' },
      { key: 'actionType', label: '点击行为', type: 'select', options: [{ label: '跳转页面', value: 'navigate' }, { label: '无', value: 'none' }], default: 'navigate', group: '交互' },
      { key: 'actionUrl', label: '跳转路径', type: 'link-picker', default: '/pages/publish/index', group: '交互' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'html', name: '自定义HTML', icon: 'Document', category: 'advanced', description: '自定义HTML代码',
    defaultProps: { html: '<div style="text-align:center;color:#4f46e5;padding:12px;">自定义HTML内容</div>', marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, paddingTop: 0, paddingBottom: 0, borderRadius: 0, bgColor: 'transparent', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'html', label: 'HTML代码', type: 'rich-text', default: '', group: '代码' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'ad-banner', name: '广告位', icon: 'Star', category: 'advanced', description: '可点击的广告横幅',
    defaultProps: { src: '', height: 80, actionType: 'navigate', actionUrl: '', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 0, paddingBottom: 0, borderRadius: 12, bgColor: 'transparent', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'src', label: '广告图', type: 'image', default: '', group: '内容' },
      { key: 'height', label: '高度', type: 'slider', min: 40, max: 300, step: 1, default: 80, group: '样式' },
      { key: 'actionType', label: '点击行为', type: 'select', options: [{ label: '跳转页面', value: 'navigate' }, { label: '打开网页', value: 'webview' }, { label: '无', value: 'none' }], default: 'navigate', group: '交互' },
      { key: 'actionUrl', label: '跳转路径', type: 'link-picker', default: '', group: '交互' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'step-guide', name: '步骤指引', icon: 'Guide', category: 'advanced', description: '分步引导流程',
    defaultProps: { steps: [{ title: '步骤一', desc: '描述内容', icon: '1️⃣' }, { title: '步骤二', desc: '描述内容', icon: '2️⃣' }, { title: '步骤三', desc: '描述内容', icon: '3️⃣' }], direction: 'vertical', activeColor: '#4f46e5', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 16, paddingBottom: 16, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'steps', label: '步骤列表', type: 'list', default: [], group: '内容', itemFields: [
        { key: 'icon', label: '图标', type: 'icon-picker' }, { key: 'title', label: '标题', type: 'text' }, { key: 'desc', label: '描述', type: 'text' },
      ]},
      { key: 'direction', label: '方向', type: 'select', options: [{ label: '纵向', value: 'vertical' }, { label: '横向', value: 'horizontal' }], default: 'vertical', group: '样式' },
      { key: 'activeColor', label: '主色调', type: 'color', default: '#4f46e5', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'data-stats', name: '数据统计', icon: 'DataAnalysis', category: 'advanced', description: '数字统计卡片组',
    defaultProps: { stats: [{ label: '今日新增', value: '128', unit: '人', icon: '👤' }, { label: '帖子总数', value: '1,024', unit: '篇', icon: '📝' }, { label: '交易额', value: '5,680', unit: '元', icon: '💰' }], columns: 3, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 16, paddingBottom: 16, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'stats', label: '统计数据', type: 'list', default: [], group: '内容', itemFields: [
        { key: 'icon', label: '图标', type: 'icon-picker' }, { key: 'label', label: '标签', type: 'text' }, { key: 'value', label: '数值', type: 'text' }, { key: 'unit', label: '单位', type: 'text' },
      ]},
      { key: 'columns', label: '列数', type: 'slider', min: 2, max: 4, step: 1, default: 3, group: '样式' },
      ...commonAdvancedProps,
    ],
  },
]
