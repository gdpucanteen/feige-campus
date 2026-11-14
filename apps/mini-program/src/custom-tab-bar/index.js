/* eslint-disable */
/* 微信原生自定义底栏组件：wx/Component 为小程序运行时全局，ESLint 不适用。 */
// 主题兜底色与 H5 app.ts 同值。本文件被 Taro 按 script 解析，import 会报
// "'import' and 'export' may appear only with sourceType: module"、require 解析不到 .ts，
// 所以只能写死字面量；值由 nav-theme.spec.ts 对读守护（和 nav-theme.ts 漂移即红）。
// 飞鸽校园 weapp 自定义 tabBar（Threads 式、服务端配置驱动 V107）
// 槽位读 feige_nav_config_v1 —— 与 H5 底栏同一配置契约（shared/nav-config.ts 解析后写入）：
//   { items:[{key,label,icon,selectedIcon?,iconSize?,color?,selectedColor?,path,raised?,badge?}],
//     backgroundColor, color, selectedColor, height(120rpx), version }
// icon/selectedIcon = 内置键（home/dm/create/notifications/profile/errand）或可渲染 URL
//（自定义图标由应用启动时批量换短时效签名后写入 storage，本组件零网络）。兼容历史裸数组
//（编辑器时代只写 items）。导航分流：主包 tab 页（feed/dm-list/profile）走 switchTab；
// 非 tab 页走 navigateTo（原生 tabBar 只在 tab 页渲染，推入页不显示底栏）。
//
// ── 消息槽未读红点（IM 打磨 2026-10-24 R-3）──────────────────────────────
// 本文件被 Taro 原样拷贝进 dist/custom-tab-bar/（config/index.ts weapp 分支），
// 不经 webpack 编译——不能 import TS 模块、也没有编译期 baseUrl。因此 tabBar 只做
// 纯展示：从 storage 的 feige_dm_badge_v1（dm-list 装载与 chat 进入时由页面侧写入，
// 数据源 GET /api/v2/dm/unread-summary）读红点；attached 与每次页面 show 各同步一次。
// 红点时效 = 页面侧写入时效：回到消息页/进入聊天即刷新；其余时间为最近已知值。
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

