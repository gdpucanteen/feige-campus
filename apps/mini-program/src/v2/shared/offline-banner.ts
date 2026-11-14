import Taro from '@tarojs/taro'
import { t } from '../i18n'
import { feigeToast } from './toast'

/**
 * 全局断网提示条。
 *
 * 弱网 / 切后台回来时请求会成片失败，用户却不知道是网断了——只看到列表刷不出、
 * 提交没反应，反复点按钮。这里监听网络状态：断网在顶部顶出一条固定提示，恢复自动消失。
 *
 * 双端口径不同（受最小改动约束）：
 *   - H5：入口文件本就注入全局 chrome（返回栏 / 底栏），这里同手法往 body 顶一条固定条，
 *     带滑入滑出动画，恢复即收回。
 *   - weapp：没有跨页全局浮层原语——要挂固定条得在每个页面加组件，违背最小改动；
 *     退化为「断网 / 恢复」各一条 toast 提示存在性即可。
 */
const OFFLINE_TEXT = () => t('mini.misc.offline')
const ONLINE_TEXT = () => t('mini.misc.online')

let banner: HTMLDivElement | null = null
let wasOffline = false
let installed = false

function ensureBanner(): HTMLDivElement {
  if (banner) return banner
  const el = document.createElement('div')
  el.id = 'feige-offline-banner'
  el.textContent = OFFLINE_TEXT()
  el.style.cssText = [
    /* 1400：高于底部弹层（1301）、低于隐私同意（1500）。此前与隐私弹层同为 9999，
       首启断网时两条浮层会互相压盖。 */
    'position:fixed', 'top:0', 'left:0', 'right:0', 'z-index:var(--feige-z-banner, 1400)',
    /* 刘海/灵动岛机型：不叠 safe-area，横幅会被状态栏切掉一半。 */
    'padding:calc(10px + env(safe-area-inset-top)) 12px 10px', 'text-align:center',
    'font-size:13px', 'line-height:1.2',
    'background:#c62828', 'color:#ffffff',
    'transform:translateY(-100%)', 'transition:transform .2s ease',
  ].join(';')
  document.body.appendChild(el)
  banner = el
  return el
}

function setOfflineH5(offline: boolean): void {
  if (process.env.TARO_ENV !== 'h5' || typeof document === 'undefined') return
  const el = ensureBanner()
  el.style.transform = offline ? 'translateY(0)' : 'translateY(-100%)'
}

function apply(offline: boolean): void {
  if (offline === wasOffline) return
  wasOffline = offline
  setOfflineH5(offline)
  // weapp（无 DOM 浮层）：断网 / 恢复各弹一次 toast，提示存在性即可。
  if (process.env.TARO_ENV !== 'h5') {
    feigeToast(offline ? OFFLINE_TEXT() : ONLINE_TEXT(), { duration: 2000 })
  }
}

/** 应用启动时调用一次：取初始网络快照 + 订阅后续变化。 */
export function initOfflineBanner(): void {
  if (installed) return
  installed = true
  // 启动时就可能已离线（开屏断网）：先取一次快照。
  Taro.getNetworkType?.().then((res) => {
    if (res.networkType === 'none') apply(true)
  }).catch(() => undefined)
  Taro.onNetworkStatusChange?.((res) => {
    apply(!res.isConnected)
  })
}
