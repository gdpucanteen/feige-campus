import { t } from '../../i18n'
/**
 * 低代码运行时的 Taro 平台适配器（阶段六，双端共用）。
 * weapp/H5 的能力差异全部收敛在这里：动作执行器与取数器只依赖注入接口。
 */
import Taro from '@tarojs/taro'
import { copyFailureHint, copyText } from '../../shared/clipboard'
import { feigeToast } from '../../shared/toast'
import type { ActionPlatform } from '../action/action-executor'
import { findSettingsOperation } from '../../../../../../packages/api-contract/src/lowcode/settings-operations'
import type { DataSourceTransport } from '../data/data-source-fetcher'
import type { RuntimeTransport } from '../runtime/runtime-page-store'
import type { components } from '@api-schema'

type LowcodeRuntimePage = components['schemas']['LowcodeRuntimePage']

/** 设置写回的操作表：每个登记操作一个显式函数，接口路径在这里是字面量。
 *  不把 operation.path 直接喂给 apiClient——路径必须能被契约门禁静态解析。 */
async function putProfilePrivacy(payload: Record<string, unknown>): Promise<void> {
  const { apiClient } = await import('../../services/api/client')
  await apiClient.put<unknown>('/api/v2/profile-privacy', payload)
}

const SETTINGS_SAVERS: Record<string, (payload: Record<string, unknown>) => Promise<void>> = {
  'profile-privacy': putProfilePrivacy,
}

/** 运行时页面拉取：走 V2 client（带鉴权/租户隔离/401 刷新）。 */
export function taroRuntimeTransport(): RuntimeTransport {
  return {
    async getRuntimePage(pageKey: string): Promise<LowcodeRuntimePage> {
      const { fetchLowcodeRuntimePage } = await import('../../services/api/lowcode')
      return fetchLowcodeRuntimePage(pageKey)
    },
  }
}

/** 数据源取数传输：仅允许 GET，路径由取数器按注册表构造。 */
export function taroDataSourceTransport(): DataSourceTransport {
  return {
    get(path: string, query?: Record<string, string | number | undefined>) {
      return import('../../services/api/client').then(({ apiClient }) => apiClient.get<unknown>(path, query))
    },
  }
}

function currentPath(): string {
  const pages = Taro.getCurrentPages()
  const current = pages[pages.length - 1]
  return current ? '/' + current.route : ''
}

/** 动作执行器的 Taro 实现（表单收集由 use-lowcode-page 自动补齐，此处只提供其余能力）。 */
export function taroActionPlatform(): Omit<ActionPlatform, 'getFormValues'> {
  return {
    navigateTo(path: string) {
      Taro.navigateTo({ url: path }).catch(() => {
        feigeToast(t('mini.misc.pageOpenFailed'))
      })
    },
    navigateBack() {
      Taro.navigateBack().catch(() => {
        // 无历史栈（从分享/扫码直接进入）：兜底回信息流；tabBar 页必须 switchTab
        Taro.switchTab({ url: '/v2/pages/feed/index' }).catch(() => {
          feigeToast(t('mini.misc.pageOpenFailed'))
        })
      })
    },
    currentPath,
    navigateToLogin() {
      // 登录成功后的回跳由既有 auth 页流程决定；用户返回后重按动作即可继续
      // （运行时页面 onShow 会重新检查登录态）。
      Taro.navigateTo({ url: '/v2/pages/auth/index' }).catch(() => {
        feigeToast(t('mini.common.loginRequired'))
      })
    },
    isAuthenticated() {
      // R-15 收尾复查结论：此处**登记无需迁移**——lowcode 渲染层是同步纯函数/非 Vue 组件，
      // 引入 Pinia 会破坏渲染层的可测试性与懒加载边界；读取的 storage key 与 session store
      // 同源（既有 token 封装唯一 key），无第二套登录态来源。
      try {
        return Taro.getStorageSync('v2_access_token') !== ''
      } catch {
        return false
      }
    },
    async showModal(title: string, content: string) {
      const res = await Taro.showModal({ title, content })
      return res.confirm === true
    },
    async setClipboard(text: string) {
      // P3-3：非安全上下文下给"长按选择"指引，不再只有一句t('mini.common.copyFailed')
      const outcome = await copyText(text)
      feigeToast(outcome.copied ? t('mini.common.copied') : copyFailureHint(outcome.reason))
    },
    callPhone(phoneNumber: string) {
      Taro.makePhoneCall({ phoneNumber }).catch(() => {
        feigeToast(t('mini.misc.dialFailed'))
      })
    },
    async openExternal(url: string) {
      // weapp 无法打开外部网页：降级为复制链接（如实提示，不伪装打开成功）
      const outcome = await copyText(url)
      feigeToast(outcome.copied ? t('mini.misc.linkCopiedBrowser') : copyFailureHint(outcome.reason))
    },
    sharePage(title: string) {
      feigeToast(t('mini.misc.shareMenuHint', { title }))
    },
    track(eventKey: string, params?: Record<string, string>) {
      // 观测通道：weapp 上报 API 可用时上报，否则落 warn（阶段六观测接线点；
      // console 仅允许 warn/error —— 见 eslint no-console 配置）
      // 埋点不得反向打断业务动作：空事件名上报了也无从归类，直接丢弃；
      // 上报器同步抛错只落 warn，不向调用方冒泡（点按/跳转不能被埋点带崩）。
      const key = typeof eventKey === 'string' ? eventKey.trim() : ''
      if (!key) {
        console.warn('[lowcode.track] 空事件名，已丢弃')
        return
      }
      const reporter = (Taro as unknown as { reportEvent?: (event: string, data: unknown) => void }).reportEvent
      if (typeof reporter === 'function') {
        try {
          reporter.call(Taro, key, params ?? {})
        } catch (cause) {
          console.warn('[lowcode.track] 上报失败', key, cause)
        }
      } else {
        console.warn('[lowcode.track]', key, params ?? {})
      }
    },
    toast(message: string) {
      feigeToast(message)
    },
    async saveSettings(operationKey: string, payload: Record<string, unknown>) {
      const operation = findSettingsOperation(operationKey)
      if (!operation) {
        return { ok: false, code: 'SETTINGS_OPERATION_UNKNOWN', message: `设置操作 ${operationKey} 未登记` }
      }
      const saver = SETTINGS_SAVERS[operation.operationKey]
      if (!saver) {
        return { ok: false, code: 'SETTINGS_OPERATION_UNSUPPORTED', message: `设置操作 ${operationKey} 尚未接线` }
      }
      try {
        await saver(payload)
        return { ok: true }
      } catch (error) {
        return {
          ok: false,
          code: 'SETTINGS_SAVE_FAILED',
          message: (error as Error).message || '设置保存失败',
        }
      }
    },
  }
}
