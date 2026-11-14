export default definePageConfig({
  // 协议页的正式标题由页面按 docKey 动态回写（用户协议 / 隐私政策 / 骑手协议…）；
  // 这里只留兜底：此前写空串，加载中/空态时 H5 全局返回栏只剩一个返回箭头，浏览器标签也没有标题。
  navigationBarTitleText: '协议与政策',
  enablePullDownRefresh: false,
})
