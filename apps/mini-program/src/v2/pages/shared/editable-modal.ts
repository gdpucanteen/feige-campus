/**
 * 可编辑确认框（处置理由随手写）。
 *
 * 为什么不用原生 `Taro.showModal({ editable: true })` 直接写：
 * Taro 的类型里没有 `editable/placeholderText`（微信基础库 2.17+ 才有，H5 端忽略），
 * 直接传会被 `vue-tsc` 拒；这里做一次收口，既保住类型，也让"读出来的输入"只有一处口径。
 *
 * 语义：确认 = 执行；取消 = 不执行。输入留空时由调用方回落默认理由
 * （服务端要求 reason 2~500 字，空串必然 400，所以绝不能把空串原样送上去）。
 */
import Taro from '@tarojs/taro'

export interface ReasonModalResult {
  confirm: boolean
  /** 已裁掉首尾空白的输入；取消时为空串。 */
  text: string
}

export async function showReasonModal(title: string, content: string, placeholder: string): Promise<ReasonModalResult> {
  const options = { title, content, editable: true, placeholderText: placeholder } as unknown as Parameters<typeof Taro.showModal>[0]
  const result = await Taro.showModal(options) as unknown as { confirm?: boolean; content?: string }
  return { confirm: Boolean(result.confirm), text: (result.content ?? '').trim() }
}
