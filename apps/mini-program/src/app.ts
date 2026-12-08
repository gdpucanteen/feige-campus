import { createApp } from 'vue'
import Taro from '@tarojs/taro'
import './app.scss'
import { applySkinPolicy, initFontScale, initTheme } from './v2/shared/theme'
import { skinChrome, type SkinId } from './v2/shared/ui-skins'
import { navThemeColors } from './v2/shared/nav-theme'
import { recordCrash } from './v2/shared/crash-buffer'
// V120 客户端错误监控：JS 错误 / API 失败 / 渲染异常统一上报到 /api/v2/client/errors。
// 与 crash-buffer 并存（遮罩是本地兜底，这里是后端遥测），不替换。
import { installErrorReporter, reportJsError, reportUnhandledRejection } from './v2/shared/error-reporter'
import { registerPrivacyAuthorization } from './v2/shared/privacy-authorize'
import { subscribeShellChanges } from './v2/shared/shell-events'
import { installH5PullRefresh } from './v2/shared/pull-refresh-gesture'
import { initOfflineBanner } from './v2/shared/offline-banner'
import { feigeToast } from './v2/shared/toast'
import { __setNavGuardDeps, installNavGuard } from './v2/shared/nav-guard'
// R-12 小程序 i18n：入口初始化一次（本地存储 → 系统语言 → zh-CN），页面用 useMiniI18n().t。
import { initMiniI18n } from './v2/i18n'
import {
  DEFAULT_ICON_SIZE,
  loadNavConfig,
  refreshNavConfig,
  NAV_ICON_PATHS,
  navBorderCss,
  type NavConfigRuntime,
  type NavItemRuntime,
} from './v2/shared/nav-config'
// 从 config/ 引入而不是 src/：同一份常量要同时喂给 Taro 的 customRoutes 与本文件的
// chromeless 判定；Taro 的 config 加载器走 CJS，常量只能落在 config/ 下（见 config/index.ts 注释）。
import { H5_EDITOR_PREVIEW_ALIAS, H5_LOWCODE_ALIASES } from '../config/h5-routes'
import { apiClient, currentAccessToken, onTokensLifecycle } from './v2/services/api/client'
// 登录优化批次：weapp 无感登录唯一实现（启动预登录 + 死会话原地恢复共用）。
import { attemptSilentWechatLogin } from './v2/services/auth/silent-login'
// R-15 第一刀：Pinia 应用级实例（模块内已 setActivePinia；此处挂到 app 以接入 devtools/插件生命周期）。
import { appPinia } from './v2/stores/pinia'
// R-15 第三刀：token 生命周期（登录/401 刷新成功 saved、登出/会话死亡 cleared）→ session store 内存态。
import { syncSessionWithTokensEvent } from './v2/stores/session'
import { onRealtimeNotification, subscribeRealtimeChat, startRealtimeNotifications, stopRealtimeNotifications } from './v2/services/realtime-notify'
import { forumDraftScope } from './v2/stores/forum-draft-owner'
import { refreshWeappNotifDot, invalidateBadge, onBadgeChange, readNavBadge } from './v2/shared/tabbar-badge'
import { refreshPageSkins } from './v2/shared/page-skin'

initMiniI18n()
initTheme()
initFontScale()

// 会话死亡（吊销/刷新裁决）统一送回登录页：不再依赖每个页面各自处理 401 死胡同。
apiClient.onUnauthorized(() => {
  void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => {
    recordCrash('onUnauthorized.reLaunch', '登录页跳转失败')
  })
})

// V120：订阅 apiClient 的失败钩子（网络中断/5xx → 上报），并在 App onShow 时追发本地积压。
installErrorReporter()

// R-15 第三刀：登录成功 / 401 单飞刷新成功 → session 同步；登出 / 会话死亡 → reset。
// token 持久化仍只走既有 client token storage（v2_access_token / v2_refresh_token），
// 这里只把“登录态已变化”这件事同步到内存 store，不写第二套存储。
// 底部导航配置（V107）：saved（登录态就绪）后再拉一次服务端底栏并换签——
// 冷启动未登录时拉取 401 会回落本地默认，登录后补拉保证刚上线的配置即时生效。
// H5 外壳通过 h5NavConfigSink 拿到生效配置即时重绘（weapp 由原生组件读 storage，sink 为 null）。
let h5NavConfigSink: ((cfg: NavConfigRuntime) => void) | null = null
// 无令牌时不发起"注定 401"的启动拉取：底栏/皮肤都是登录后才有的租户配置，
// 未登录一律回落本地缺省（原有回落行为不变），登录 saved 分支会补拉。
// 好处是匿名 H5 与编辑器画布（iframe 内没有管理端会话）不再往后端打必败请求，
// 控制台里那几条 401 也随之消失。
const signedIn = () => Boolean(currentAccessToken())
const pullNavConfig = () => {
  if (!signedIn()) return
  void refreshNavConfig().then((cfg) => {
    // 皮肤策略随底栏配置下发：先合成生效皮肤，再交外壳重绘（weapp 由页面/page-meta 自行响应）。
    applySkinPolicy(cfg.skinPolicy)
    h5NavConfigSink?.(cfg)
  })
}
// 原生页皮肤（V159）：与底栏同一条"保存即生效"通道；401/网络失败静默回落缺省令牌。
const pullPageSkins = () => {
  if (!signedIn()) return
  void refreshPageSkins(true)
}
let badgeSession = forumDraftScope().session
function alignBadgeSession() {
  const session = forumDraftScope().session
  const stored = Taro.getStorageSync?.('feige_dm_badge_v1')
  if (stored && stored.session !== session) Taro.removeStorageSync?.('feige_dm_badge_v1')
  if (session !== badgeSession) {
    badgeSession = session
    if (typeof document !== 'undefined') document.querySelectorAll<HTMLElement>('.h5-nav-dot').forEach(dot => { dot.style.display = 'none' })
    invalidateBadge()
  }
}
alignBadgeSession()
onTokensLifecycle?.((event) => {
  alignBadgeSession()
  syncSessionWithTokensEvent(event)
  // #59：实时通知通道跟着会话走。登录/刷新成功即连（通道自己会读新令牌），
  // 登出或会话死亡即停手——留一条已失效令牌的 socket 只会不断 401 重连。
  if (event === 'saved') startRealtimeNotifications()
  else stopRealtimeNotifications()
  if (event === 'saved') { pullNavConfig(); pullPageSkins() }
})

// 底部导航配置（V107）：启动即拉服务端全局底栏（items≤5 + 全局样式），换签后写 storage，
// 供 weapp 原生 custom-tab-bar 与 H5 外壳渲染；拉取失败（离线/未登录）静默回落本地默认。
pullNavConfig()
// V159：原生页皮肤与底栏同批拉取（保存即生效；未登录 401 静默回落缺省令牌）。
pullPageSkins()

// #59：通知实时通道由应用层持有（此前只有通知面板挂载时才连，离开面板即退订）。
// 冷启动时令牌可能已在 storage 里，这里直接 start：没令牌它自己就不连，不排空转的重连。
// 帧到的动作两端各一份但口径相同：weapp 写自定义 tabBar 的 notifDot，H5 由外壳即时重绘。
startRealtimeNotifications()
onRealtimeNotification(invalidateBadge)
subscribeRealtimeChat((data) => {
  try { if (JSON.parse(data)?.type === 'chat.message') invalidateBadge() } catch { /* malformed frame */ }
}, () => undefined)
if (process.env.TARO_ENV === 'weapp') onBadgeChange(refreshWeappNotifDot)

// 登录优化批次：weapp 启动预登录 + 死会话原地恢复，两者共用 silent-login 服务（单飞去重）。
//  - 启动预登录：无令牌时后台 wx.login → wechat/session 换会话——老客冷启动即有会话，
//    登录门槛页不再闪跳登录页；新客 409 NEED_PHONE 静默保持匿名（feed 浏览语义不变）。
//  - 死会话恢复：refresh 判死/吊销时 client 先回调一次无感重登，成功原地重放原请求，
//    用户停留原地；失败落回 onUnauthorized（踢回登录页）。H5 不注册，维持既有行为。
//  - suppressAutoLogin 收编进服务：settings/security 登出路径 markLoggedOut() 后全部静默尝试被抑制。
if (process.env.TARO_ENV === 'weapp') {
  apiClient.onDeadSessionRecovery(async () => (await attemptSilentWechatLogin()).outcome === 'logged-in')
  // fire-and-forget：失败不弹窗不打扰，仅记入本地诊断缓冲（匿名请求不上报后端遥测）。
  void attemptSilentWechatLogin().then((result) => {
    if (result.outcome === 'failed') recordCrash('silentLogin.startupFailed', result.error)
  })
}

