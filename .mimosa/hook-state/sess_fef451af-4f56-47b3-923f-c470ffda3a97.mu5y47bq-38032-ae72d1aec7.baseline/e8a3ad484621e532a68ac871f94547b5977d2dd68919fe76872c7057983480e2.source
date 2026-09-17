/**
 * @feige/page-renderer-schema 单元测试
 * 验证单位转换、默认值、样式计算的正确性
 */
import { describe, it, expect } from 'vitest'
import {
  ADMIN_SCALE,
  MINI_SCALE,
  toAdminPx,
  toMiniRpx,
  adminNum,
  miniNum,
  verifyConsistency,
  toUnit,
  toNum,
  BLOCK_DEFAULTS,
  getBlockDefaults,
  getProp,
} from './index'

describe('page-renderer-schema', () => {
  describe('常量', () => {
    it('ADMIN_SCALE 应为 1', () => {
      expect(ADMIN_SCALE).toBe(1)
    })

    it('MINI_SCALE 应为 2', () => {
      expect(MINI_SCALE).toBe(2)
    })
  })

  describe('单位转换 — toAdminPx', () => {
    it('应将设计单位转为 px 字符串', () => {
      expect(toAdminPx(120)).toBe('120px')
    })

    it('零值应正确转换', () => {
      expect(toAdminPx(0)).toBe('0px')
    })

    it('小数应保留计算结果', () => {
      expect(toAdminPx(12.5)).toBe('12.5px')
    })
  })

  describe('单位转换 — toMiniRpx', () => {
    it('应将设计单位转为 rpx 字符串（×2）', () => {
      expect(toMiniRpx(120)).toBe('240rpx')
    })

    it('零值应正确转换', () => {
      expect(toMiniRpx(0)).toBe('0rpx')
    })
  })

  describe('数值获取 — adminNum / miniNum', () => {
    it('adminNum 应返回数值（×1）', () => {
      expect(adminNum(100)).toBe(100)
    })

    it('miniNum 应返回数值（×2）', () => {
      expect(miniNum(100)).toBe(200)
    })
  })

  describe('一致性验证 — verifyConsistency', () => {
    it('正确的关系（mini = admin × 2）应返回 true', () => {
      expect(verifyConsistency(100, 200)).toBe(true)
    })

    it('错误的关系应返回 false', () => {
      expect(verifyConsistency(100, 150)).toBe(false)
    })

    it('零值应一致', () => {
      expect(verifyConsistency(0, 0)).toBe(true)
    })
  })

  describe('平台路由 — toUnit / toNum', () => {
    it('toUnit admin 应返回 px', () => {
      expect(toUnit(100, 'admin')).toBe('100px')
    })

    it('toUnit mini 应返回 rpx', () => {
      expect(toUnit(100, 'mini')).toBe('200rpx')
    })

    it('toNum admin 应返回数值', () => {
      expect(toNum(100, 'admin')).toBe(100)
    })

    it('toNum mini 应返回数值', () => {
      expect(toNum(100, 'mini')).toBe(200)
    })
  })

  describe('默认值 — BLOCK_DEFAULTS', () => {
    it('text 组件应有 fontSize 默认值', () => {
      expect(BLOCK_DEFAULTS['text'].fontSize).toBe(14)
    })

    it('image 组件应有 height 默认值', () => {
      expect(BLOCK_DEFAULTS['image'].height).toBe(120)
    })

    it('carousel 组件应有 interval 默认值', () => {
      expect(BLOCK_DEFAULTS['carousel'].interval).toBe(3000)
    })

    it('card 组件应有 borderRadius 默认值', () => {
      expect(BLOCK_DEFAULTS['card'].borderRadius).toBe(12)
    })

    it('seven-day-entry includes an operator-configurable batch number', () => {
      expect(BLOCK_DEFAULTS['seven-day-entry'].batchNum).toBe('')
    })
  })

  describe('getBlockDefaults', () => {
    it('应返回指定类型的默认值', () => {
      const defaults = getBlockDefaults('button')
      expect(defaults.fontSize).toBe(14)
      expect(defaults.round).toBe(false)
    })

    it('未知类型应返回空对象', () => {
      const defaults = getBlockDefaults('non-existent' as never)
      expect(Object.keys(defaults)).toHaveLength(0)
    })
  })

  describe('getProp', () => {
    it('props 中有值时应返回 props 中的值', () => {
      const result = getProp<number>({ fontSize: 20 }, 'fontSize', 'text')
      expect(result).toBe(20)
    })

    it('props 中值为 undefined 时应返回默认值', () => {
      const result = getProp<number>({ fontSize: undefined }, 'fontSize', 'text')
      expect(result).toBe(14)
    })

    it('props 中值为 null 时应返回默认值', () => {
      const result = getProp<number>({ fontSize: null }, 'fontSize', 'text')
      expect(result).toBe(14)
    })

    it('props 中值为空字符串时应返回默认值', () => {
      const result = getProp<string>({ color: '' }, 'color', 'text')
      expect(result).toBe('#333')
    })
  })
})
