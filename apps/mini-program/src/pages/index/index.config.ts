export default definePageConfig({
  navigationStyle: 'custom',
  enablePullDownRefresh: true,
  backgroundColor: '#f4f4f7',
  // 回弹区与内容同色，暗色下由 themeStore 通过 setBackgroundColor 覆盖
  backgroundColorTop: '#f4f4f7',
  backgroundColorBottom: '#f4f4f7',
  onReachBottomDistance: 300,
})
