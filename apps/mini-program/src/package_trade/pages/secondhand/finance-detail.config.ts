export default definePageConfig({
  navigationStyle: 'custom',
  // BUG-15修复: 移除 enablePullDownRefresh — 刷新已由 scroll-view refresher 实现，
  // 页面级配置无 usePullDownRefresh 处理器会导致下拉动画无法停止
})
