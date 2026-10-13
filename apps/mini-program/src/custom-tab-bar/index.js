/* eslint-disable */
/* 微信原生自定义底栏组件：wx/Component 为小程序运行时全局，ESLint 不适用。 */
// 飞鸽校园 weapp 自定义 tabBar（Threads 式五槽、配置驱动）
// 槽位读 feige_nav_config_v1 —— 与 H5 底栏同一配置契约；兼容 Taro 包装格式 {"data":...}。
// 图标 = 内置线性 SVG（URI-encoded data URI，供内联 style 使用）；颜色随系统深浅色。
// 导航分流：主包 tab 页（feed/dm-list/profile）走 switchTab；发布页走
// navigateTo——推入页不显示底栏（原生 tabBar 只在 tab 页渲染），正是 Threads 口径。
// 通知槽指向分包页 /v2/pages-trade/notifications（非 tab 页，同样 navigateTo）。
// 图标 path（2026-10-09 实测 threads.com 底栏官方 path，实心 fill 渲染；errand 闪电为校园特有手绘）
const ICON_PATHS = {
  home: 'M13.4056 3.72522C12.5838 3.06783 11.4162 3.06783 10.5944 3.72522L4.28209 8.7751C3.62975 9.29697 3.25 10.0871 3.25 10.9225V18C3.25 19.5188 4.48122 20.75 6 20.75H18C19.5188 20.75 20.75 19.5188 20.75 18V10.9225C20.75 10.0871 20.3703 9.29697 19.7179 8.7751L13.4056 3.72522ZM9.0327 1.77305C10.7675 0.385221 13.2325 0.38522 14.9673 1.77305L21.2796 6.82293C22.525 7.81923 23.25 9.32762 23.25 10.9225V18C23.25 20.8995 20.8995 23.25 18 23.25H6C3.1005 23.25 0.75 20.8995 0.75 18V10.9225C0.75 9.32763 1.47497 7.81923 2.72035 6.82293L9.0327 1.77305Z',
  dm: 'M1.28991 6.08111C0.300992 2.49678 4.11016 -0.512612 7.36803 1.27936L20.9452 8.74811C23.5084 10.1583 23.5084 13.8418 20.9452 15.252L7.36803 22.7208C4.11015 24.5127 0.30101 21.5033 1.28991 17.919L2.92272 12.0001L1.28991 6.08111ZM5.17174 13.2501L3.70006 18.584C3.29928 20.0367 4.84259 21.2564 6.16295 20.5303L19.3973 13.2501H5.17174ZM6.16295 3.46979C4.84258 2.74374 3.29928 3.96344 3.70006 5.41607L5.17174 10.7501H19.3973L6.16295 3.46979Z',
  create: 'M13.25 3.00001C13.25 2.30965 12.6904 1.75001 12 1.75001C11.3096 1.75001 10.75 2.30965 10.75 3.00001V10.75H3C2.30964 10.75 1.75 11.3097 1.75 12C1.75 12.6904 2.30964 13.25 3 13.25H10.75V21C10.75 21.6904 11.3096 22.25 12 22.25C12.6904 22.25 13.25 21.6904 13.25 21V13.25H21C21.6904 13.25 22.25 12.6904 22.25 12C22.25 11.3097 21.6904 10.75 21 10.75H13.25V3.00001Z',
  notifications: 'M16.4045 1.50879C14.785 1.50879 13.2185 2.16259 12 3.30764C10.7815 2.16259 9.215 1.50879 7.5955 1.50879C3.41766 1.50879 0.5 4.62796 0.5 9.09411C0.5 13.7857 4.70617 18.9703 11.2153 22.3022C11.4605 22.428 11.7298 22.4912 11.9995 22.4912C12.2692 22.4912 12.5395 22.428 12.7847 22.3022C19.2938 18.9703 23.5 13.7857 23.5 9.09411C23.5 4.62796 20.5823 1.50879 16.4045 1.50879ZM12 19.9518C6.65166 17.1137 2.94684 12.6864 2.94684 9.09411C2.94684 5.97251 4.77133 3.95556 7.5955 3.95556C9.825 3.95556 11.0773 5.80961 12 7.26504C12.9227 5.80961 14.175 3.95556 16.4045 3.95556C19.2287 3.95556 21.0532 5.97251 21.0532 9.09411C21.0532 12.6864 17.3483 17.1137 12 19.9518Z',
  profile: 'M12 0.75C8.82431 0.75 6.25 3.32437 6.25 6.5C6.25 9.67563 8.82431 12.25 12 12.25C15.1757 12.25 17.75 9.67563 17.75 6.5C17.75 3.32437 15.1757 0.75 12 0.75ZM8.75 6.5C8.75 4.70507 10.205 3.25 12 3.25C13.795 3.25 15.25 4.70507 15.25 6.5C15.25 8.29493 13.795 9.75 12 9.75C10.205 9.75 8.75 8.29493 8.75 6.5ZM12.0003 13.75C6.97423 13.75 2.73384 17.086 1.30779 21.6254C1.10089 22.284 1.46707 22.9856 2.1257 23.1925C2.78432 23.3994 3.48596 23.0333 3.69287 22.3746C4.80482 18.835 8.10976 16.25 12.0003 16.25C15.8909 16.25 19.1958 18.835 20.3078 22.3746C20.5147 23.0333 21.2163 23.3994 21.8749 23.1925C22.5336 22.9856 22.8997 22.284 22.6928 21.6254C21.2668 17.086 17.0264 13.75 12.0003 13.75Z',
  errand: 'M13 2 3 14h9l-1 8 10-12h-9l1-8z',
}

