export default definePageConfig({
  navigationStyle: 'custom',
  enablePullDownRefresh: true,
  // Skyline 渲染下页面可分享必须显式声明（同 errand-detail P1-5）
  enableShareAppMessage: true,
  enableShareTimeline: true,
})
