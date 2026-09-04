/**
 * validate 工具函数单元测试
 * 覆盖: validateAmount / validatePhone / validateQQ
 */
import { describe, it, expect } from 'vitest'
import { validateAmount, validatePhone, validateQQ } from './validate'

describe('validate 工具函数', () => {
  // ============ validateAmount ============
  describe('validateAmount', () => {
    it('有效金额应通过校验', () => {
      const result = validateAmount(100.50)
      expect(result.valid).toBe(true)
      expect(result.value).toBe(100.50)
    })

    it('字符串金额应解析为数字', () => {
      const result = validateAmount('50.25')
      expect(result.valid).toBe(true)
      expect(result.value).toBe(50.25)
    })

    it('零金额应报错', () => {
      const result = validateAmount(0)
      expect(result.valid).toBe(false)
      expect(result.error).toBe('金额必须大于0')
    })

    it('负金额应报错', () => {
      const result = validateAmount(-10)
      expect(result.valid).toBe(false)
      expect(result.error).toBe('金额必须大于0')
    })

    it('超过最大金额应报错', () => {
      const result = validateAmount(1000000)
      expect(result.valid).toBe(false)
      expect(result.error).toBe('金额不能超过999999.99')
    })

    it('非数字字符串应报错', () => {
      const result = validateAmount('abc')
      expect(result.valid).toBe(false)
      expect(result.error).toBe('请输入有效金额')
    })

    it('小数位超过两位应报错', () => {
      const result = validateAmount(10.123)
      expect(result.valid).toBe(false)
      expect(result.error).toBe('金额最多两位小数')
    })

    it('刚好两位小数应通过', () => {
      const result = validateAmount(10.99)
      expect(result.valid).toBe(true)
    })

    it('整数应通过', () => {
      const result = validateAmount(100)
      expect(result.valid).toBe(true)
    })

    it('边界值 999999.99 应通过', () => {
      const result = validateAmount(999999.99)
      expect(result.valid).toBe(true)
    })

    it('NaN 应报错', () => {
      const result = validateAmount(NaN)
      expect(result.valid).toBe(false)
      expect(result.error).toBe('请输入有效金额')
    })

    it('空字符串应报错', () => {
      const result = validateAmount('')
      expect(result.valid).toBe(false)
      expect(result.error).toBe('请输入有效金额')
    })
  })

  // ============ validatePhone ============
  describe('validatePhone', () => {
    it('正确手机号应返回 true', () => {
      expect(validatePhone('13812345678')).toBe(true)
      expect(validatePhone('15912345678')).toBe(true)
      expect(validatePhone('18612345678')).toBe(true)
    })

    it('非 1 开头应返回 false', () => {
      expect(validatePhone('23812345678')).toBe(false)
    })

    it('第二位为 0/1/2 应返回 false', () => {
      expect(validatePhone('12012345678')).toBe(false)
      expect(validatePhone('11012345678')).toBe(false)
      expect(validatePhone('12112345678')).toBe(false)
    })

    it('位数不足应返回 false', () => {
      expect(validatePhone('1381234567')).toBe(false)
    })

    it('位数过多应返回 false', () => {
      expect(validatePhone('138123456789')).toBe(false)
    })

    it('包含非数字字符应返回 false', () => {
      expect(validatePhone('1381234abcd')).toBe(false)
      expect(validatePhone('13a12345678')).toBe(false)
    })

    it('空字符串应返回 false', () => {
      expect(validatePhone('')).toBe(false)
    })
  })

  // ============ validateQQ ============
  describe('validateQQ', () => {
    it('有效 QQ 号应返回 true', () => {
      expect(validateQQ('12345')).toBe(true)
      expect(validateQQ('123456789')).toBe(true)
      expect(validateQQ('12345678901')).toBe(true)
    })

    it('以 0 开头应返回 false', () => {
      expect(validateQQ('012345')).toBe(false)
    })

    it('位数过少应返回 false', () => {
      expect(validateQQ('1234')).toBe(false)
    })

    it('位数过多应返回 false', () => {
      // 正则 /^[1-9]\d{4,11}$/ 最大 12 位（1 + 11）
      expect(validateQQ('1234567890123')).toBe(false)
    })

    it('包含非数字字符应返回 false', () => {
      expect(validateQQ('12a345')).toBe(false)
    })

    it('空字符串应返回 false', () => {
      expect(validateQQ('')).toBe(false)
    })
  })
})
