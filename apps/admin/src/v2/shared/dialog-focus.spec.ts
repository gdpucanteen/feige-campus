/**
 * 弹窗焦点归还的边界条件。
 *
 * 钉住四件事，都是"看似能用、实际会出问题"的那几格：
 *  1) 记的是当时的 activeElement；
 *  2) body 不算触发点（否则"归还"等于把焦点丢回 body）；
 *  3) 元素已从 DOM 移除时不慌不报错（表格行被删了，触发按钮也没了）；
 *  4) 两个弹窗各记各的，互不串台。
 */
import { describe, expect, it, beforeEach } from 'vitest'
import { useDialogFocusReturn } from './dialog-focus'

function button(label: string): HTMLButtonElement {
  const el = document.createElement('button')
  el.textContent = label
  document.body.appendChild(el)
  return el
}

beforeEach(() => {
  document.body.innerHTML = ''
})

describe('useDialogFocusReturn', () => {
  it('关闭后把焦点还给打开弹窗的按钮', () => {
    const trigger = button('编辑')
    trigger.focus()
    const focus = useDialogFocusReturn()
    focus.remember()
    // 模拟弹窗打开后焦点被移入弹窗
    const closeButton = button('取消')
    closeButton.focus()
    focus.restore()
    expect(document.activeElement).toBe(trigger)
  })

  it('body 不算触发点：没有可归还的按钮时不动焦点', () => {
    document.body.focus()
    const focus = useDialogFocusReturn()
    focus.remember()
    const other = button('别处')
    other.focus()
    focus.restore()
    expect(document.activeElement).toBe(other)
  })

  it('触发按钮已从 DOM 移除时安静跳过，而不是把焦点丢到 body', () => {
    const trigger = button('编辑')
    trigger.focus()
    const focus = useDialogFocusReturn()
    focus.remember()
    trigger.remove()
    const survivor = button('还在')
    survivor.focus()
    expect(() => focus.restore()).not.toThrow()
    expect(document.activeElement).toBe(survivor)
  })

  it('两个弹窗各记各的，不串台', () => {
    const first = button('新建')
    const second = button('编辑')
    const one = useDialogFocusReturn()
    const two = useDialogFocusReturn()

    first.focus()
    one.remember()
    second.focus()
    two.remember()

    one.restore()
    expect(document.activeElement).toBe(first)
    two.restore()
    expect(document.activeElement).toBe(second)
  })

  it('restore 只生效一次：还完就清空，避免把焦点拽回已经结束的操作', () => {
    const trigger = button('新建')
    trigger.focus()
    const focus = useDialogFocusReturn()
    focus.remember()
    const other = button('后续')
    focus.restore()
    expect(document.activeElement).toBe(trigger)
    other.focus()
    focus.restore()
    expect(document.activeElement).toBe(other)
  })
})
