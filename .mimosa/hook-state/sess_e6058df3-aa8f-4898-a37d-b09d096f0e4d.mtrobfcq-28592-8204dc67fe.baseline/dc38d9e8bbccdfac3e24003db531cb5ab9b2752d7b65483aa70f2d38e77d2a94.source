/**
 * 确认对话框 composable — 可复用确认弹窗 + 自定义按钮 + 异步支持
 */
import Taro from '@tarojs/taro'
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'

export interface ConfirmOptions {
  title?: string
  content: string
  confirmText?: string
  cancelText?: string
  confirmColor?: string
  cancelColor?: string
  /** 是否显示取消按钮，默认 true */
  showCancel?: boolean
}

export function useConfirm() {
  const { t } = useI18n()
  const confirming = ref(false)

  /** 显示确认对话框，返回 Promise<boolean> */
  const confirm = (options: ConfirmOptions): Promise<boolean> => {
    return new Promise((resolve) => {
      Taro.showModal({
        title: options.title || t('提示'),
        content: options.content,
        confirmText: options.confirmText || t('确定'),
        cancelText: options.cancelText || t('取消'),
        confirmColor: options.confirmColor || '#4f46e5',
        cancelColor: options.cancelColor || '#999',
        showCancel: options.showCancel ?? true,
        success: (res) => resolve(res.confirm),
        fail: () => resolve(false),
      })
    })
  }

  /** 显示确认对话框并执行异步操作 */
  const confirmAndRun = async (
    options: ConfirmOptions,
    onConfirm: () => Promise<void>,
  ): Promise<boolean> => {
    const ok = await confirm(options)
    if (!ok) return false
    confirming.value = true
    try {
      await onConfirm()
      return true
    } catch {
      return false
    } finally {
      confirming.value = false
    }
  }

  return {
    confirming,
    confirm,
    confirmAndRun,
  }
}