const TAB_PAGES = ['/v2/pages/feed/index', '/v2/pages/dm-list/index', '/v2/pages/profile/index']

// F1 任务 1：五槽固定为 广场 / 消息 / 发布 / 通知 / 我的，与 H5 端 app.ts 的 DEFAULT_NAV
// 逐项同序同路径（两侧都有 spec 交叉校验，见 src/app.spec.ts）。
// 第 2 槽此前是「校园跑腿」，但 dm-list 才是登记在 app.config.ts tabBar.list 里的 tab 页——
// 结果消息页永远高亮不上（页面侧只能写 active:''）。跑腿入口改由「我的」页功能列表承担。
const DEFAULT_ITEMS = [
  { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
  { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
  { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
  { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index' },
  { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
]

// 校验逻辑与 H5 端 parseNavConfig 同构：key/icon/path 合法，至多 5 项
function parseNavConfig(raw) {
  if (!Array.isArray(raw)) return DEFAULT_ITEMS
  const items = []
  for (const it of raw) {
    if (!it || typeof it !== 'object') continue
    if (typeof it.key !== 'string' || typeof it.icon !== 'string' || !(it.icon in ICON_PATHS) || typeof it.path !== 'string' || !it.path.startsWith('/')) continue
    items.push({
      key: it.key,
      label: typeof it.label === 'string' ? it.label : '',
      icon: it.icon,
      path: it.path,
      raised: it.raised === true,
    })
    if (items.length >= 5) break
  }
  return items.length >= 1 ? items : DEFAULT_ITEMS
}

function loadNavConfig() {
  try {
    let raw = wx.getStorageSync('feige_nav_config_v1')
    if (!raw) return DEFAULT_ITEMS
    // Taro setStorageSync 的包装格式：{"data":<真实值>}（JSON 字符串或对象都可能）
    if (typeof raw === 'string') {
      try {
        const parsed = JSON.parse(raw)
        if (parsed && typeof parsed === 'object' && parsed.data !== undefined) raw = parsed.data
      } catch (e) { /* 非 JSON：按原值继续 */ }
    }
    if (typeof raw === 'string') {
      try { raw = JSON.parse(raw) } catch (e) { return DEFAULT_ITEMS }
    }
    return parseNavConfig(raw)
  } catch (e) {
    return DEFAULT_ITEMS
  }
}

// 官方图标为实心 fill path（threads.com 实测），不再走 stroke 线稿模板
function svgDataUri(path, color) {
  const svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="' + color + '"><path d="' + path + '"/></svg>'
  return 'url("data:image/svg+xml,' + encodeURIComponent(svg) + '")'
}

Component({
  options: { styleIsolation: 'isolated' },
  data: {
    items: [],
    active: '',
    theme: 'light',
    notifDot: false,
  },
  lifetimes: {
    attached() {
      this.applyTheme(wx.getAppBaseInfo ? wx.getAppBaseInfo().theme : 'light')
      this.initItems()
      this._themeHandler = (res) => this.applyTheme(res.theme)
      if (wx.onThemeChanged) wx.onThemeChanged(this._themeHandler)
    },
    detached() {
      if (wx.offThemeChanged && this._themeHandler) wx.offThemeChanged(this._themeHandler)
    },
  },
  methods: {
    applyTheme(theme) {
      const dark = theme === 'dark'
      this.setData({ theme: dark ? 'dark' : 'light' })
      this.renderIcons()
    },
    initItems() {
      this.setData({ items: loadNavConfig() })
      this.renderIcons()
    },
    // 图标按当前主题+激活态着色；active 由页面 onShow 经 setData({ active }) 同步
    renderIcons() {
      const dark = this.data.theme === 'dark'
      const fg = dark ? '#f5f5f7' : '#141414'
      const mut = '#999999'
      const active = this.data.active
      const items = this.data.items.map((item) => {
        const on = item.key === active
        const color = on ? fg : mut
        return Object.assign({}, item, { iconStyle: 'background-image:' + svgDataUri(ICON_PATHS[item.icon] || '', color) })
      })
      this.setData({ items })
    },
    onTap(e) {
      const key = e.currentTarget.dataset.key
      const path = e.currentTarget.dataset.path
      this.setData({ active: key })
      this.renderIcons()
      if (!path) return
      // 发布槽（组局 v1）："+" 先弹二选一——「发帖」「发布组局」；组局带 kind=PARTY 预选进发布页。
      // 只对默认配置的发布槽生效（路径指向 publish 页）；运营配置改指别的页面时按原样跳转。
      if (path.indexOf('/v2/pages/publish/index') === 0) {
        wx.showActionSheet({
          itemList: ['发帖', '发布组局'],
          success: (res) => {
            const url = res.tapIndex === 1 ? '/v2/pages/publish/index?kind=PARTY' : '/v2/pages/publish/index'
            wx.navigateTo({ url })
          },
          fail: () => { /* 用户取消选择：不打断，停留在原页 */ },
        })
        return
      }
      if (TAB_PAGES.some((p) => path.indexOf(p) === 0)) {
        wx.switchTab({ url: path })
      } else {
        wx.navigateTo({ url: path })
      }
    },
  },
})