// F1 任务 1：五槽固定为 广场 / 消息 / 发布 / 通知 / 我的，与 H5 端 shared/nav-config.ts 的
// DEFAULT_NAV_ITEMS 逐项同序同路径（两侧都有 spec 交叉校验，见 src/app.spec.ts）。
const DEFAULT_ITEMS = [
  { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
  { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
  { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
  { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index', badge: 'unread' },
  { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
]

const DEFAULT_CONFIG = {
  items: DEFAULT_ITEMS,
  // 背景留空 =「未设」→ 跟随系统主题（renderIcons 的 || 链把 '' 让给主题底），
  // 与 H5 端 shared/nav-config.ts 的 DEFAULT_NAV_CONFIG 同语义，管理端下发后为 #RRGGBB。
  backgroundColor: '',
  // 全局默认色留空 =「未设」→ 跟随系统主题（renderIcons 的 || 链天然把 '' 让给 themeFg/themeMut）；
  // 与 H5 端 shared/nav-config.ts 的 DEFAULT_NAV_CONFIG 同语义，管理端下发后为 #RRGGBB。
  color: '',
  selectedColor: '',
  height: 120,
  // 上边框/分隔线：black=深色、white=浅色、none=无（对标微信 tabBar borderStyle，缺省 black 保持默认视觉）
  borderStyle: 'black',
  // 2026-11-09：粗细/线型/颜色可配，与后台「底部导航」和 H5 shared/nav-config 同口径
  borderWidth: 1,
  borderColor: '',
  borderLineStyle: 'solid',
}

const HEX = /^#[0-9a-fA-F]{6}$/

function isRenderableIcon(icon) {
  return typeof icon === 'string' && (icon in ICON_PATHS || /^https?:\/\//.test(icon))
}

// 校验逻辑与 H5 端 parseNavConfig 同构：key/icon/path 合法，至多 5 项；
// 兼容对象形态（items+样式）与历史裸数组形态
function parseNavConfig(raw) {
  let source = null
  if (raw && typeof raw === 'object' && Array.isArray(raw.items)) source = raw
  else if (Array.isArray(raw)) source = { items: raw }
  if (!source) return DEFAULT_CONFIG
  const items = []
  for (const it of source.items) {
    if (!it || typeof it !== 'object') continue
    if (typeof it.key !== 'string' || !isRenderableIcon(it.icon) || typeof it.path !== 'string' || !it.path.startsWith('/')) continue
    const item = {
      key: it.key,
      label: typeof it.label === 'string' ? it.label.slice(0, 8) : '',
      icon: it.icon,
      path: it.path,
      raised: it.raised === true,
    }
    if (typeof it.selectedIcon === 'string' && isRenderableIcon(it.selectedIcon)) item.selectedIcon = it.selectedIcon
    if (typeof it.iconSize === 'number' && it.iconSize >= 20 && it.iconSize <= 96) item.iconSize = it.iconSize
    if (typeof it.color === 'string' && HEX.test(it.color)) item.color = it.color
    if (typeof it.selectedColor === 'string' && HEX.test(it.selectedColor)) item.selectedColor = it.selectedColor
    if (it.badge === 'unread') item.badge = 'unread'
    items.push(item)
    if (items.length >= 5) break
  }
  if (items.length < 1) return DEFAULT_CONFIG
  const height = typeof source.height === 'number' ? Math.min(220, Math.max(80, Math.round(source.height))) : 120
  return {
    items,
    // 背景留空 =「未设」→ 跟随系统主题（applyTheme 兜底，与 DEFAULT_CONFIG 同语义）
    backgroundColor: typeof source.backgroundColor === 'string' && HEX.test(source.backgroundColor) ? source.backgroundColor : '',
    // 全局默认色留空 =「未设」→ 跟随系统主题（与 DEFAULT_CONFIG 同语义，管理端下发后为 #RRGGBB）
    color: typeof source.color === 'string' && HEX.test(source.color) ? source.color : '',
    selectedColor: typeof source.selectedColor === 'string' && HEX.test(source.selectedColor) ? source.selectedColor : '',
    height,
    borderStyle: source.borderStyle === 'white' || source.borderStyle === 'none' ? source.borderStyle : 'black',
    borderWidth: typeof source.borderWidth === 'number' && Number.isFinite(source.borderWidth)
      ? Math.min(16, Math.max(0, Math.round(source.borderWidth))) : 1,
    borderColor: typeof source.borderColor === 'string' && HEX.test(source.borderColor) ? source.borderColor : '',
    borderLineStyle: source.borderLineStyle === 'dashed' || source.borderLineStyle === 'dotted'
      ? source.borderLineStyle : 'solid',
  }
}

function loadNavConfig() {
  try {
    let raw = wx.getStorageSync('feige_nav_config_v1')
    if (!raw) return DEFAULT_CONFIG
    // Taro setStorageSync 的包装格式：{"data":<真实值>}（JSON 字符串或对象都可能）
    if (typeof raw === 'string') {
      try {
        const parsed = JSON.parse(raw)
        if (parsed && typeof parsed === 'object' && parsed.data !== undefined) raw = parsed.data
        else raw = parsed
      } catch (e) { /* 非 JSON：按原值继续 */ }
    }
    if (typeof raw === 'string') {
      try { raw = JSON.parse(raw) } catch (e) { return DEFAULT_CONFIG }
    }
    return parseNavConfig(raw)
  } catch (e) {
    return DEFAULT_CONFIG
  }
}

// 官方图标为实心 fill path（threads.com 实测），不再走 stroke 线稿模板
function svgDataUri(path, color) {
  const svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="' + color + '"><path d="' + path + '"/></svg>'
  return 'url("data:image/svg+xml,' + encodeURIComponent(svg) + ')'
}

// ── 消息槽未读红点（IM 打磨 2026-10-24 R-3）：storage 纯展示，见文件头注释 ──
const DM_BADGE_KEY = 'feige_dm_badge_v1'

function readDmBadge() {
  try {
    let raw = wx.getStorageSync(DM_BADGE_KEY)
    if (!raw) return { totalUnread: 0, pendingRequests: 0 }
    // Taro setStorageSync 的包装格式 {"data":<真实值>}（与 loadNavConfig 同口径）
    if (typeof raw === 'string') {
      try {
        const parsed = JSON.parse(raw)
        if (parsed && typeof parsed === 'object' && parsed.data !== undefined) raw = parsed.data
      } catch (e) { /* 非 JSON：按原值继续 */ }
    }
    if (typeof raw !== 'object') return { totalUnread: 0, pendingRequests: 0 }
    return {
      totalUnread: Number(raw.totalUnread) || 0,
      pendingRequests: Number(raw.pendingRequests) || 0,
    }
  } catch (e) {
    return { totalUnread: 0, pendingRequests: 0 }
  }
}

function dmDotVisible() {
  const badge = readDmBadge()
  return badge.totalUnread > 0 || badge.pendingRequests > 0
}

Component({
  options: { styleIsolation: 'isolated' },
  data: {
    items: [],
    active: '',
    theme: 'light',
    // barBackground 恒为配置原始值（'' = 未配置 → 跟随主题）；barBg 是渲染值，按主题兜底。
    // 不得把兜底值写回 barBackground（否则浅色 #ffffff 会挡住深色再兜底）。
    barBackground: '',
    barBg: '#ffffff',
    barHeight: 120,
    // borderTop 渲染值（black=深色分隔线/white=浅色/none=transparent），不随主题翻转
    borderTop: '1px solid rgba(0, 0, 0, 0.08)',
    // 全局默认色留空：未配置时整链落到主题兜底（renderIcons 的 || 链），与 H5 端同一语义
    color: '',
    selectedColor: '',
    notifDot: false,
    dmDot: false,
  },
  lifetimes: {
    attached() {
      this.applyTheme(wx.getAppBaseInfo ? wx.getAppBaseInfo().theme : 'light')
      this.initConfig()
      this.syncDmDot()
      this._themeHandler = (res) => this.applyTheme(res.theme)
      if (wx.onThemeChanged) wx.onThemeChanged(this._themeHandler)
    },
    detached() {
      if (wx.offThemeChanged && this._themeHandler) wx.offThemeChanged(this._themeHandler)
    },
  },
  pageLifetimes: {
    // 每次所在 tab 页显示都从 storage 对齐（页面侧写入了新值就立即生效；
    // 应用启动异步拉取的新底栏配置也在下一次 show 时落地）
    show() {
      this.initConfig()
      this.syncDmDot()
    },
  },
  methods: {
    syncDmDot() {
      const visible = dmDotVisible()
      if (this.data.dmDot !== visible) this.setData({ dmDot: visible })
    },
    applyTheme(theme) {
      const dark = theme === 'dark'
      // 背景兜底与 H5 端 CSS 令牌 --feige-bg 同视觉口径：浅 #ffffff / 深 #141414；
      // 仅对「未配置」（barBackground=''）兜底，运营配置色原样使用
      const bg = this.data.barBackground || (dark ? '#141414' : '#ffffff')
      this.setData({ theme: dark ? 'dark' : 'light', barBg: bg })
      this.renderIcons()
    },
    initConfig() {
      const cfg = loadNavConfig()
      this.setData({
        items: cfg.items,
        barBackground: cfg.backgroundColor,
        barHeight: cfg.height,
        color: cfg.color,
        selectedColor: cfg.selectedColor,
        borderTop: cfg.borderStyle === 'none' || cfg.borderWidth <= 0 ? 'none'
          : (Math.max(1, cfg.borderWidth / 2) + 'px ' + (cfg.borderLineStyle || 'solid') + ' '
            + (cfg.borderColor || (cfg.borderStyle === 'white' ? 'rgba(255, 255, 255, 0.2)' : 'rgba(0, 0, 0, 0.08)'))),
      })
      // 重新应用主题：把 '' 背景按当前主题兜底（barBg），并重绘图标文案
      this.applyTheme(this.data.theme)
    },
    // 图标/文案按 激活态 + 槽位自定色（选中/未选中）渲染；active 由页面 onShow 经 setData({ active }) 同步。
    // 颜色优先级：槽位自定色 → 配置全局默认（data.color/selectedColor）→ 主题兜底（themeFg/themeMut）。
    // 图标：内置键按状态色渲染 SVG；自定义图标（URL）按选中/未选中态各用一张图，不做重着色；
    // 凸起胶囊对自定义图不做反色（WXSS 用 customIcon 类豁免）。
    renderIcons() {
      const dark = this.data.theme === 'dark'
      // 主题兜底与 H5 端 applyNavTheme 同值（浅色 #101010/#767676，深色 #f5f5f7/#878787）
      // 未选中色原为浅 #999999 / 深 #777777：12PX 标签对白底 2.86:1、对 #101010 4.21:1，
      // 均低于正文 4.5:1；抬到灰阶 tertiary（浅 #767676=4.58、深 #878787=5.26），
      // 与选中态（19.00 / 17.44）仍保持明显层级。
      const themeFg = dark ? '#f5f5f7' : '#101010'
      const themeMut = dark ? '#878787' : '#767676'
      const active = this.data.active
      const items = this.data.items.map((item) => {
        const on = item.key === active
        const finalColor = on
          ? (item.selectedColor || this.data.selectedColor || themeFg)
          : (item.color || this.data.color || themeMut)
        const icon = on && item.selectedIcon ? item.selectedIcon : item.icon
        // 内置键按状态色渲染 SVG；http(s) 自定义图按原图渲染；
        // 未知/空图标回退主题色占位 data URI（空白但合法，不产出 url("") 坏背景——与 H5 端同口径）
        const image = icon in ICON_PATHS
          ? svgDataUri(ICON_PATHS[icon] || '', finalColor)
          : /^https?:\/\//.test(icon)
            ? 'url("' + icon + '")'
            : svgDataUri('', finalColor)
        const size = (item.iconSize && item.iconSize >= 20 && item.iconSize <= 96) ? item.iconSize : 52
        return Object.assign({}, item, {
          iconStyle: 'background-image:' + image + ';width:' + size + 'rpx;height:' + size + 'rpx;',
          labelStyle: 'color:' + finalColor + ';',
          customIcon: !(icon in ICON_PATHS),
        })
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