// 跳转兜底（weapp）：页面栈满（第 10 层 navigateTo 直接 fail）、误用 navigateTo 跳 tab 页、
// fail 后界面毫无反馈——三种"点了跳不动"的现象统一在一处收口，见 shared/nav-guard.ts。
// 只装 weapp：H5 路由没有这两条硬限制，替换只会带来回归面。
if (process.env.TARO_ENV === 'weapp') {
  __setNavGuardDeps({
    onStackFallback: (url) => { recordCrash('navigateTo.stackFull', { url }) },
    onFailure: (error, url) => {
      recordCrash('navigateTo.fail', { url, error: String(error) })
      // 用户视角的兜底：跳不过去必须有反馈，不能点了像没点
      feigeToast('页面打开失败，请重试')
    },
  })
  installNavGuard()
}

// 全局兜底：渲染异常与未处理拒绝进错误缓冲（上报等 telemetry 契约）；
// 页面不存在回到首页，不再白屏。
Taro.onError?.((result: string | Error | ErrorEvent) => {
  recordCrash('onError', result)
  const message = result instanceof Error ? `${result.name}: ${result.message}` : String(result)
  reportJsError(message, result instanceof Error ? result.stack : undefined, 'JS_ERROR')
})
Taro.onUnhandledRejection?.((result: { reason: unknown }) => {
  recordCrash('onUnhandledRejection', result?.reason)
  reportUnhandledRejection(result?.reason)
})
Taro.onPageNotFound?.(() => {
  void Taro.reLaunch({ url: '/v2/pages/feed/index' }).catch(() => {
    recordCrash('onPageNotFound.reLaunch', '首页跳转失败')
  })
})

// 全局断网提示：开屏取一次网络快照，之后随 onNetworkStatusChange 顶部顶出/收回提示条。
initOfflineBanner()

// 微信小程序隐私合规（V-21，2023-09 强制版）：注册 onNeedPrivacyAuthorization——
// 隐私接口（getPhoneNumber/chooseMedia/getLocation）首次被触发且用户尚未同意时，
// 微信回调本注册的处理者，由 PrivacyAuthorizationSheet 半屏弹层（含
// open-type="agreePrivacyAuthorization" 的同意按钮）完成 resolve。
// 旧实现的 getPrivacySetting + showModal 不构成授权 resolve（普通弹窗同意后
// 微信运行时仍会拦截隐私接口），已随卡拆除；getPrivacySetting 保留为只读探测不弹窗。
// weapp 专属，H5 端这些 API 不存在，用 typeof 守卫。
if (process.env.TARO_ENV === 'weapp') {
  const maybeWeapp = (Taro as unknown as {
    getPrivacySetting?: (opts: { success: (res: { needAuthorization: boolean; privacyContractName: string }) => void; fail: () => void }) => void
  })
  registerPrivacyAuthorization()
  if (typeof maybeWeapp.getPrivacySetting === 'function') {
    maybeWeapp.getPrivacySetting({
      success: (res) => {
        // 只读探测：needAuthorization 时不在此弹窗——真正的授权窗口由
        // onNeedPrivacyAuthorization 回调驱动（首个隐私接口触发时弹出）。
        if (res.needAuthorization) {
          recordCrash('privacy:needAuthorization', { needAuthorization: true })
        }
      },
      fail: () => undefined,
    })
  }
}

// 根组件必须是「纯 options 对象」：Taro vue3 运行时靠覆盖根组件的 render 来渲染页面列表，
// SFC/script-setup 形态的编译产物会让该覆盖失效 → H5 端所有页面挂载失败（「没有找到页面实例」）。
// 官方模板即此形态（不 import 任何 App SFC）；全局样式经上方 import './app.scss' 全局生效。
const app = createApp({
  onShow() {
    // 页面皮肤是"保存即生效"的运营面：每次回前台补拉一次（10s TTL 内 dedupe，不会打爆接口）。
    pullPageSkins()
    // 底栏同理：后台改完底栏配置，回前台即补拉；自定义 tabBar 在下一次 page show 读 storage 落地。
    pullNavConfig()
  },
})
app.use(appPinia)

// 组件级崩溃的用户可见出口：H5 端由下方 H5 chrome 分支注入全屏友好遮罩
// （崩溃渲染后页面往往已是白屏，只 recordCrash 用户无感知）；
// weapp 无 DOM 注入通道，退化为 toast 提示。handler 不抛错，避免二次崩溃循环。
let showCrashOverlay: (() => void) | null = null

