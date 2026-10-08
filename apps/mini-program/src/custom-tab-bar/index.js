/* eslint-disable */
/* 微信原生自定义底栏组件：wx/Component 为小程序运行时全局，ESLint 不适用。 */
// 飞鸽校园 weapp 自定义 tabBar（Threads 式五槽、配置驱动）
// 槽位读 feige_nav_config_v1 —— 与 H5 底栏同一配置契约；兼容 Taro 包装格式 {"data":...}。
// 图标 = 内置线性 SVG（URI-encoded data URI，供内联 style 使用）；颜色随系统深浅色。
// 导航分流：主包 tab 页（feed/dm-list/profile）走 switchTab；分包页（校园跑腿）与发布页走
// navigateTo——推入页不显示底栏（原生 tabBar 只在 tab 页渲染），正是 Threads 口径。
const ICON_PATHS = {
  home: 'M4 10.5 12 4l8 6.5V19a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19zM9.5 20.5v-6h5v6',
  dm: 'M21 11.5a8.5 8.5 0 0 1-8.5 8.5H4.6a.4.4 0 0 1-.3-.7l1.6-1.9A8.5 8.5 0 1 1 21 11.5z',
  create: 'M12 5v14M5 12h14',
  notifications: 'M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9M13.7 21a2 2 0 0 1-3.4 0',
  profile: 'M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4.5 20.5a7.5 7.5 0 0 1 15 0',
  errand: 'M13 2 3 14h9l-1 8 10-12h-9l1-8z',
}

const TAB_PAGES = ['/v2/pages/feed/index', '/v2/pages/dm-list/index', '/v2/pages/profile/index']

const DEFAULT_ITEMS = [
  { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
  { key: 'campus', label: '校园跑腿', icon: 'errand', path: '/v2/pages-trade/errand-order/index' },
  { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
  { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages/notifications/index' },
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

function svgDataUri(path, color) {
  const svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="' + color + '" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="' + path + '"/></svg>'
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
      const mut = '#9aa3b5'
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
      if (TAB_PAGES.some((p) => path.indexOf(p) === 0)) {
        wx.switchTab({ url: path })
      } else {
        wx.navigateTo({ url: path })
      }
    },
  },
})
