export default definePageConfig({
  navigationBarTitleText: '跑腿订单',
  // 下拉刷新：订单状态/接单/证据由服务端推进，用户可随时拉取最新事实（与 useDidShow 静默刷新同源）
  enablePullDownRefresh: true,
})
