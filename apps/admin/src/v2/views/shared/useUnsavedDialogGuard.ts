/**
 * 后台弹窗/抽屉的“未保存离开”拦截。
 *
 * 只解决一件事：用户已经改过表单、又点 X / 取消 / 蒙层 / Esc 时，先确认再关，
 * 避免把刚填的内容静默丢掉。是否“改过”由调用方按自己的表单快照判断——本工具
 * 不猜字段，也不替页面做脏检查。
 *
 * 用法：
 *   const { guardClose } = useUnsavedDialogGuard(() => isDirty.value)
 *   <el-dialog :before-close="guardClose" ...>
 *   取消按钮 @click="guardClose(() => (visible = false))"
 *
 * 成功保存、服务端 409 强制关窗等“程序性关闭”仍可直接改 v-model，不应被拦。
 */
import { ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'

export type DialogDone = () => void

export function useUnsavedDialogGuard(isDirty: () => boolean) {
  const { t } = useI18n()

  async function confirmDiscard(): Promise<boolean> {
    if (!isDirty()) return true
    try {
      await ElMessageBox.confirm(
        t('admin.v2.common.unsavedLeave'),
        t('admin.v2.common.unsavedLeaveTitle'),
        {
          type: 'warning',
          confirmButtonText: t('admin.v2.common.discardChanges'),
          cancelButtonText: t('admin.v2.common.keepEditing'),
        },
      )
      return true
    } catch {
      return false
    }
  }

  function guardClose(done: DialogDone): void {
    if (!isDirty()) {
      done()
      return
    }
    void confirmDiscard().then((confirmed) => {
      if (confirmed) done()
    })
  }

  return { guardClose, confirmDiscard }
}
