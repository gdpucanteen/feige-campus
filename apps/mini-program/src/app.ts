import { createApp } from 'vue'
import Taro from '@tarojs/taro'
import './app.scss'
import { initFontScale, initTheme } from './v2/shared/theme'
import { recordCrash } from './v2/shared/crash-buffer'
import { apiClient } from './v2/services/api/client'

initTheme()
initFontScale()

// 会话死亡（吊销/刷新裁决）统一送回登录页：不再依赖每个页面各自处理 401 死胡同。
apiClient.onUnauthorized(() => {
  void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => {
    recordCrash('onUnauthorized.reLaunch', '登录页跳转失败')
  })
})

// 全局兜底：渲染异常与未处理拒绝进错误缓冲（上报等 telemetry 契约）；
// 页面不存在回到首页，不再白屏。
Taro.onError?.((result: string | Error | ErrorEvent) => {
  recordCrash('onError', result)
})
Taro.onUnhandledRejection?.((result: { reason: unknown }) => {
  recordCrash('onUnhandledRejection', result?.reason)
})
Taro.onPageNotFound?.(() => {
  void Taro.reLaunch({ url: '/v2/pages/feed/index' }).catch(() => {
    recordCrash('onPageNotFound.reLaunch', '首页跳转失败')
  })
})

// 根组件必须是「纯 options 对象」：Taro vue3 运行时靠覆盖根组件的 render 来渲染页面列表，
// SFC/script-setup 形态的编译产物会让该覆盖失效 → H5 端所有页面挂载失败（「没有找到页面实例」）。
// 官方模板即此形态（不 import 任何 App SFC）；全局样式经上方 import './app.scss' 全局生效。
const app = createApp({
  onShow() {
    // 官方模板形态要求根组件带 onShow 钩子位；应用级 onShow 逻辑由下方 Taro 全局事件承担。
  },
})

app.config.errorHandler = (error: unknown) => {
  recordCrash('vue.errorHandler', error)
}

