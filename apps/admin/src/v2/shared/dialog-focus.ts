/**
 * 弹窗焦点归还（2026-11-11）。
 *
 * 背景：Element Plus 的 `el-dialog` 打开时会把焦点移进弹窗（`trap-focus`），但关闭后
 * 焦点常常落回 `document.body`——键盘用户按 Tab 会从页面最顶上重新走一遍，运营在长表格
 * 里点「编辑」改完一行，得再按几十次 Tab 才回得到刚才那一列。这不是"好看不好看"的问题，
 * 是"改完一行回不到下一行"。
 *
 * 用法（每个弹窗一份实例，别共用——两个弹窗各自记得自己的触发按钮）：
 *   const createFocus = useDialogFocusReturn()
 *   function openCreateDialog() { createFocus.remember(); createVisible.value = true }
 *   <el-dialog v-model="createVisible" @closed="createFocus.restore()">
 *
 * 为什么记 `document.activeElement` 而不是让调用方传 `$event`：打开函数多半在模板里
 * 用 `@click="openCreateDialog"` 直接调用，拿不到事件对象；按钮被点后就是 activeElement，
 * 这一条比给每个入口改签名更省，也更不容易漏。
 */
export interface DialogFocusReturn {
  /** 打开弹窗前调用：记下当前焦点元素（通常是触发那颗按钮） */
  remember: () => void
  /** 弹窗 `@closed` 时调用：把焦点还回去；元素已从 DOM 移除则什么都不做 */
  restore: () => void
}

export function useDialogFocusReturn(): DialogFocusReturn {
  let last: HTMLElement | null = null

  function remember(): void {
    const active = typeof document === 'undefined' ? null : document.activeElement
    // body/documentElement 不算"触发点"：记下来再还回去等于没还
    last = active instanceof HTMLElement && active !== document.body ? active : null
  }

  function restore(): void {
    const element = last
    last = null
    if (element !== null && element.isConnected) element.focus()
  }

  return { remember, restore }
}
