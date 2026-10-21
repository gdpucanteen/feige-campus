import { createApp } from 'vue'
import Taro from '@tarojs/taro'
import './app.scss'
import { initFontScale, initTheme } from './v2/shared/theme'
import { recordCrash } from './v2/shared/crash-buffer'
import { subscribeShellChanges } from './v2/shared/shell-events'
import { installH5PullRefresh } from './v2/shared/pull-refresh-gesture'
import { initOfflineBanner } from './v2/shared/offline-banner'
// R-12 小程序 i18n：入口初始化一次（本地存储 → 系统语言 → zh-CN），页面用 useMiniI18n().t。
import { initMiniI18n } from './v2/i18n'
// 从 config/ 引入而不是 src/：同一份常量要同时喂给 Taro 的 customRoutes 与本文件的
// chromeless 判定；Taro 的 config 加载器走 CJS，常量只能落在 config/ 下（见 config/index.ts 注释）。
import { H5_EDITOR_PREVIEW_ALIAS, H5_LOWCODE_ALIASES } from '../config/h5-routes'
import { apiClient, onTokensLifecycle } from './v2/services/api/client'
// R-15 第一刀：Pinia 应用级实例（模块内已 setActivePinia；此处挂到 app 以接入 devtools/插件生命周期）。
import { appPinia } from './v2/stores/pinia'
// R-15 第三刀：token 生命周期（登录/401 刷新成功 saved、登出/会话死亡 cleared）→ session store 内存态。
import { syncSessionWithTokensEvent } from './v2/stores/session'

initMiniI18n()
initTheme()
initFontScale()

// 会话死亡（吊销/刷新裁决）统一送回登录页：不再依赖每个页面各自处理 401 死胡同。
apiClient.onUnauthorized(() => {
  void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => {
    recordCrash('onUnauthorized.reLaunch', '登录页跳转失败')
  })
})

