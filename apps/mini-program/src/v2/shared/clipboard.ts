import { t } from '../i18n'
import Taro from '@tarojs/taro'

/**
 * 复制文本的统一出口（P3-3）。
 *
 * 为什么需要一个出口：H5 的 `Taro.setClipboardData` 走 `navigator.clipboard`，而
 * `navigator.clipboard` **只在安全上下文**存在——http 访问的站点（内网/临时域名/本地直连
 * 都算）根本拿不到这个 API。原调用点分两种写法，两种都在说谎：
 *   - `await Taro.setClipboardData(...)` + `catch { toast(t('mini.common.copyFailed')) }`：只告诉用户"失败"，
 *     不说怎么办，用户反复点同一按钮；
 *   - `void Taro.setClipboardData?.(...)` + 无条件 `toast(t('mini.common.copied'))`：**成了也报、没成也报**，
 *     用户去粘贴时拿到的是上一次剪贴板内容。
 *
 * 这里统一返回明确结局，不安全上下文在**调用前**就判定（不再发一次注定失败的请求），
 * 并给出"请长按选择文本"的可执行指引。
 */

export type CopyFailureReason = 'insecure-context' | 'rejected'

export type CopyOutcome =
  | { copied: true }
  | { copied: false; reason: CopyFailureReason }

/** 当前宿主能否自动复制。非 H5（weapp）一律 true：小程序原生壳不缺这个能力。 */
export function canAutoCopy(): boolean {
  if (typeof window === 'undefined') return true
  return window.isSecureContext !== false
}

/** 复制失败的提示文案：不同原因给不同的可执行指引。 */
export function copyFailureHint(reason: CopyFailureReason): string {
  return reason === 'insecure-context'
    ? t('mini.misc.copyInsecure')
    : t('mini.misc.copyFailed')
}

/** 复制一段文本。失败时不抛错（调用方按结局提示即可）。 */
export async function copyText(text: string): Promise<CopyOutcome> {
  if (!canAutoCopy()) return { copied: false, reason: 'insecure-context' }
  try {
    await Taro.setClipboardData({ data: text })
    return { copied: true }
  } catch {
    return { copied: false, reason: 'rejected' }
  }
}

/** 复制 + 统一提示：成功/失败各提示一次，失败带可执行指引。 */
export async function copyTextWithToast(text: string, successTitle = t('mini.common.copied')): Promise<CopyOutcome> {
  const outcome = await copyText(text)
  if (outcome.copied) Taro.showToast({ title: successTitle, icon: 'none' })
  else Taro.showToast({ title: copyFailureHint(outcome.reason), icon: 'none' })
  return outcome
}
