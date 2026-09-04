/**
 * 金额校验工具函数 — BUG-245 防御
 *
 * 统一金额校验规则:
 *   - 非空、是有效数字
 *   - > 0
 *   - <= 999999.99
 *   - 小数位 <= 2
 *
 * 使用方式:
 *   import { validateAmount } from '@/utils/validate'
 *   const { valid, error } = validateAmount(form.orderCost)
 *   if (!valid) { Taro.showToast({ title: error!, icon: 'none' }); return }
 */

export interface ValidationResult {
  valid: boolean
  error?: string
  value?: number
}

/**
 * 校验金额是否合法
 * @param amount 金额值（number 或 string）
 * @returns 校验结果
 */
export function validateAmount(amount: number | string): ValidationResult {
  const num = typeof amount === 'string' ? parseFloat(amount) : amount

  if (isNaN(num)) {
    return { valid: false, error: '请输入有效金额' }
  }

  if (num <= 0) {
    return { valid: false, error: '金额必须大于0' }
  }

  if (num > 999999.99) {
    return { valid: false, error: '金额不能超过999999.99' }
  }

  const decimals = (String(num).split('.')[1] || '').length
  if (decimals > 2) {
    return { valid: false, error: '金额最多两位小数' }
  }

  return { valid: true, value: num }
}

/**
 * 校验手机号是否合法
 * @param phone 手机号
 * @returns 是否合法
 */
export function validatePhone(phone: string): boolean {
  return /^1[3-9]\d{9}$/.test(phone)
}

/**
 * 校验QQ号是否合法
 * @param qq QQ号
 * @returns 是否合法
 */
export function validateQQ(qq: string): boolean {
  return /^[1-9]\d{4,11}$/.test(qq)
}
