import type { ComponentConfig } from './types'
import { commonAdvancedProps } from './common-props'

export const basicComponents: ComponentConfig[] = [
  {
    type: 'text', name: '文本', icon: 'Document', category: 'basic', description: '富文本内容展示',
    defaultProps: {
      content: '这是一段文本', fontSize: 14, color: '#333333', fontWeight: 'normal',
      textAlign: 'left', lineHeight: 1.6, letterSpacing: 0, bgColor: 'transparent',
      marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12,
      paddingTop: 8, paddingBottom: 8, borderRadius: 0, borderColor: 'transparent', borderWidth: 0,
    },
    propsConfig: [
      { key: 'content', label: '内容', type: 'textarea', default: '文本内容', group: '内容' },
      { key: 'fontSize', label: '字号', type: 'slider', min: 10, max: 48, step: 1, default: 14, group: '文字' },
      { key: 'color', label: '颜色', type: 'color', default: '#333333', group: '文字' },
      { key: 'fontWeight', label: '粗细', type: 'select', options: [{ label: '正常', value: 'normal' }, { label: '加粗', value: 'bold' }, { label: '特粗', value: '900' }], default: 'normal', group: '文字' },
      { key: 'textAlign', label: '对齐', type: 'select', options: [{ label: '左', value: 'left' }, { label: '中', value: 'center' }, { label: '右', value: 'right' }], default: 'left', group: '文字' },
      { key: 'lineHeight', label: '行高', type: 'slider', min: 1, max: 3, step: 0.1, default: 1.6, group: '文字', advanced: true },
      { key: 'letterSpacing', label: '字间距', type: 'slider', min: -2, max: 10, step: 0.5, default: 0, group: '文字', advanced: true },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'title', name: '标题', icon: 'Tickets', category: 'basic', description: '带样式的标题文字',
    defaultProps: {
      content: '标题', fontSize: 20, color: '#1a1a1a', fontWeight: 'bold',
      textAlign: 'left', subTitle: '', subColor: '#999',
      marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12,
      paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: 'transparent',
      borderColor: 'transparent', borderWidth: 0,
      showDivider: false, dividerColor: '#e8e8e8',
    },
    propsConfig: [
      { key: 'content', label: '标题', type: 'text', default: '标题', group: '内容' },
      { key: 'subTitle', label: '副标题', type: 'text', default: '', group: '内容' },
      { key: 'fontSize', label: '字号', type: 'slider', min: 14, max: 36, step: 1, default: 20, group: '样式' },
      { key: 'color', label: '颜色', type: 'color', default: '#1a1a1a', group: '样式' },
      { key: 'subColor', label: '副标题色', type: 'color', default: '#999', group: '样式' },
      { key: 'textAlign', label: '对齐', type: 'select', options: [{ label: '左', value: 'left' }, { label: '中', value: 'center' }, { label: '右', value: 'right' }], default: 'left', group: '样式' },
      { key: 'showDivider', label: '显示分割线', type: 'switch', default: false, group: '样式' },
      { key: 'dividerColor', label: '分割线色', type: 'color', default: '#e8e8e8', group: '样式', advanced: true },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'button', name: '按钮', icon: 'Pointer', category: 'basic', description: '可点击跳转的按钮',
    defaultProps: {
      text: '按钮', bgColor: '#4f46e5', textColor: '#ffffff', round: true,
      fontSize: 14, bold: false, fullWidth: true,
      actionType: 'navigate', actionUrl: '', actionParams: '',
      marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12,
      paddingTop: 10, paddingBottom: 10, borderRadius: 8,
      borderColor: 'transparent', borderWidth: 0,
    },
    propsConfig: [
      { key: 'text', label: '按钮文字', type: 'text', default: '按钮', group: '内容' },
      { key: 'bgColor', label: '背景色', type: 'color', default: '#4f46e5', group: '样式' },
      { key: 'textColor', label: '文字色', type: 'color', default: '#ffffff', group: '样式' },
      { key: 'fontSize', label: '字号', type: 'slider', min: 10, max: 24, step: 1, default: 14, group: '样式' },
      { key: 'bold', label: '加粗', type: 'switch', default: false, group: '样式' },
      { key: 'round', label: '圆角按钮', type: 'switch', default: true, group: '样式' },
      { key: 'fullWidth', label: '宽度撑满', type: 'switch', default: true, group: '样式' },
      { key: 'actionType', label: '点击行为', type: 'select', options: [
        { label: '跳转页面', value: 'navigate' }, { label: '重定向', value: 'redirectTo' },
        { label: '切换Tab', value: 'switchTab' }, { label: '打开网页', value: 'webview' },
        { label: '拨打电话', value: 'call' }, { label: '无', value: 'none' },
      ], default: 'navigate', group: '交互' },
      { key: 'actionUrl', label: '跳转路径', type: 'link-picker', default: '', group: '交互' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'rich-text', name: '富文本', icon: 'EditPen', category: 'basic', description: '支持HTML格式的富文本',
    defaultProps: {
      html: '<p>支持<strong>富文本</strong>编辑</p>',
      fontSize: 14, color: '#333',
      marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12,
      paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: 'transparent',
      borderColor: 'transparent', borderWidth: 0,
    },
    propsConfig: [
      { key: 'html', label: 'HTML内容', type: 'rich-text', default: '<p>富文本内容</p>', group: '内容' },
      { key: 'fontSize', label: '字号', type: 'slider', min: 10, max: 32, step: 1, default: 14, group: '样式' },
      { key: 'color', label: '颜色', type: 'color', default: '#333', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
]
