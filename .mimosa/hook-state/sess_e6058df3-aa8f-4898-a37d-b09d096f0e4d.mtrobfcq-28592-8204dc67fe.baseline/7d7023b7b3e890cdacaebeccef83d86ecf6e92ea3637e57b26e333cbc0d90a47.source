import type { ComponentConfig } from './types'
import { commonAdvancedProps } from './common-props'

export const mediaComponents: ComponentConfig[] = [
  {
    type: 'image', name: '图片', icon: 'Picture', category: 'media', description: '单张图片展示',
    defaultProps: {
      src: '', width: '100%', height: 120, mode: 'aspectFill',
      marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12,
      paddingTop: 0, paddingBottom: 0, borderRadius: 8, bgColor: 'transparent',
      borderColor: 'transparent', borderWidth: 0,
      actionType: 'none', actionUrl: '',
    },
    propsConfig: [
      { key: 'src', label: '图片地址', type: 'image', default: '', group: '内容' },
      { key: 'width', label: '宽度', type: 'select', options: [{ label: '100%', value: '100%' }, { label: '自适应', value: 'auto' }, { label: '固定200px', value: '200px' }], default: '100%', group: '样式' },
      { key: 'height', label: '高度', type: 'slider', min: 40, max: 500, step: 1, default: 120, group: '样式' },
      { key: 'mode', label: '裁剪模式', type: 'select', options: [{ label: '填充', value: 'aspectFill' }, { label: '适应', value: 'aspectFit' }, { label: '拉伸', value: 'scaleToFill' }, { label: '居中', value: 'center' }], default: 'aspectFill', group: '样式' },
      { key: 'actionType', label: '点击行为', type: 'select', options: [{ label: '跳转页面', value: 'navigate' }, { label: '打开网页', value: 'webview' }, { label: '无', value: 'none' }], default: 'none', group: '交互' },
      { key: 'actionUrl', label: '跳转路径', type: 'link-picker', default: '', group: '交互' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'carousel', name: '轮播图', icon: 'PictureFilled', category: 'media', description: '图片轮播 / banner广告位',
    defaultProps: {
      images: [
        { src: 'https://img.zcool.cn/community/01a3a5d5b4e3a4a801214168a3e0c6.jpg@1280w_1l_2o_100sh.jpg', url: '' },
        { src: 'https://img.zcool.cn/community/01d881d5f1e368a801215aa8593a89.jpg@1280w_1l_2o_100sh.jpg', url: '' },
      ],
      height: 160, interval: 3000, autoplay: true, circular: true, indicatorDots: true,
      marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12,
      paddingTop: 0, paddingBottom: 0, borderRadius: 12, bgColor: 'transparent',
      borderColor: 'transparent', borderWidth: 0,
    },
    propsConfig: [
      { key: 'images', label: '轮播图片', type: 'list', default: [], group: '内容', itemFields: [
        { key: 'src', label: '图片', type: 'image' }, { key: 'url', label: '跳转链接', type: 'link-picker' },
      ]},
      { key: 'height', label: '高度', type: 'slider', min: 80, max: 500, step: 1, default: 160, group: '样式' },
      { key: 'interval', label: '切换间隔(ms)', type: 'number', default: 3000, group: '样式' },
      { key: 'autoplay', label: '自动播放', type: 'switch', default: true, group: '样式' },
      { key: 'circular', label: '循环播放', type: 'switch', default: true, group: '样式' },
      { key: 'indicatorDots', label: '显示指示点', type: 'switch', default: true, group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'video', name: '视频', icon: 'VideoPlay', category: 'media', description: '视频播放器',
    defaultProps: {
      src: '', poster: '', autoplay: false, loop: false, controls: true, height: 200,
      marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12,
      paddingTop: 0, paddingBottom: 0, borderRadius: 8, bgColor: '#000',
      borderColor: 'transparent', borderWidth: 0,
    },
    propsConfig: [
      { key: 'src', label: '视频地址', type: 'text', default: '', group: '内容' },
      { key: 'poster', label: '封面图', type: 'image', default: '', group: '内容' },
      { key: 'height', label: '高度', type: 'slider', min: 100, max: 500, step: 1, default: 200, group: '样式' },
      { key: 'autoplay', label: '自动播放', type: 'switch', default: false, group: '播放' },
      { key: 'loop', label: '循环播放', type: 'switch', default: false, group: '播放' },
      { key: 'controls', label: '显示控件', type: 'switch', default: true, group: '播放' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'image-group', name: '图片组', icon: 'Files', category: 'media', description: '多图组合展示',
    defaultProps: {
      images: [], layout: 'grid', columns: 3, gap: 8, height: 100, mode: 'aspectFill',
      marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12,
      paddingTop: 0, paddingBottom: 0, borderRadius: 8, bgColor: 'transparent',
      borderColor: 'transparent', borderWidth: 0,
    },
    propsConfig: [
      { key: 'images', label: '图片列表', type: 'list', default: [], group: '内容', itemFields: [
        { key: 'src', label: '图片', type: 'image' }, { key: 'url', label: '跳转链接', type: 'link-picker' },
      ]},
      { key: 'layout', label: '布局', type: 'select', options: [{ label: '宫格', value: 'grid' }, { label: '横向滚动', value: 'scroll' }], default: 'grid', group: '样式' },
      { key: 'columns', label: '列数', type: 'slider', min: 2, max: 5, step: 1, default: 3, group: '样式' },
      { key: 'gap', label: '间距', type: 'slider', min: 0, max: 20, step: 1, default: 8, group: '样式' },
      { key: 'height', label: '图片高度', type: 'slider', min: 60, max: 300, step: 1, default: 100, group: '样式' },
      { key: 'mode', label: '裁剪模式', type: 'select', options: [{ label: '填充', value: 'aspectFill' }, { label: '适应', value: 'aspectFit' }], default: 'aspectFill', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
]