app.config.errorHandler = (error: unknown) => {
  recordCrash('vue.errorHandler', error)
  const message = error instanceof Error ? `${error.name}: ${error.message}` : String(error)
  reportJsError(message, error instanceof Error ? error.stack : undefined, 'RENDER_ERROR')
  try {
    if (showCrashOverlay) showCrashOverlay()
    else feigeToast('页面出了点问题，请返回重试')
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
  // ── Threads 式全局导航（H5 常驻）：底栏**配置驱动**（V107）──
  // 配置由管理端「底部导航管控页」经服务端下发，启动时 refreshNavConfig() 拉取、换签后写
  // localStorage['feige_nav_config_v1']（items 1~5 + 全局样式：背景/默认色/选中色/高度）。
  // 非法/缺失回退默认五槽（Threads 实测：首页/私信/发布/通知/我的）。搜索走 feed 顶栏圆钮。
  // 每项：key/label/icon(内置键或自定义图标URL)/selectedIcon/iconSize/color/selectedColor/path；
  // raised=凸起胶囊(发布槽)；badge='unread'=未读红点(通知槽)。跨端契约见 shared/nav-config.ts。
  let NAV_CONFIG: NavConfigRuntime = loadNavConfig()
  let NAV: NavItemRuntime[] = NAV_CONFIG.items
  // 官方图标为实心 fill path（threads.com 实测），不再走 stroke 线稿模板
  const iconSvg = (d: string, color: string) =>
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="${color}"><path d="${d}"/></svg>`
  const toDataUri = (svg: string) => `url("data:image/svg+xml;base64,${btoa(unescape(encodeURIComponent(svg)))}")`
  // H5 桌面视口把小程序渲染成一根 640px 宽的手机栏，但 rpx 换算若按**整屏宽度**走，
  // 底栏高度与图标会被放大到 1.5~2 倍（614 宽时图标 43px）、且只在挂载时算一次，
  // 缩放窗口也不重算——这就是"导航键特别大且不跟着页面自适应"的来源。
  // 换算基准钉在手机宽度（≤414），桌面/平板与手机得到同一套视觉尺寸。
  const H5_NAV_DESIGN_MAX_WIDTH = 414
  const rpx2px = (rpx: number) => rpx
    * (Math.min(document.documentElement.clientWidth, H5_NAV_DESIGN_MAX_WIDTH) / 750)
  const bar = document.createElement('div')
  bar.id = 'h5-page-chrome'
  const back = document.createElement('button')
  back.id = 'h5-page-chrome-back'
  back.setAttribute('aria-label', '返回')
  // 与页内公共页头（FeigeTopbar）同一枚 chevron 图标：此前这里是 '‹' 字形（细、黑、与图标不同色），
  // 同一个应用出现两种返回箭头。改成图标元素 + CSS 镜像成左向。
  const backIcon = document.createElement('span')
  backIcon.className = 'h5-chrome-back-icon'
  back.appendChild(backIcon)
  // 站内路由栈：SPA 会话内见过的 hash。有来路时 history.back()（保留原生页栈语义），
  // 直达落地（外链/刷新进入）时回首页——history.length 含浏览器全局历史，不可靠。
  const routeStack: string[] = []
  let lastSeenHash: string | null = null
  /** 站内返回的唯一实现：全局返回栏与页面内页头（FeigeTopbar）共用同一套栈判据。
      routeStack 记录"SHA 会话内发生过的跳转"，长度 ≥1 说明上一页还在站内栈里
      （此前要求 >1，导致从广场点进任意页后按返回会直接跳首页，而不是回到来路页）。 */
  const goBackInApp = () => {
    if (routeStack.length >= 1) history.back()
    else location.hash = '#/home'
  }
  back.addEventListener('click', goBackInApp)
  // 页内页头（FeigeTopbar）在 H5 无栈信息：交给外壳判断，避免 hash 直跳进入时
  // `Taro.navigateBack()` 静默失效、页面卡在原地（本轮实测）。
  ;(globalThis as { __feigeBack?: () => void }).__feigeBack = goBackInApp
  const title = document.createElement('span')
  title.id = 'h5-page-chrome-title'
  bar.append(back, title)
  /**
   * 底部玻璃栏留给页面的"避让高度"：从栏顶到视口底的距离。
   * 栏是悬浮的（底边还留 8px + 安全区），只测 height 会让页面内容被玻璃压住一截；
   * 取 rect.top 到视口底的差值，把悬浮间隙与安全区一次算进去（隐藏时写 0）。
   */
  const navReservePx = (el: HTMLElement): number => {
    const rect = el.getBoundingClientRect()
    if (rect.height === 0 || getComputedStyle(el).display === 'none') return 0
    return Math.max(0, Math.round((window.innerHeight || rect.bottom) - rect.top))
  }

  /** 只记路由栈，不改任何外壳显隐——hashchange 当场旧页还在屏上，
     此刻切底栏/返回栏会让用户先看到"旧页面掉了一条栏"，再看到新页面（话题广场右侧闪帧的根因）。 */
  const noteRoute = () => {
    if (location.hash !== lastSeenHash) {
      if (lastSeenHash !== null) routeStack.push(location.hash)
      lastSeenHash = location.hash
    }
  }

  /** Taro H5 的页面容器把路由写进 id（/v2/pages/topics/index?stamp=AB），
      用它可以精确找到"这一路由对应的那一页"，而不是盲取第一个/最后一个 .taro_page。 */
  const pagePathOf = (el: HTMLElement): string => (el.id || '').split('?')[0]
  const findRoutePage = (path: string): { pages: HTMLElement[]; index: number } => {
    const pages = Array.from(document.querySelectorAll<HTMLElement>('.taro_page'))
    return { pages, index: pages.findIndex(el => pagePathOf(el) === path) }
  }
  /** 目标页已经挂上 taro_page_show，并且它后面没有仍处于 show 的页面（返回时旧页还没移除时不算就绪）。 */
  const routePageReady = (path: string): boolean => {
    const { pages, index } = findRoutePage(path)
    if (index < 0) {
      // 低代码别名（#/home）与宿主页的真实 id 不是 hash 路径：目标一定是最新页，
      // 只要页面数量已增加且最后一页已 show，就按就绪处理；hash 刚变、新页还没建时不能抢跑。
      // The route observer closes over this baseline before the handler is initialized.
      // eslint-disable-next-line no-use-before-define
      if (pages.length <= routeStartPageCount) return false
      const last = pages[pages.length - 1]
      return Boolean(last?.classList.contains('taro_page_show'))
    }
    if (!pages[index].classList.contains('taro_page_show')) return false
    for (let i = index + 1; i < pages.length; i += 1) {
      if (pages[i].classList.contains('taro_page_show')) return false
    }
    return true
  }

  // 路由切换不是"hash 一变就换外壳"：Taro 先把新页停在视口右侧、再给 show、最后才隐藏旧页。
  // 旧页还在屏上时提前摘底栏/返回栏，会出现"旧页面掉一条栏 + 右侧闪白边"的单帧闪动
  // （2026-11-22 话题广场 390×844 逐帧复现，旧页 x0 仍可见、底栏已 display:none）。
  // 这里把外壳显隐压到目标页真正 show 的那一拍，MutationObserver 在 paint 前执行，
  // 新旧页与底栏在同一帧完成交接；1200ms 兜底防 Taro 异常时外壳永久不更新。
  let pendingRouteHash: string | null = null
  let routeFallbackTimer: number | null = null
  let routeStartPageCount = 0

  const applyRouteChrome = () => {
    if (pendingRouteHash === null) return
    pendingRouteHash = null
    if (routeFallbackTimer !== null) {
      window.clearTimeout(routeFallbackTimer)
      routeFallbackTimer = null
    }
    noteRoute()
    // These handlers are initialized below and only invoked after mount.
    // eslint-disable-next-line no-use-before-define
    syncChrome()
    // eslint-disable-next-line no-use-before-define
    syncNav()
    // eslint-disable-next-line no-use-before-define
    refreshNotifBadge()
  }

  const tryApplyRouteChrome = () => {
    if (pendingRouteHash === null) return
    if (location.hash !== pendingRouteHash) return
    const path = pendingRouteHash.replace(/^#/, '').split('?')[0]
    if (routePageReady(path)) applyRouteChrome()
  }

  const scheduleRouteChrome = () => {
    noteRoute()
    // 同一目标可能先被 title 事件触发一次、再被 hashchange 触发一次；
    // 起跑页数只能在"新目标"时采样，否则第二次会把已建好的页算进基线，别名页永远判不就绪。
    if (pendingRouteHash !== location.hash) {
      routeStartPageCount = document.querySelectorAll('.taro_page').length
    }
    pendingRouteHash = location.hash
    if (routeFallbackTimer !== null) window.clearTimeout(routeFallbackTimer)
    const expected = pendingRouteHash
    routeFallbackTimer = window.setTimeout(() => {
      routeFallbackTimer = null
      if (pendingRouteHash === expected && location.hash === expected) applyRouteChrome()
    }, 1200)
    // 单元测试/宿主尚未挂载任何 .taro_page 时没有"旧页在屏"的闪帧可言，
    // 且没有 show 事件可等；直接同步落定，避免把外壳拖到 1200ms 兜底。
    if (document.querySelectorAll('.taro_page').length === 0) {
      applyRouteChrome()
      return
    }
    tryApplyRouteChrome()
  }

  const syncChrome = () => {
    // hash 已变但路由事件还没到（Taro 在同一个 task 里先建页/写标题，hashchange 是后到的宏任务），
    // 或路由换页尚未 show：一律不落显隐，交给 scheduleRouteChrome 在目标页真正就绪时统一应用。
    if (pendingRouteHash !== null) return
    if (location.hash !== lastSeenHash) {
      scheduleRouteChrome()
      return
    }
    const path = location.hash.replace(/^#/, '').split('?')[0]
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
      // 低代码宿主页（/#/v2/pages/lowcode/index?pageKey=xxx）与别名页同属落地页：
      // 模板内页头（page-header）已自带标题栏，若再叠 H5 全局返回栏会出现双标题/重叠（用户反馈项）。
      || path.startsWith('/v2/pages/lowcode/index')
      // 私信页自带完整页头（返回键 60×60 + 标题「私信」+ 搜索/更多），
      // 宽屏再叠一条全局返回栏就是上下两个返回箭头（1307 实测：全局键 394,0、页面键 409,59）。
      || path.startsWith('/v2/pages/chat/index')
      // my-posts 已改用公共页头 FeigeTopbar：页内返回走外壳 routeStack（`__feigeBack`），
      // 与全局返回栏功能等价，因此隐藏全局栏避免上下两行标题（390 实测过双页头）。
      || path.startsWith('/v2/pages/my-posts/index')
      // 钱包/账本四页同样已改用 FeigeTopbar（页内返回走 routeStack），全局栏退让，避免两行标题。
      || path.startsWith('/v2/pages-trade/wallet/index')
      || path.startsWith('/v2/pages-trade/withdrawals/index')
      || path.startsWith('/v2/pages-trade/wallet-withdraw/index')
      // 板块 / 学生认证 / 支付记录 / 支付详情 / 跑腿订单 / 二手订单 六页自带 FeigeTopbar 页头
      // （2026-11-10 统一迁移）：页内返回走 routeStack，全局栏必须退让，
      // 否则 390 实测会出现"全局返回键 + 页内返回键"两个箭头、两行标题。
      || path.startsWith('/v2/pages-trade/board/index')
      || path.startsWith('/v2/pages-trade/verification/index')
      || path.startsWith('/v2/pages-trade/payments/index')
      || path.startsWith('/v2/pages-trade/payments-detail/index')
      || path.startsWith('/v2/pages-trade/errand-order/index')
      || path.startsWith('/v2/pages-trade/secondhand-order/index')
      || path.startsWith('/v2/pages-trade/rider-earnings/index')
      // 话题广场 / 话题内容流已改用 FeigeTopbar（inset 版），全局栏退让，避免两行标题。
      || path.startsWith('/v2/pages/topics/index')
      || path.startsWith('/v2/pages/topic-feed/index')
      // 管理订单页已改用 FeigeTopbar（排序入口在 right 插槽）。
      || path.startsWith('/v2/pages-trade/admin-orders/index')
      // 定向邀约（rider-invites）也用 FeigeTopbar：此前漏登记，390 实测同时出现
      // 全局返回栏（h41）与页内页头（15/361 h46）——两个返回箭头 + 两行标题。
      || path.startsWith('/v2/pages-trade/rider-invites/index')
      // 搜索页自己的顶栏是"返回 + 搜索输入框"复合行，已按 46PX 口径对齐；全局栏退让避免两行。
      || path.startsWith('/v2/pages-trade/search/index')
      // 第 21 批：原先"全局返回栏 + 页内左对齐 36rpx 大标题"那一派（9 页）整体迁到 FeigeTopbar，
      // 全站二级页只剩一种页头形制（88rpx 高 / 32rpx 居中标题 / 左向返回）。页内大标题已删除，
      // 只保留各自的引导语（intro/subtitle），所以全局栏必须退让，否则会出现空标题栏。
      || path.startsWith('/v2/pages/tasks/index')
      || path.startsWith('/v2/pages/rewards/index')
      || path.startsWith('/v2/pages/help/index')
      || path.startsWith('/v2/pages/reports/index')
      || path.startsWith('/v2/pages/appeal/index')
      || path.startsWith('/v2/pages-trade/invite/index')
      || path.startsWith('/v2/pages-trade/offers/index')
      || path.startsWith('/v2/pages-trade/address-book/index')
      || path.startsWith('/v2/pages-trade/browse-history/index')
      // 发布跑腿 / 发布二手：页内原本是"取消 | 居中标题 | 占位"三段式，与全局栏叠成两行标题；
      // 已迁 FeigeTopbar（取消挪到右槽，返回走 routeStack，栈空兜底回广场），全局栏退让。
      || path.startsWith('/v2/pages-trade/errand-publish/index')
      || path.startsWith('/v2/pages-trade/listing-publish/index')
      // 注：errand-order / secondhand-order 等页已迁 FeigeTopbar（见上方条目），不再需要全局栏补位。
    const show = !chromeless && path !== '/' && !embedPreview
    bar.style.display = show ? 'flex' : 'none'
    document.body.classList.toggle('h5-chrome-on', show)
    // 底栏只在 tab 语义页显示（与小程序 tabBar 一致）：非 tab 页（发帖/设置/任务/详情…）
    // 在 weapp 里没有底部菜单，H5 常驻会让"页面自己的底条"和"应用底栏"两条并排。
    // H5 底栏比 weapp 的 tabBar 多两个槽（通知），这些槽的目的地页必须显示底栏——
    // 它们同时是"进出无返回栏"的 NAV 目的地（chromeless），底栏是唯一出口（此前通知中心
    // 既没有返回栏也没有底栏，错误态下用户被困在页内）。
    // 低代码宿主页（/v2/pages/lowcode/index）是分享落地页，保留底栏作为出口。
    const tabOn = TAB_PAGES.some(p => path.startsWith(p))
      // 凸起发布槽（raised）是"调起弹层"的按钮，不是页面目的地：它的 path 指向发帖页，
      // 但发帖页在 weapp 里没有 tabBar，不能因为落在这条 path 上就显示底栏。
      || NAV.some(n => !n.raised && path.startsWith(n.path))
      || path.startsWith('/v2/pages/lowcode/index')
    document.body.classList.toggle('h5-tab-on', tabOn)
    // 底栏真实高度（含安全区）同步给页面：非 tab 页写 0，
    // 让「发帖/详情/发布」这类页面自己的底条能贴着视口底边，不留 61PX 死白条。
    const navEl = document.querySelector<HTMLElement>('#h5-bottomnav')
    const navH = tabOn && navEl ? navReservePx(navEl) : 0
    document.documentElement.style.setProperty('--h5-bottomnav-h', `${navH}px`)
    if (show) {
      title.textContent = document.title || ''
      // 首屏直达（SPA 会话内无来路）时返回键改为「回首页」语义，仍显示
      back.style.visibility = 'visible'
      markOwnTitle()
      // 页面内容通常晚于 title 一拍渲染完成（H5 首屏分块渲染），补两次判重；
      // 都是随路由触发的短定时器，不引常驻轮询。
      window.setTimeout(markOwnTitle, 350)
      window.setTimeout(markOwnTitle, 1200)
    }
  }
  /**
   * 返回栏标题判重（手机 + 宽屏同一判据）：
   * 页面正文顶部若已有与 document.title 同文、字号 ≥15px 的页头标题（tasks/help/rewards/offers…），
   * 返回栏就不再重复一遍（body.h5-title-dup → 标题隐藏，只留返回键）；
   * `growth/settings/feedback` 这类页没有大标题，返回栏补上标题，页面才有名字。
   */
  function markOwnTitle(): void {
    // A delayed check can outlive its shell (or the H5 document during teardown).
    // Detached shell callbacks must not inspect or update the replacement page.
    if (typeof document === 'undefined' || !bar.isConnected) return
    const want = (document.title || '').trim()
    if (!want) return
    const path = location.hash.replace(/^#/, '').split('?')[0]
    const { pages, index } = findRoutePage(path)
    // 换页时旧页可能还在 DOM 里；必须查目标路由页，否则会拿上一页的标题结构误判新页的判重结果。
    const page = index >= 0 ? pages[index] : pages[pages.length - 1]
    if (!page) return
    let own = false
    const nodes = page.querySelectorAll<HTMLElement>('*')
    for (const el of Array.from(nodes).slice(0, 120)) {
      if (el.children.length > 0) continue
      if ((el.textContent || '').trim() !== want) continue
      const rect = el.getBoundingClientRect()
      if (rect.top < 0 || rect.top > 320) continue
      // 阈值取 15px：页头级大标题在手机端是 36rpx ≈ 18.7px，但也有页面用 30/32rpx 的紧凑页头
      // （browse-history 15.6px、errand-order/errand-publish 16.64px）——阈值卡 18 会把它们漏判成"无自有标题"，
      // 于是返回栏再补一条标题，屏幕上就是两行同一个字。文案必须与 document.title 完全相同、且顶部 320px 内，
      // 才会命中，正文里的区块标题只是同字不同义时也不会误伤。
      if (parseFloat(getComputedStyle(el).fontSize) >= 15) {
        own = true
        break
      }
    }
    document.body.classList.toggle('h5-title-dup', own)
  }
  const mount = () => {
    document.body.prepend(bar)
    // 刷新时机统一交给 mountNav 末尾的 subscribeShellChanges（路由/标题/主题三类事件）；
    // 这里不再挂 hashchange、更不再起 setInterval（P2-3：常驻定时器在移动端持续耗电）。
    noteRoute()
    syncChrome()
  }
  if (document.body) mount()
  else document.addEventListener('DOMContentLoaded', mount)

  // 2026-11-23：H5 外壳只保留小程序形态（单列 + 底部菜单），不再注入桌面左栏。
  // 左栏（肥哥 brand + 图标列）会随视口宽度出现/改宽，同一页面在 1024 与 1383 下结构不同；
  // 用户要求"无论窗口多大都按小程序来"，因此整条左栏从 DOM 与样式里一起移除。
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
    // H5 不用 Taro.showActionSheet：实测它渲染出的 .taro__actionSheet 高度恒为 0（容器 390x0），
    // 选项不可见也不可点，等于"点了加号没反应/只闪一块白"。这里改用应用自己的主题化底部弹层。
    if (item.raised && item.path.startsWith('/v2/pages/publish/index')) {
      const go = (url: string) => {
        if (process.env.TARO_ENV === 'h5') {
          location.replace(`#${url}`)
        } else if (TAB_PAGES.some(p => url.startsWith(p))) {
          void Taro.switchTab({ url })
        } else {
          void Taro.redirectTo({ url })
        }
      }
      if (process.env.TARO_ENV === 'h5') {
        openPublishSheet([
          { label: '发帖', onTap: () => go(`${item.path}?kind=POST`) },
          { label: '发布组局', onTap: () => go(`${item.path}?kind=PARTY`) },
        ])
        return
      }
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
        fail: () => undefined, // 用户取消选择：不打断，停留在原页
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

  // 底栏槽位重建（V107）：初始挂载与服务端配置到位后共用；先清空再按当前 NAV 重建。
  const buildNavItems = () => {
    bottom.replaceChildren()
    bottomItems.length = 0
    // 折射是叠在"普通模糊"之上的一层位移滤镜：Chromium 的 backdrop-filter 链里
    // `url(...) blur(...)` 会丢掉 blur，所以父层保持 blur+saturate，本层只做边缘折射。
    // 这样图标文字下面是糊成色块的背景，而不是能读出来的正文（Apple 玻璃的可读性来源）。
    const refractLayer = document.createElement('div')
    refractLayer.className = 'h5-bottomnav-refract'
    refractLayer.setAttribute('aria-hidden', 'true')
    bottom.append(refractLayer)
    for (const item of NAV) {
      const bItem = document.createElement('div')
      bItem.className = 'h5-bottomnav-item'
      bItem.dataset.nav = item.key
      // 底栏是 H5 唯一常驻导航：补齐语义与键盘可达（此前只有鼠标/触屏可点）
      bItem.title = item.label || '发布'
      bItem.setAttribute('role', 'link')
      bItem.setAttribute('aria-label', bItem.title)
      bItem.tabIndex = 0
      if (item.raised) bItem.classList.add('h5-bottomnav-item--create')
      if (item.badge === 'unread') bItem.dataset.badge = 'unread'
      // 逐项选中态形状：inherit=跟随整栏；凸起发布键保持自己的固定形态，不参与覆盖。
      const activeStyle = item.raised ? 'inherit' : (item.activeStyle ?? 'inherit')
      bItem.dataset.activeStyle = activeStyle
      // 未选中形状：颜色跟本槽未选中色，浓度单独可调；凸起发布键不参与。
      bItem.dataset.idleStyle = item.raised ? 'none' : (item.idleStyle ?? 'none')
      bItem.style.setProperty('--nav-item-idle-opacity', String(Math.max(20, Math.min(100, item.idleOpacity ?? 100)) / 100))
      if (item.slotWidth && item.slotWidth > 0) {
        bItem.style.flex = `0 0 ${Math.round(rpx2px(item.slotWidth))}px`
        bItem.style.width = `${Math.round(rpx2px(item.slotWidth))}px`
      }
      const bIcon = document.createElement('div')
      bIcon.className = 'h5-bottomnav-icon'
      const bLabel = document.createElement('div')
      bLabel.className = 'h5-bottomnav-label'
      bLabel.textContent = item.label
      const showLabel = item.label && (item.labelVisible !== false) && (NAV_CONFIG.glass?.labelVisible !== false)
      if (showLabel) {
        if (item.labelFontSize) bLabel.style.fontSize = `${Math.round(rpx2px(item.labelFontSize) * 10) / 10}px`
      } else {
        // 保留 label 节点并隐藏：发布槽的 CSS（.h5-bottomnav-item--create .h5-bottomnav-label）
        // 以及配置项 labelVisible=false 都靠同一节点控制，别在不同构建路径里删节点导致结构漂移。
        bLabel.style.display = 'none'
      }
      bItem.append(bIcon, bLabel)
      if (item.badge === 'unread' || item.key === 'dm') {
        const dot = document.createElement('span')
        dot.className = 'h5-nav-dot'
        const badgeSize = item.badgeSize && item.badgeSize > 0 ? item.badgeSize : NAV_CONFIG.glass?.badgeSize
        const badgeColor = item.badgeColor || NAV_CONFIG.glass?.badgeColor
        if (badgeSize) {
          dot.style.width = `${Math.round(rpx2px(badgeSize) * 10) / 10}px`
          dot.style.height = dot.style.width
        }
        if (badgeColor) dot.style.background = badgeColor
        bIcon.append(dot)
      }
      bItem.addEventListener('click', () => navTo(item))
      bItem.addEventListener('keydown', (e) => {
        if (e.key !== 'Enter' && e.key !== ' ') return
        e.preventDefault()
        navTo(item)
      })
      bottom.append(bItem)
      bottomItems.push(bItem)
    }
  }

  // 通知未读红点：60 秒节流拉一次 unreadCount（进通知页清零后由下一次刷新收敛）
  let notifBadgeAt = 0
  const refreshNotifBadge = (force = false) => {
    // 无令牌不发：未读数是"我的"数据，匿名拉取只会拿回 401（红点本来就该隐藏）。
    if (!signedIn()) return
    const now = Date.now()
    if (!force && now - notifBadgeAt < 60000) return
    notifBadgeAt = now
    return readNavBadge().then((badge) => {
      if (!badge) return
      document.querySelectorAll<HTMLElement>('#h5-bottomnav .h5-nav-dot').forEach(el => {
        const item = el.closest<HTMLElement>('[data-nav]')
        const visible = item?.dataset.badge === 'unread' ? badge.notifDot : badge.dmDot
        el.style.display = visible ? 'block' : 'none'
      })
    })
  }
  onBadgeChange(() => refreshNotifBadge(true))

  // 全局样式落地（V107）：背景色/高度随配置；页面高度扣减用 --feige-nav-height（渲染后的真实高度）。
  // 上边框（borderStyle）：black=深色分隔线、white=浅色分隔线、none=无分隔线（对标微信 tabBar borderStyle）。
  const rgbaHex = (hex: string, percent: number): string => {
    const h = hex.replace('#', '')
    const r = parseInt(h.slice(0, 2), 16)
    const g = parseInt(h.slice(2, 4), 16)
    const b = parseInt(h.slice(4, 6), 16)
    return `rgba(${r}, ${g}, ${b}, ${Math.max(0, Math.min(100, percent)) / 100})`
  }

  const applyGlassVars = (dark: boolean) => {
    const glass = NAV_CONFIG.glass
    if (!glass) return
    const s = bottom.style
    const len = (rpx: number) => `${Math.round(rpx2px(rpx) * 10) / 10}px`
    s.setProperty('--glass-fill', rgbaHex(dark ? glass.darkFillColor : glass.fillColor,
      dark ? glass.darkFillOpacity : glass.fillOpacity))
    s.setProperty('--glass-tint', rgbaHex(dark ? glass.darkTintColor : glass.tintColor,
      dark ? glass.darkTintOpacity : glass.tintOpacity))
    s.setProperty('--glass-border', rgbaHex(dark ? glass.darkBorderColor : glass.borderColor,
      dark ? glass.darkBorderOpacity : glass.borderOpacity))
    s.setProperty('--glass-hairline', rgbaHex(dark ? glass.darkHairlineColor : glass.hairlineColor,
      dark ? glass.darkHairlineOpacity : glass.hairlineOpacity))
    s.setProperty('--glass-shadow', rgbaHex(dark ? glass.darkShadowColor : glass.shadowColor,
      dark ? glass.darkShadowOpacity : glass.shadowOpacity))
    s.setProperty('--glass-highlight', rgbaHex('#FFFFFF', glass.highlightOpacity))
    s.setProperty('--glass-active-fill', rgbaHex(glass.activeFillColor,
      dark ? Math.max(glass.activeFillOpacity, 16) : glass.activeFillOpacity))
    s.setProperty('--glass-active-border', rgbaHex(glass.activeFillColor, glass.activeBorderOpacity))
    s.setProperty('--glass-create-fill', rgbaHex(glass.activeFillColor,
      dark ? Math.max(glass.createFillOpacity, 16) : glass.createFillOpacity))
    s.setProperty('--glass-blur', `${glass.blur}px`)
    s.setProperty('--glass-saturate', `${glass.saturation}%`)
    s.setProperty('--glass-material-opacity', `${glass.materialOpacity / 100}`)
    s.setProperty('--glass-radius', len(glass.radius))
    s.setProperty('--glass-side-margin', len(glass.sideMargin))
    s.setProperty('--glass-bottom-gap', len(glass.bottomGap))
    s.setProperty('--glass-border-width', `${Math.max(0, glass.borderWidth / 2)}px`)
    s.setProperty('--glass-shadow-blur', len(glass.shadowBlur))
    s.setProperty('--glass-shadow-y', len(glass.shadowY))
    s.setProperty('--glass-active-radius', len(glass.activeRadius))
    s.setProperty('--glass-active-scale', `${glass.activeIconScale / 100}`)
    s.setProperty('--glass-create-width', len(glass.createWidth))
    s.setProperty('--glass-create-radius', len(glass.createRadius))
    s.setProperty('--glass-badge-size', len(glass.badgeSize))
    s.setProperty('--glass-badge-color', glass.badgeColor)
    s.setProperty('--glass-label-size', len(glass.labelFontSize))
    s.setProperty('--glass-label-weight', String(glass.labelWeight))
    s.setProperty('--glass-icon-gap', len(glass.iconLabelGap))
    s.setProperty('--glass-item-gap', len(glass.itemGap))
    s.setProperty('--glass-item-pad-y', len(glass.itemPaddingY))
    s.setProperty('--glass-item-radius', len(glass.itemRadius))
  }

  const currentDark = () => {
    const explicit = document.documentElement.dataset.theme
    return explicit ? explicit === 'dark' : window.matchMedia('(prefers-color-scheme: dark)').matches
  }

  /** 管理端开了"底栏跟随皮肤"时返回当前皮肤色板；否则 null（用底栏自己的配色）。 */
  const navFollowChrome = () => {
    if (NAV_CONFIG.skinPolicy?.tabBarFollowSkin !== true) return null
    const skin = (document.documentElement.dataset.skin || 'threads') as SkinId
    return skinChrome(skin, currentDark())
  }

  const applyNavReserve = () => {
    const reserve = navReservePx(bottom)
    document.documentElement.style.setProperty('--feige-nav-height', `${reserve}px`)
    document.documentElement.style.setProperty('--h5-bottomnav-h', `${reserve}px`)
  }
  const applyNavChromeStyle = () => {
    const heightPx = Math.max(44, Math.round(rpx2px(NAV_CONFIG.height)))
    const glass = NAV_CONFIG.glass
    const glassEnabled = glass?.enabled !== false
    const followChrome = navFollowChrome()
    // 材质开关必须落到 DOM：否则关掉 enabled 后 H5 仍保留 backdrop-filter/高光伪元素，
    // 视觉上还是液态，运营以为开关没生效。is-solid 在 app.scss 里清掉整套玻璃层。
    bottom.classList.toggle('is-solid', !glassEnabled)
    bottom.classList.toggle('is-glass', glassEnabled)
    // 玻璃态由 --feige-glass-nav-* 令牌（已随皮肤写入）负责，实底才需要皮肤底色。
    bottom.style.background = glassEnabled ? '' : (followChrome?.bg || NAV_CONFIG.backgroundColor)
    // 高度是下限而不是硬裁切线：8px 描边 + 120% 选中图标时内容会比配置高度多 5px，
    // 硬写 height 会把选中胶囊的底边和标签压出视口（实测 390 宽下右下角被切）。
    // 用 min-height 保留运营设置，内容真的放不下时让栏体向上长，不向下溢出屏幕。
    bottom.style.height = 'auto'
    bottom.style.minHeight = `${heightPx}px`
    // 上边框：玻璃底栏的边框/高光由 `--feige-glass-nav-border/sheen` 提供，
    // 默认 black 预设那根 `rgba(0,0,0,.08)` 会横穿玻璃顶边、把"液态"压成塑料条（深色下尤其明显）。
    // 只有管理端明确要求 none/white/自定义色时才写内联覆盖；默认配置交给玻璃令牌。
    const disabledBorder = NAV_CONFIG.borderStyle === 'none' || (NAV_CONFIG.borderWidth ?? 0) <= 0
    if (followChrome && !disabledBorder) {
      // 跟随皮肤时分隔线取皮肤描边色（底栏自身配色的 black/white 预设会被强皮肤色盖住）
      const widthPx = Math.max(1, (NAV_CONFIG.borderWidth ?? 1) / 2)
      bottom.style.borderTop = `${widthPx}px ${NAV_CONFIG.borderLineStyle || 'solid'} ${followChrome.border}`
    } else {
      const explicitBorder = disabledBorder
        || NAV_CONFIG.borderStyle === 'white'
        || !!NAV_CONFIG.borderColor
      bottom.style.borderTop = explicitBorder ? navBorderCss(NAV_CONFIG) : ''
    }
    // 布局/字号/红点/发布键这些共用参数在普通实底也要落到 DOM：
    // 以前只在开启液态时写变量，关掉玻璃后 itemGap/labelFontSize/badgeSize/createWidth
    // 全部回落到 CSS 硬编码值，后台滑杆看起来能调、端上却没反应。
    applyGlassVars(false)
    // 用渲染后栏顶到视口底的距离（含悬浮间隙/安全区/边框）作为页面避让值：
    // 配置高度（98rpx）与真实渲染高度并不相等，写配置值会让内容被玻璃压住。
    // 选中态会换更大的选中图标/加粗描边，真实高度在 syncNav 之后才稳定，这里先落一次。
    applyNavReserve()
    // 底栏高度只经 CSS 变量交给 .taro_page 的 max-height 扣减；**不要**再给 body 加 padding——
    // body 的 min-height 已是 100vh/dvh，再叠一份底栏留白会多出约 98px 的幽灵外层滚动，
    // 切页/滚动时整页被顶起再回弹（用户反馈的"抖动"就是这个）。
  }

  // 主题感知：跟随令牌同样的双通道（显式 data-theme 优先，否则系统）。
  // 颜色优先级：槽位自定色（color/selectedColor）→ 全局默认（NAV_CONFIG.color/selectedColor）→ 主题兜底；
  // 全局色留空（''，未配置/历史数组形态）时整链落到主题兜底——主题切换对默认底栏仍有可见效果。
  // 图标：内置键按当前状态色渲染 SVG；自定义图标（URL）按选中/未选中态各用一张图，不做重着色。
  const applyNavTheme = () => {
    const dark = currentDark()
    if (NAV_CONFIG.glass?.enabled !== false) applyGlassVars(dark)
    // 兜底色取自 nav-theme（与 weapp custom-tab-bar 同一份常量）；取值理由写在那里，避免两端各改各的。
    const { foreground: baseFg, muted: baseMut } = navThemeColors(dark)
    // 跟随皮肤：选中/未选中色改吃皮肤主色与三级文字色；槽位自定色仍然优先。
    const followChrome = navFollowChrome()
    const themeFg = followChrome?.primary ?? baseFg
    const themeMut = followChrome?.muted ?? baseMut
    const solidActive = followChrome
      ? followChrome.primary
      : (typeof NAV_CONFIG.selectedColor === 'string' && /^#[0-9a-fA-F]{6}$/.test(NAV_CONFIG.selectedColor)
        ? NAV_CONFIG.selectedColor
        : themeFg)
    bottom.style.setProperty('--nav-solid-active', solidActive)
    const stateColor = (on: boolean, item: NavItemRuntime) => {
      const global = followChrome
        ? (on ? followChrome.primary : followChrome.muted)
        : (on ? NAV_CONFIG.selectedColor : NAV_CONFIG.color)
      const color = on ? (item.selectedColor ?? global) : (item.color ?? global)
      return typeof color === 'string' && /^#[0-9a-fA-F]{6}$/.test(color) ? color : (on ? themeFg : themeMut)
    }
    const iconImage = (icon: string | undefined, color: string): string => {
      if (typeof icon === 'string' && /^https?:\/\//.test(icon)) return `url("${icon}")`
      // 未知/空图标按空路径回退：仍产出主题色占位 data URI（空白但合法），渲染不抛错
      const d = typeof icon === 'string' && icon in NAV_ICON_PATHS
        ? NAV_ICON_PATHS[icon as keyof typeof NAV_ICON_PATHS]
        : ''
      return toDataUri(iconSvg(d, color))
    }
    // 图标：按钮自身尺寸由 CSS 决定（26PX 的方块），这里只画背景图，不写内联宽高。
    const paintIcon = (el: HTMLElement, on: boolean, item: NavItemRuntime) => {
      const icon = on && item.selectedIcon ? item.selectedIcon : item.icon
      el.style.backgroundImage = iconImage(icon, stateColor(on, item))
      const baseSize = on && (item.selectedIconSize ?? 0) > 0 ? item.selectedIconSize! : (item.iconSize ?? DEFAULT_ICON_SIZE)
      const size = Math.max(20, Math.round(rpx2px(baseSize)))
      el.style.width = `${size}px`
      el.style.height = `${size}px`
    }
    document.querySelectorAll<HTMLElement>('.h5-bottomnav-item').forEach((el) => {
      const on = el.classList.contains('is-active')
      const item = NAV.find(n => n.key === el.dataset.nav)
      if (!item) return
      const onColor = stateColor(true, item)
      const shapeColor = item.activeBgColor || onColor
      const shapeFillOpacity = typeof item.activeBgOpacity === 'number' ? item.activeBgOpacity : 16
      const shapeBorderOpacity = typeof item.activeBorderOpacity === 'number' ? item.activeBorderOpacity : 36
      const borderColor = item.activeBorderColor || shapeColor
      const borderWidth = typeof item.activeBorderWidth === 'number' ? item.activeBorderWidth : 1
      const underlineWidth = typeof item.underlineWidth === 'number' ? item.underlineWidth : 2
      const glowOpacity = typeof item.glowOpacity === 'number' ? item.glowOpacity : 42
      const glowRadius = typeof item.glowRadius === 'number' ? item.glowRadius : 5
      el.style.setProperty('--nav-item-active', shapeColor)
      el.style.setProperty('--nav-item-active-soft', rgbaHex(shapeColor, shapeFillOpacity))
      el.style.setProperty('--nav-item-active-border', rgbaHex(borderColor, shapeBorderOpacity))
      el.style.setProperty('--nav-item-active-border-width', `${borderWidth}px`)
      el.style.setProperty('--nav-item-active-glow', rgbaHex(shapeColor, glowOpacity))
      el.style.setProperty('--nav-item-glow-radius', `${glowRadius}px`)
      el.style.setProperty('--nav-item-underline-width', `${underlineWidth}px`)
      el.style.setProperty('--nav-item-underline-line', underlineWidth > 0 ? 'underline' : 'none')
      const idleShapeOpacity = typeof item.idleBgOpacity === 'number' ? item.idleBgOpacity : 20
      const idleShapeColor = item.idleBgColor || stateColor(false, item)
      el.style.setProperty('--nav-item-idle-soft', rgbaHex(idleShapeColor, idleShapeOpacity))
      // 未选中 pill 的描边：颜色缺省跟随形状色，粗细 0 = 不画边框（存量配置外观不变）。
      const idleBorderWidth = typeof item.idleBorderWidth === 'number' ? item.idleBorderWidth : 0
      const idleBorderOpacity = typeof item.idleBorderOpacity === 'number' ? item.idleBorderOpacity : 36
      el.style.setProperty('--nav-item-idle-border', rgbaHex(item.idleBorderColor || idleShapeColor, idleBorderOpacity))
      el.style.setProperty('--nav-item-idle-border-width', `${idleBorderWidth}px`)
      // 普通实底的发布键不再借用玻璃底色（白底风格下 activeFillColor 也是白，会直接隐形）：
      // 取本槽选中形状色，浓度/描边由后台的发布键参数控制。
      el.style.setProperty('--nav-create-fill', rgbaHex(shapeColor, NAV_CONFIG.glass?.createFillOpacity ?? 14))
      el.style.setProperty('--nav-create-border', rgbaHex(borderColor, shapeBorderOpacity))
      el.style.setProperty('--nav-create-border-width', `${borderWidth}px`)
      const icon = el.querySelector<HTMLElement>('.h5-bottomnav-icon')
      if (icon) paintIcon(icon, on, item)
      const label = el.querySelector<HTMLElement>('.h5-bottomnav-label')
      if (label) label.style.color = stateColor(on, item)
    })
  }

  // 服务端配置到位（V107）：换新配置 → 重建槽位 → 重绘高亮与样式。
  const syncNav = () => {
    const path = location.hash.replace(/^#/, '').split('?')[0]
    const current = NAV.find(n => path.startsWith(n.path))?.key ?? ''
    bottomItems.forEach((el) => el.classList.toggle('is-active', el.dataset.nav === current))
    applyNavTheme()
    // 选中态换图标尺寸/描边粗细会改变真实栏高；避让值必须按最终布局重算，
    // 否则大字号+大图标会把页面内容压在栏下一截。
    applyNavReserve()
  }

  const rebuildNavChrome = () => {
    // The navigation builder runs after all chrome helpers are initialized.
    // eslint-disable-next-line no-use-before-define
    ensureLiquidRefraction()
    buildNavItems()
    applyNavChromeStyle()
    // 配置响应恰好落在换页途中时，不抢跑外壳显隐/高亮；settle 后会按新配置统一落定。
    if (pendingRouteHash !== null || location.hash !== lastSeenHash) {
      scheduleRouteChrome()
      return
    }
    syncChrome()
    syncNav()
    refreshNotifBadge(true)
  }
  h5NavConfigSink = (cfg: NavConfigRuntime) => {
    NAV_CONFIG = cfg
    NAV = cfg.items
    if (bottom.isConnected) rebuildNavChrome()
  }

  // 设置页切换皮肤后，外壳底栏立即换色（不等下一次路由/配置拉取）。
  window.addEventListener('feige:skin-changed', () => {
    if (bottom.isConnected) rebuildNavChrome()
  })

  /**
   * H5 自绘底部选择表（替代 Taro.showActionSheet）。
   * 原因：Taro 的 H5 actionSheet 实测渲染成 0 高容器（`.taro__actionSheet` 390x0）——
   * 点"+"后既看不到"发帖/发布组局"，也点不动，屏幕上只剩一块白色残影。
   * 这里用应用令牌重画：遮罩 + 底表 + 取消，跟随深色、支持 Esc / 点遮罩关闭、
   * 打开期间锁 body 滚动，关闭后还原。
   */
  function openPublishSheet(options: Array<{ label: string; onTap: () => void }>) {
    const prev = document.getElementById('h5-publish-sheet')
    if (prev) prev.remove()
    const mask = document.createElement('div')
    mask.id = 'h5-publish-sheet'
    const panel = document.createElement('div')
    panel.className = 'h5-publish-sheet__panel'
    panel.setAttribute('role', 'dialog')
    panel.setAttribute('aria-modal', 'true')
    function close() {
      document.removeEventListener('keydown', onKey)
      document.documentElement.style.removeProperty('overflow')
      mask.remove()
    }
    function onKey(ev: KeyboardEvent) { if (ev.key === 'Escape') close() }
    for (const opt of options) {
      const btn = document.createElement('button')
      btn.type = 'button'
      btn.className = 'h5-publish-sheet__item'
      btn.textContent = opt.label
      btn.addEventListener('click', () => { close(); opt.onTap() })
      panel.append(btn)
    }
    const cancel = document.createElement('button')
    cancel.type = 'button'
    cancel.className = 'h5-publish-sheet__cancel'
    cancel.textContent = '取消'
    cancel.addEventListener('click', close)
    panel.append(cancel)
    mask.append(panel)
    mask.addEventListener('click', (ev) => { if (ev.target === mask) close() })
    document.documentElement.style.setProperty('overflow', 'hidden')
    document.addEventListener('keydown', onKey)
    document.body.append(mask)
  }

  // 液态玻璃折射（渐进增强）：Chromium 支持把 SVG 滤镜当作 backdrop-filter。
  // Apple 的玻璃是"中心清晰、靠近圆角边缘才弯折"的透镜，不是整条随机噪点；
  // 所以这里用运行时生成的边缘位移图（中心 R/G=128 不位移，越靠边位移越大），
  // 并在同一个 SVG 滤镜里先高斯模糊、再位移、再提高饱和/亮度。
  // Safari/iOS 不支持该组合，CSS.supports 判定失败时保留 CSS 里的纯 blur 降级。
  const ensureLiquidRefraction = () => {
    const glass = NAV_CONFIG.glass
    let supported: boolean
    try {
      supported = typeof CSS !== 'undefined'
        && typeof CSS.supports === 'function'
        && CSS.supports('backdrop-filter', 'url(#h5-liquid-refraction)')
    } catch {
      supported = false
    }
    if (supported && !document.getElementById('h5-liquid-refraction-svg')) {
      const edgeMap = (() => {
        const width = 256
        const height = 80
        const canvas = document.createElement('canvas')
        canvas.width = width
        canvas.height = height
        const ctx = canvas.getContext('2d')
        if (!ctx) return ''
        const image = ctx.createImageData(width, height)
        for (let y = 0; y < height; y += 1) {
          for (let x = 0; x < width; x += 1) {
            const nx = (x / (width - 1)) * 2 - 1
            const ny = (y / (height - 1)) * 2 - 1
            // 三次幂把位移压在边缘：中间完全不弯，左右圆角处才像透镜一样折背景。
            const edge = Math.pow(Math.max(Math.abs(nx), Math.abs(ny)), 3)
            const offsetX = nx * edge
            const offsetY = ny * edge
            const index = (y * width + x) * 4
            image.data[index] = Math.round(128 + offsetX * 127)
            image.data[index + 1] = Math.round(128 + offsetY * 127)
            image.data[index + 2] = 128
            image.data[index + 3] = 255
          }
        }
        ctx.putImageData(image, 0, 0)
        return canvas.toDataURL('image/png')
      })()
      if (edgeMap) {
        const ns = 'http://www.w3.org/2000/svg'
        const svg = document.createElementNS(ns, 'svg')
        svg.id = 'h5-liquid-refraction-svg'
        svg.setAttribute('width', '0')
        svg.setAttribute('height', '0')
        svg.setAttribute('aria-hidden', 'true')
        svg.style.position = 'absolute'
        svg.style.pointerEvents = 'none'
        const filter = document.createElementNS(ns, 'filter')
        filter.id = 'h5-liquid-refraction'
        filter.setAttribute('x', '0')
        filter.setAttribute('y', '0')
        filter.setAttribute('width', '100%')
        filter.setAttribute('height', '100%')
        filter.setAttribute('color-interpolation-filters', 'sRGB')
        const blur = document.createElementNS(ns, 'feGaussianBlur')
        blur.setAttribute('in', 'SourceGraphic')
        blur.setAttribute('stdDeviation', '12')
        blur.setAttribute('result', 'blurred')
        const map = document.createElementNS(ns, 'feImage')
        map.setAttribute('href', edgeMap)
        map.setAttribute('x', '0')
        map.setAttribute('y', '0')
        map.setAttribute('width', '100%')
        map.setAttribute('height', '100%')
        map.setAttribute('preserveAspectRatio', 'none')
        map.setAttribute('result', 'map')
        const displace = document.createElementNS(ns, 'feDisplacementMap')
        displace.setAttribute('in', 'blurred')
        displace.setAttribute('in2', 'map')
        displace.setAttribute('scale', '36')
        displace.setAttribute('xChannelSelector', 'R')
        displace.setAttribute('yChannelSelector', 'G')
        displace.setAttribute('result', 'refracted')
        const saturate = document.createElementNS(ns, 'feColorMatrix')
        saturate.setAttribute('in', 'refracted')
        saturate.setAttribute('type', 'saturate')
        saturate.setAttribute('values', '2.1')
        saturate.setAttribute('result', 'saturated')
        const brighten = document.createElementNS(ns, 'feComponentTransfer')
        brighten.setAttribute('in', 'saturated')
        for (const channel of ['R', 'G', 'B']) {
          const func = document.createElementNS(ns, `feFunc${channel}`)
          func.setAttribute('type', 'linear')
          func.setAttribute('slope', '1.04')
          brighten.append(func)
        }
        filter.append(blur, map, displace, saturate, brighten)
        svg.append(filter)
        document.body.append(svg)
      }
    }
    if (document.getElementById('h5-liquid-refraction-svg')) {
      const filter = document.getElementById('h5-liquid-refraction') as SVGFilterElement | null
      if (filter) {
        const blurNode = filter.querySelector('feGaussianBlur')
        if (blurNode) blurNode.setAttribute('stdDeviation', String(glass?.blur ?? 12))
        const displaceNode = filter.querySelector('feDisplacementMap')
        if (displaceNode) displaceNode.setAttribute('scale', String(glass?.refraction ?? 36))
        const satNode = filter.querySelector('feColorMatrix')
        if (satNode) satNode.setAttribute('values', String((glass?.saturation ?? 210) / 100))
      }
      const enabled = glass?.enabled !== false && glass?.refractionEnabled !== false
      bottom.classList.toggle('is-liquid-refract', Boolean(supported && enabled))
    }
  }

  const mountNav = () => {
    ensureLiquidRefraction()
    document.body.append(bottom)
    buildNavItems()
    applyNavChromeStyle()
    // 外壳刷新改为事件驱动（P2-3）：
    //   route  → hashchange/popstate，记录路由栈，但显隐等目标页 show 后再落（见 scheduleRouteChrome）；
    //   title  → Taro 路由渲染完写 document.title 的那一拍（原来靠 800ms 轮询兜住）；
    //   theme  → 显式切主题或系统配色变化，重绘图标颜色。
    // 未读红点自身有 60s 节流（refreshNotifBadge），路由切换时调用不会产生额外请求。
    subscribeShellChanges((reason) => {
      if (reason === 'route') {
        scheduleRouteChrome()
        return
      }
      // 标题/主题在换页途中到达时不要抢跑：等目标页 show 后一次对齐，
      // 否则返回栏标题、判重高度会先按新页算、却仍贴在旧页上。
      if (pendingRouteHash !== null) return
      if (location.hash !== lastSeenHash) {
        scheduleRouteChrome()
        return
      }
      syncChrome()
      syncNav()
    })
    // page show / 旧页移除都只改 class 或 DOM；Observer 在浏览器绘制前同步执行，
    // 保证外壳显隐与页面交接同一帧落定（不会出现新页已出现、底栏还晚一帧的状态）。
    if (typeof MutationObserver !== 'undefined') {
      const pageObserver = new MutationObserver(() => {
        tryApplyRouteChrome()
      })
      pageObserver.observe(document.body, {
        subtree: true,
        childList: true,
        attributes: true,
        attributeFilter: ['class'],
      })
    }
    syncChrome()
    syncNav()
    refreshNotifBadge(true)
  }
  if (document.body) mountNav()
  else document.addEventListener('DOMContentLoaded', mountNav)

  // 视口变化（窗口缩放/设备旋转/浏览器缩放）后按新宽度重算底栏高度与图标尺寸：
  // 此前只在挂载时算一次，窗口大小变了底栏纹丝不动。防抖 120ms，避免拖拽窗口时抖动。
  let navViewportTimer: ReturnType<typeof setTimeout> | null = null
  window.addEventListener('resize', () => {
    if (navViewportTimer) clearTimeout(navViewportTimer)
    navViewportTimer = setTimeout(() => {
      navViewportTimer = null
      applyNavChromeStyle()
      applyNavTheme()
    }, 120)
  })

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
    // 遮罩挂在 body 上、`position:fixed;inset:0`、z-index 99999，**不会随路由消失**：
    // 实测一次组件崩溃后，用户点底栏换页，新页 DOM 正常渲染却仍被这张灰卡盖住，
    // 只能靠刷新脱身（2026-11-13 数据态实拍：membership 崩一次，后续 campus/topics 全被盖）。
    // 路由一变就把遮罩摘掉——崩溃页本身仍需刷新才能恢复，换页则不该被牵连。
    /** 路由变化后摘遮罩：只摘一次，摘掉即解绑。 */
    const dropOverlayOnRouteChange = (): void => {
      document.getElementById('h5-crash-overlay')?.remove()
      window.removeEventListener('hashchange', dropOverlayOnRouteChange)
    }
    window.addEventListener('hashchange', dropOverlayOnRouteChange)
  }
}

export default app