// R-15 第三刀：登录成功 / 401 单飞刷新成功 → session 同步；登出 / 会话死亡 → reset。
// token 持久化仍只走既有 client token storage（v2_access_token / v2_refresh_token），
// 这里只把“登录态已变化”这件事同步到内存 store，不写第二套存储。
onTokensLifecycle?.((event) => {
  syncSessionWithTokensEvent(event)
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

// 全局断网提示：开屏取一次网络快照，之后随 onNetworkStatusChange 顶部顶出/收回提示条。
initOfflineBanner()

// 根组件必须是「纯 options 对象」：Taro vue3 运行时靠覆盖根组件的 render 来渲染页面列表，
// SFC/script-setup 形态的编译产物会让该覆盖失效 → H5 端所有页面挂载失败（「没有找到页面实例」）。
// 官方模板即此形态（不 import 任何 App SFC）；全局样式经上方 import './app.scss' 全局生效。
const app = createApp({
  onShow() {
    // 官方模板形态要求根组件带 onShow 钩子位；应用级 onShow 逻辑由下方 Taro 全局事件承担。
  },
})
app.use(appPinia)

// 组件级崩溃的用户可见出口：H5 端由下方 H5 chrome 分支注入全屏友好遮罩
// （崩溃渲染后页面往往已是白屏，只 recordCrash 用户无感知）；
// weapp 无 DOM 注入通道，退化为 toast 提示。handler 不抛错，避免二次崩溃循环。
let showCrashOverlay: (() => void) | null = null

app.config.errorHandler = (error: unknown) => {
  recordCrash('vue.errorHandler', error)
  try {
    if (showCrashOverlay) showCrashOverlay()
    else void Taro.showToast?.({ title: '页面出了点问题，请返回重试', icon: 'none' })
  } catch { /* 崩溃出口自身不得再抛 */ }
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
  // F1 任务 1：五槽固定为 广场 / 消息 / 发布 / 通知 / 我的，与 weapp 端
  // src/custom-tab-bar/index.js 的 DEFAULT_ITEMS 逐项同序同路径（见 src/app.spec.ts 交叉校验）。
  // 第 2 槽此前是「校园跑腿」，但 dm-list 才是 tabBar.list 里登记的 tab 页 ⇒ 消息页高亮不上；
  // 跑腿入口改由「我的」页功能列表承担。
  type NavItemConfig = { key: string; label: string; icon: NavIconName; path: string; raised?: boolean; badge?: 'unread' }
  // 图标 path（2026-10-09 实测 threads.com 底栏官方 path，实心 fill 渲染）：
  // home/plane(DM)/plus(发布)/heart(通知)/person(我的) 均为官方形状；errand 闪电为校园特有（手绘）。
  const ICON_PATHS = {
    home: 'M13.4056 3.72522C12.5838 3.06783 11.4162 3.06783 10.5944 3.72522L4.28209 8.7751C3.62975 9.29697 3.25 10.0871 3.25 10.9225V18C3.25 19.5188 4.48122 20.75 6 20.75H18C19.5188 20.75 20.75 19.5188 20.75 18V10.9225C20.75 10.0871 20.3703 9.29697 19.7179 8.7751L13.4056 3.72522ZM9.0327 1.77305C10.7675 0.385221 13.2325 0.38522 14.9673 1.77305L21.2796 6.82293C22.525 7.81923 23.25 9.32762 23.25 10.9225V18C23.25 20.8995 20.8995 23.25 18 23.25H6C3.1005 23.25 0.75 20.8995 0.75 18V10.9225C0.75 9.32763 1.47497 7.81923 2.72035 6.82293L9.0327 1.77305Z',
    dm: 'M1.28991 6.08111C0.300992 2.49678 4.11016 -0.512612 7.36803 1.27936L20.9452 8.74811C23.5084 10.1583 23.5084 13.8418 20.9452 15.252L7.36803 22.7208C4.11015 24.5127 0.30101 21.5033 1.28991 17.919L2.92272 12.0001L1.28991 6.08111ZM5.17174 13.2501L3.70006 18.584C3.29928 20.0367 4.84259 21.2564 6.16295 20.5303L19.3973 13.2501H5.17174ZM6.16295 3.46979C4.84258 2.74374 3.29928 3.96344 3.70006 5.41607L5.17174 10.7501H19.3973L6.16295 3.46979Z',
    create: 'M13.25 3.00001C13.25 2.30965 12.6904 1.75001 12 1.75001C11.3096 1.75001 10.75 2.30965 10.75 3.00001V10.75H3C2.30964 10.75 1.75 11.3097 1.75 12C1.75 12.6904 2.30964 13.25 3 13.25H10.75V21C10.75 21.6904 11.3096 22.25 12 22.25C12.6904 22.25 13.25 21.6904 13.25 21V13.25H21C21.6904 13.25 22.25 12.6904 22.25 12C22.25 11.3097 21.6904 10.75 21 10.75H13.25V3.00001Z',
    notifications: 'M16.4045 1.50879C14.785 1.50879 13.2185 2.16259 12 3.30764C10.7815 2.16259 9.215 1.50879 7.5955 1.50879C3.41766 1.50879 0.5 4.62796 0.5 9.09411C0.5 13.7857 4.70617 18.9703 11.2153 22.3022C11.4605 22.428 11.7298 22.4912 11.9995 22.4912C12.2692 22.4912 12.5395 22.428 12.7847 22.3022C19.2938 18.9703 23.5 13.7857 23.5 9.09411C23.5 4.62796 20.5823 1.50879 16.4045 1.50879ZM12 19.9518C6.65166 17.1137 2.94684 12.6864 2.94684 9.09411C2.94684 5.97251 4.77133 3.95556 7.5955 3.95556C9.825 3.95556 11.0773 5.80961 12 7.26504C12.9227 5.80961 14.175 3.95556 16.4045 3.95556C19.2287 3.95556 21.0532 5.97251 21.0532 9.09411C21.0532 12.6864 17.3483 17.1137 12 19.9518Z',
    profile: 'M12 0.75C8.82431 0.75 6.25 3.32437 6.25 6.5C6.25 9.67563 8.82431 12.25 12 12.25C15.1757 12.25 17.75 9.67563 17.75 6.5C17.75 3.32437 15.1757 0.75 12 0.75ZM8.75 6.5C8.75 4.70507 10.205 3.25 12 3.25C13.795 3.25 15.25 4.70507 15.25 6.5C15.25 8.29493 13.795 9.75 12 9.75C10.205 9.75 8.75 8.29493 8.75 6.5ZM12.0003 13.75C6.97423 13.75 2.73384 17.086 1.30779 21.6254C1.10089 22.284 1.46707 22.9856 2.1257 23.1925C2.78432 23.3994 3.48596 23.0333 3.69287 22.3746C4.80482 18.835 8.10976 16.25 12.0003 16.25C15.8909 16.25 19.1958 18.835 20.3078 22.3746C20.5147 23.0333 21.2163 23.3994 21.8749 23.1925C22.5336 22.9856 22.8997 22.284 22.6928 21.6254C21.2668 17.086 17.0264 13.75 12.0003 13.75Z',
    errand: 'M13 2 3 14h9l-1 8 10-12h-9l1-8z',
  } as const
  type NavIconName = keyof typeof ICON_PATHS
  const DEFAULT_NAV: NavItemConfig[] = [
    { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
    { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
    { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
    { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index', badge: 'unread' },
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
  // 官方图标为实心 fill path（threads.com 实测），不再走 stroke 线稿模板
  const iconSvg = (d: string, color: string) =>
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="${color}"><path d="${d}"/></svg>`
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
    // 编辑器画布/预览宿主：iframe 里只渲染页面本体，
    // 应用的底栏与返回栏都会污染画布/预览——挂类交由 app.scss 统一隐藏。
    const embedPreview = path.startsWith(H5_EDITOR_PREVIEW_ALIAS)
    document.body.classList.toggle('h5-embed-preview', embedPreview)
    // 底栏目的地（NAV 驱动，随配置版本走）不显示返回栏；
    // 低代码别名页（/#/home 等）同样是**落地页**——它是分享出去的入口，页面栈里没有上一页，
    // 返回栏只能回退到 #/home（原地打转），而底栏已经在高亮，用户有出口（P3-5）。
    const chromeless = NAV.some(n => path.startsWith(n.path))
      || TAB_PAGES.some(p => path.startsWith(p))
      || H5_LOWCODE_ALIASES.some(alias => path === alias)
    const show = !chromeless && path !== '/' && !embedPreview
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
    // 刷新时机统一交给 mountNav 末尾的 subscribeShellChanges（路由/标题/主题三类事件）；
    // 这里不再挂 hashchange、更不再起 setInterval（P2-3：常驻定时器在移动端持续耗电）。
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
  const navTo = (item: { path: string; raised?: boolean }) => {
    const current = location.hash.replace(/^#/, '').split('?')[0]
    if (current.startsWith(item.path)) return
    // 发布槽（组局 v1）："+" 先弹二选一——「发帖」「发布组局」；组局带 kind=PARTY 预选进发布页。
    // 只对默认配置的发布槽生效；运营配置改指别的页面时按原样跳转。
    if (item.raised && item.path.startsWith('/v2/pages/publish/index')) {
      void Taro.showActionSheet({
        itemList: ['发帖', '发布组局'],
        success: ({ tapIndex }) => {
          const url = tapIndex === 1 ? `${item.path}?kind=PARTY` : item.path
          if (process.env.TARO_ENV === 'h5') {
            location.replace(`#${url}`)
          } else if (TAB_PAGES.some(p => url.startsWith(p))) {
            void Taro.switchTab({ url })
          } else {
            void Taro.redirectTo({ url })
          }
        },
        fail: () => { /* 用户取消选择：不打断，停留在原页 */ },
      }).catch(() => undefined)
      return
    }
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
    // 外壳刷新改为事件驱动（P2-3）：
    //   route  → hashchange/popstate，重算返回栏可见性、底栏高亮，并顺带刷未读红点；
    //   title  → Taro 路由渲染完写 document.title 的那一拍（原来靠 800ms 轮询兜住）；
    //   theme  → 显式切主题或系统配色变化，重绘图标颜色。
    // 未读红点自身有 60s 节流（refreshNotifBadge），路由切换时调用不会产生额外请求。
    subscribeShellChanges((reason) => {
      syncChrome()
      syncNav()
      if (reason === 'route') refreshNotifBadge()
    })
    syncChrome()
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

  // H5 下拉刷新手势（P2-1）：页面用 usePullDownRefresh 注册的回调在 H5 上无人触发，
  // 由外壳统一装一套手势去调当前页的 onPullDownRefresh（见 shared/pull-refresh-gesture.ts）。
  if (document.body) installH5PullRefresh()
  else document.addEventListener('DOMContentLoaded', () => installH5PullRefresh())

  // 组件级崩溃友好遮罩：由 app.config.errorHandler 命中时调用。
  // 定位/配色与外壳双通道同口径（显式 data-theme 优先，否则跟系统）；重复崩溃只挂一层。
  showCrashOverlay = () => {
    if (typeof document === 'undefined' || document.getElementById('h5-crash-overlay')) return
    const dark = document.documentElement.dataset.theme === 'dark'
      || (!document.documentElement.dataset.theme
        && typeof window !== 'undefined'
        && window.matchMedia('(prefers-color-scheme: dark)').matches)
    const bg = dark ? '#1c1c1e' : '#f5f5f7'
    const fg = dark ? '#f5f5f7' : '#101010'
    const sub = dark ? '#999' : '#666'
    const box = document.createElement('div')
    box.id = 'h5-crash-overlay'
    box.style.cssText = [
      'position:fixed;inset:0;z-index:99999;display:flex;flex-direction:column;',
      'align-items:center;justify-content:center;gap:14px;padding:32px;box-sizing:border-box;',
      `background:${bg};color:${fg};font-family:-apple-system,BlinkMacSystemFont,sans-serif;text-align:center;`,
    ].join('')
    const title = document.createElement('div')
    title.style.cssText = 'font-size:17px;font-weight:600;'
    title.textContent = '页面出了点小问题'
    const copy = document.createElement('div')
    copy.style.cssText = `font-size:13px;color:${sub};`
    copy.textContent = '错误已自动记录，点下方按钮刷新重试'
    const btn = document.createElement('button')
    btn.style.cssText = `margin-top:8px;padding:10px 36px;border-radius:999px;border:0;`
      + `background:${dark ? '#3a3a3c' : '#101010'};color:${dark ? '#f5f5f7' : '#fff'};font-size:15px;`
    btn.textContent = '刷新重试'
    btn.addEventListener('click', () => { if (typeof location !== 'undefined') location.reload() })
    box.append(title, copy, btn)
    document.body.append(box)
  }
}

export default app
