/**
 * 金额解析（2026-11-28，P3-2）。
 *
 * 低代码数据绑定拿到的是后端 JSON：金额可能是 minor 整数、也可能是 BigDecimal
 * 序列化后的字符串（"1990" / "19.90"）。这里把"能认的形态"收窄成一个纯函数，
 * 供列表/卡片统一使用，避免各处 `typeof === 'number'` 少写一个分支就静默不显示价格。
 */

/** 整数分金额：number 或纯数字字符串；只接受非负整数（"19.9" 是元，不是分）。 */
export function minorAmountOf(value: unknown): number | null {
  if (typeof value === 'number') return Number.isSafeInteger(value) && value >= 0 ? value : null
  if (typeof value === 'string' && /^\d{1,12}$/.test(value.trim())) return Number(value.trim())
  return null
}

/** 元金额：number 或一两位小数的字符串；货币符号、千分位、负数、科学计数法一律不认。 */
export function yuanAmountOf(value: unknown): number | null {
  if (typeof value === 'number') return Number.isFinite(value) && value >= 0 ? value : null
  if (typeof value === 'string' && /^\d{1,9}(\.\d{1,2})?$/.test(value.trim())) return Number(value.trim())
  return null
}

/** 统一展示为 ¥x.xx；无有效值返回空串（调用方据此不渲染价格行）。 */
export function formatPrice(minor: unknown, yuan: unknown): string {
  const minorValue = minorAmountOf(minor)
  if (minorValue !== null) return `¥${(minorValue / 100).toFixed(2)}`
  const yuanValue = yuanAmountOf(yuan)
  if (yuanValue !== null) return `¥${yuanValue.toFixed(2)}`
  return ''
}