// H5 专属页面 chrome：Taro 4 的 H5 端不挂载小程序式导航栏（微信里它是原生壳提供的），
// 而 V2 页面普遍按「原生栏存在」设计 → H5 上非 tab 页既无标题也无返回键（2026-10-02
// 用户实测反馈）。此处注入一条全局返回栏：仅 H5、仅非 tabBar 页；标题取 document.title
// （Taro 路由按页面配置写入）；返回键走 history.back，首屏无历史时隐藏。
// weapp 构建零影响（TARO_ENV 分支裁剪）。
if (process.env.TARO_ENV === 'h5') {
  const TAB_PAGES = ['/v2/pages/feed/index', '/v2/pages/dm-list/index', '/v2/pages/profile/index']

  // ── Threads 式全局导航（H5 常驻）：底栏**配置驱动**──
  // 配置由可视化编辑器按版本写入 localStorage['feige_nav_config_v1']（items 1~5，每项超链接到页面路由）；
  // 非法/缺失回退 DEFAULT_NAV（Threads 实测五槽：首页/私信/发布/通知/我的）。搜索走 feed 顶栏圆钮。
  // 每项：key/label/icon(内置名)/path；raised=凸起胶囊(发布槽)；badge='unread'=未读红点(通知槽)。
  type NavItemConfig = { key: string; label: string; icon: NavIconName; path: string; raised?: boolean; badge?: 'unread' }
  const ICON_PATHS = {
    home: 'M4 10.5 12 4l8 6.5V19a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19zM9.5 20.5v-6h5v6',
    dm: 'M21 11.5a8.5 8.5 0 0 1-8.5 8.5H4.6a.4.4 0 0 1-.3-.7l1.6-1.9A8.5 8.5 0 1 1 21 11.5z',
    create: 'M12 5v14M5 12h14',
    notifications: 'M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9M13.7 21a2 2 0 0 1-3.4 0',
    profile: 'M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4.5 20.5a7.5 7.5 0 0 1 15 0',
    errand: 'M13 2 3 14h9l-1 8 10-12h-9l1-8z',
  } as const
  type NavIconName = keyof typeof ICON_PATHS
  const DEFAULT_NAV: NavItemConfig[] = [
    { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
    { key: 'campus', label: '校园跑腿', icon: 'errand', path: '/v2/pages-trade/errand-order/index' },
    { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
    { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages/notifications/index', badge: 'unread' },
    { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
  ]
  function parseNavConfig(raw: unknown): NavItemConfig[] {
    if (!Array.isArray(raw)) return DEFAULT_NAV
    const items: NavItemConfig[] = []
    for (const it of raw) {
      if (!it || typeof it !== 'object') continue
      const c = it as Partial<NavItemConfig>
      if (typeof c.key !== 'string' || typeof c.icon !== 'string' || !(c.icon in ICON_PATHS) || typeof c.path !== 'string' || !c.path.startsWith('/')) continue
      items.push({
        key: c.key,
        label: typeof c.label === 'string' ? c.label : '',
        icon: c.icon as NavIconName,
        path: c.path,
        raised: c.raised === true,
        badge: c.badge === 'unread' ? 'unread' : undefined,
      })
      if (items.length >= 5) break
    }
    return items.length >= 1 ? items : DEFAULT_NAV
  }
  function loadNavConfig(): NavItemConfig[] {
    try {
      const raw = localStorage.getItem('feige_nav_config_v1')
      if (!raw) return DEFAULT_NAV
      return parseNavConfig(JSON.parse(raw))
    } catch {
      return DEFAULT_NAV
    }
  }
  const NAV: NavItemConfig[] = loadNavConfig()
  const iconSvg = (d: string, color: string) =>
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="${color}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`
  const toDataUri = (svg: string) => `url("data:image/svg+xml;base64,${btoa(unescape(encodeURIComponent(svg)))}")`
  const bar = document.createElement('div')
  bar.id = 'h5-page-chrome'
  const back = document.createElement('button')
  back.id = 'h5-page-chrome-back'
  back.setAttribute('aria-label', '返回')
  back.textContent = '‹'
  // 站内路由栈：SPA 会话内见过的 hash。有来路时 history.back()（保留原生页栈语义），
  // 直达落地（外链/刷新进入）时回首页——history.length 含浏览器全局历史，不可靠。
  const routeStack: string[] = []
  let lastSeenHash: string | null = null
  back.addEventListener('click', () => {
    if (routeStack.length > 1) history.back()
    else location.hash = '#/home'
  })
  const title = document.createElement('span')
  title.id = 'h5-page-chrome-title'
  bar.append(back, title)
  const syncChrome = () => {
    const path = location.hash.replace(/^#/, '').split('?')[0]
    if (location.hash !== lastSeenHash) {
      if (lastSeenHash !== null) routeStack.push(location.hash)
      lastSeenHash = location.hash
    }
    // 编辑器画布/预览宿主（/editor-preview-v3）：iframe 里只渲染页面本体，
    // 应用的底栏与返回栏都会污染画布/预览——挂类交由 app.scss 统一隐藏。
    document.body.classList.toggle('h5-embed-preview', path.startsWith('/editor-preview-v3'))
    // 底栏目的地（NAV 驱动，随配置版本走）不显示返回栏
    const chromeless = NAV.some(n => path.startsWith(n.path)) || TAB_PAGES.some(p => path.startsWith(p))
    const show = !chromeless && path !== '/' && !path.startsWith('/editor-preview-v3')
    bar.style.display = show ? 'flex' : 'none'
    document.body.classList.toggle('h5-chrome-on', show)
    if (show) {
      title.textContent = document.title || ''
      // 首屏直达（SPA 会话内无来路）时返回键改为「回首页」语义，仍显示
      back.style.visibility = 'visible'
    }
  }
  const mount = () => {
    document.body.prepend(bar)
    window.addEventListener('hashchange', syncChrome)
    setInterval(syncChrome, 800)
    syncChrome()
  }
  if (document.body) mount()
  else document.addEventListener('DOMContentLoaded', mount)

  const rail = document.createElement('nav')
  rail.id = 'h5-rail'
  const railLogo = document.createElement('div')
  railLogo.id = 'h5-rail-logo'
  railLogo.textContent = '肥哥'
  railLogo.addEventListener('click', () => { location.replace('#/v2/pages/feed/index') })
  rail.append(railLogo)
  const railIcons = document.createElement('div')
  railIcons.id = 'h5-rail-icons'
  rail.append(railIcons)
  const railAvatar = document.createElement('div')
  railAvatar.id = 'h5-rail-avatar'
  railAvatar.textContent = '我'
  railAvatar.addEventListener('click', () => { location.replace('#/v2/pages/profile/index') })
  const railFoot = document.createElement('div')
  railFoot.id = 'h5-rail-foot'
  railFoot.append(railAvatar)
  rail.append(railFoot)

  const bottom = document.createElement('nav')
  bottom.id = 'h5-bottomnav'
  const bottomItems: HTMLDivElement[] = []

  // 底栏槽位=tab 语义（H5 **全部**原地换页）：location.replace 不进页面栈——无返回键、无转场推入、
  // 旧页立刻销毁（单实例常驻，最省内存）。此前 tab 页走 Taro.switchTab，H5 端它走页面栈切换并带
  // 转场动画，视觉上"另弹一页"，与非 tab 槽位（原地换）不一致——统一为 replace 后行为一致。
  // weapp 端无 hash 路由：tab 页仍走 switchTab，其余 redirectTo（替换当前页，同为 tab 语义）。
  // 已在目的地时无动作，否则同路径 replace 会被 Taro 路由再推一层（双页叠加）。
  const navTo = (item: { path: string }) => {
    const current = location.hash.replace(/^#/, '').split('?')[0]
    if (current.startsWith(item.path)) return
    if (process.env.TARO_ENV === 'h5') {
      location.replace(`#${item.path}`)
    } else if (TAB_PAGES.some(p => item.path.startsWith(p))) {
      void Taro.switchTab({ url: item.path })
    } else {
      void Taro.redirectTo({ url: item.path })
    }
  }

  for (const item of NAV) {
    // 左栏图标
    const rIcon = document.createElement('div')
    rIcon.className = 'h5-rail-icon'
    rIcon.dataset.nav = item.key
    rIcon.title = item.label || '发布'
    rIcon.addEventListener('click', () => navTo(item))
    railIcons.append(rIcon)
    // 底部条目
    const bItem = document.createElement('div')
    bItem.className = 'h5-bottomnav-item'
    bItem.dataset.nav = item.key
    if (item.raised) bItem.classList.add('h5-bottomnav-item--create')
    if (item.badge === 'unread') bItem.dataset.badge = 'unread'
    const bIcon = document.createElement('div')
    bIcon.className = 'h5-bottomnav-icon'
    const bLabel = document.createElement('div')
    bLabel.className = 'h5-bottomnav-label'
    bLabel.textContent = item.label
    bItem.append(bIcon, bLabel)
    if (item.badge === 'unread') {
      const dot = document.createElement('span')
      dot.className = 'h5-nav-dot'
      bIcon.append(dot)
    }
    bItem.addEventListener('click', () => navTo(item))
    bottom.append(bItem)
    bottomItems.push(bItem)
  }

  // 通知未读红点：60 秒节流拉一次 unreadCount（进通知页清零后由下一次刷新收敛）
  let notifBadgeAt = 0
  const refreshNotifBadge = (force = false) => {
    const now = Date.now()
    if (!force && now - notifBadgeAt < 60000) return
    notifBadgeAt = now
    void (async () => {
      try {
        const { listNotifications } = await import('./v2/services/api/content')
        const page = await listNotifications({ limit: 1 })
        const unread = typeof page.unreadCount === 'number' && page.unreadCount > 0
        document.querySelectorAll<HTMLElement>('#h5-bottomnav [data-badge="unread"] .h5-nav-dot').forEach((el) => {
          el.style.display = unread ? 'block' : 'none'
        })
      } catch {
        // 未登录/离线：不显示红点
      }
    })()
  }

  // 主题感知：跟随令牌同样的双通道（显式 data-theme 优先，否则系统）
  const applyNavTheme = () => {
    const explicit = document.documentElement.dataset.theme
    const dark = explicit ? explicit === 'dark'
      : window.matchMedia('(prefers-color-scheme: dark)').matches
    const fg = dark ? '#f5f5f7' : '#101010'
    const mut = dark ? '#777777' : '#999999'
    document.querySelectorAll<HTMLElement>('.h5-rail-icon').forEach((el) => {
      const on = el.classList.contains('h5-rail-icon--on')
      const name = NAV.find(n => n.key === el.dataset.nav)?.icon ?? ''
      const d = ICON_PATHS[name as keyof typeof ICON_PATHS] ?? ''
      el.style.backgroundImage = toDataUri(iconSvg(d, on ? fg : mut))
    })
    document.querySelectorAll<HTMLElement>('.h5-bottomnav-item').forEach((el) => {
      const on = el.classList.contains('is-active')
      const name = NAV.find(n => n.key === el.dataset.nav)?.icon ?? ''
      const d = ICON_PATHS[name as keyof typeof ICON_PATHS] ?? ''
      const icon = el.querySelector<HTMLElement>('.h5-bottomnav-icon')
      if (icon) icon.style.backgroundImage = toDataUri(iconSvg(d, on ? fg : mut))
    })
  }

  const syncNav = () => {
    const path = location.hash.replace(/^#/, '').split('?')[0]
    const current = NAV.find(n => path.startsWith(n.path))?.key ?? ''
    document.querySelectorAll<HTMLElement>('.h5-rail-icon').forEach((el) => {
      el.classList.toggle('h5-rail-icon--on', el.dataset.nav === current)
    })
    bottomItems.forEach((el) => el.classList.toggle('is-active', el.dataset.nav === current))
    applyNavTheme()
  }

  const mountNav = () => {
    document.body.append(rail, bottom)
    window.addEventListener('hashchange', () => { syncNav(); refreshNotifBadge() })
    setInterval(() => { syncNav(); refreshNotifBadge() }, 1200)
    syncNav()
    refreshNotifBadge(true)
    void (async () => {
      try {
        const { me } = await import('./v2/services/api/identity')
        const user = await me()
        if (user?.nickname) railAvatar.textContent = user.nickname.slice(0, 1)
      } catch {
        // 未登录：占位字保持
      }
    })()
  }
  if (document.body) mountNav()
  else document.addEventListener('DOMContentLoaded', mountNav)
}

export default app
