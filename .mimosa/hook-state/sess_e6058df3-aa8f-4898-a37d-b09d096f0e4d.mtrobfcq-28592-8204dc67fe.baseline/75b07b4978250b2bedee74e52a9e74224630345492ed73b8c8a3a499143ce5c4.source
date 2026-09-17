/**
 * token-map 单元测试
 * 覆盖颜色/圆角/字号/间距/渐变 token 映射正确性
 */
import { describe, it, expect } from 'vitest'
import {
  ACCENT_COLOR_TOKEN_MAP,
  BG_COLOR_TOKEN_MAP,
  TEXT_COLOR_TOKEN_MAP,
  BORDER_COLOR_TOKEN_MAP,
  COLOR_TOKEN_MAP,
  RADIUS_TOKEN_MAP,
  FONT_SIZE_TOKEN_MAP,
  SPACE_TOKEN_MAP,
  FULL_TOKEN_MAP,
  GRADIENT_TOKEN_MAP,
} from './token-map'

describe('token-map', () => {
  describe('ACCENT_COLOR_TOKEN_MAP', () => {
    it('主色 #4f46e5 应映射为 var(--accent)', () => {
      expect(ACCENT_COLOR_TOKEN_MAP['#4f46e5']).toBe('var(--accent)')
    })

    it('大写 #4F46E5 也应映射', () => {
      expect(ACCENT_COLOR_TOKEN_MAP['#4F46E5']).toBe('var(--accent)')
    })

    it('辅助色 #7c3aed 应映射为 var(--secondary)', () => {
      expect(ACCENT_COLOR_TOKEN_MAP['#7c3aed']).toBe('var(--secondary)')
    })

    it('成功色 #10b981 应映射为 var(--success)', () => {
      expect(ACCENT_COLOR_TOKEN_MAP['#10b981']).toBe('var(--success)')
    })

    it('危险色 #ef4444 应映射为 var(--danger)', () => {
      expect(ACCENT_COLOR_TOKEN_MAP['#ef4444']).toBe('var(--danger)')
    })
  })

  describe('BG_COLOR_TOKEN_MAP', () => {
    it('#ffffff 应映射为 var(--bg-card)', () => {
      expect(BG_COLOR_TOKEN_MAP['#ffffff']).toBe('var(--bg-card)')
    })

    it('#fff 应映射为 var(--bg-card)', () => {
      expect(BG_COLOR_TOKEN_MAP['#fff']).toBe('var(--bg-card)')
    })

    it('#f5f5f5 应映射为 var(--bg-primary)', () => {
      expect(BG_COLOR_TOKEN_MAP['#f5f5f5']).toBe('var(--bg-primary)')
    })
  })

  describe('TEXT_COLOR_TOKEN_MAP', () => {
    it('#fff 应映射为 var(--text-inverse)', () => {
      expect(TEXT_COLOR_TOKEN_MAP['#fff']).toBe('var(--text-inverse)')
    })

    it('#333 应映射为 var(--text-primary)', () => {
      expect(TEXT_COLOR_TOKEN_MAP['#333']).toBe('var(--text-primary)')
    })

    it('#999 应映射为 var(--text-tertiary)', () => {
      expect(TEXT_COLOR_TOKEN_MAP['#999']).toBe('var(--text-tertiary)')
    })
  })

  describe('BORDER_COLOR_TOKEN_MAP', () => {
    it('#e5e5e5 应映射为 var(--border-color)', () => {
      expect(BORDER_COLOR_TOKEN_MAP['#e5e5e5']).toBe('var(--border-color)')
    })
  })

  describe('RADIUS_TOKEN_MAP', () => {
    it('16rpx 应映射为 var(--radius-lg)', () => {
      expect(RADIUS_TOKEN_MAP['16rpx']).toBe('var(--radius-lg)')
    })

    it('50% 应映射为 var(--radius-full)', () => {
      expect(RADIUS_TOKEN_MAP['50%']).toBe('var(--radius-full)')
    })
  })

  describe('FONT_SIZE_TOKEN_MAP', () => {
    it('24rpx 应映射为 var(--font-sm)', () => {
      expect(FONT_SIZE_TOKEN_MAP['24rpx']).toBe('var(--font-sm)')
    })

    it('32rpx 应映射为 var(--font-lg)', () => {
      expect(FONT_SIZE_TOKEN_MAP['32rpx']).toBe('var(--font-lg)')
    })
  })

  describe('SPACE_TOKEN_MAP', () => {
    it('16rpx 应映射为 var(--space-sm)', () => {
      expect(SPACE_TOKEN_MAP['16rpx']).toBe('var(--space-sm)')
    })

    it('32rpx 应映射为 var(--space-lg)', () => {
      expect(SPACE_TOKEN_MAP['32rpx']).toBe('var(--space-lg)')
    })
  })

  describe('GRADIENT_TOKEN_MAP', () => {
    it('主渐变应映射为 token 版本', () => {
      expect(GRADIENT_TOKEN_MAP['linear-gradient(135deg, #4f46e5, #7c3aed)'])
        .toBe('linear-gradient(135deg, var(--accent), var(--secondary))')
    })
  })

  describe('FULL_TOKEN_MAP', () => {
    it('应包含颜色、圆角、字号、间距映射', () => {
      expect(FULL_TOKEN_MAP['#4f46e5']).toBeTruthy()
      expect(FULL_TOKEN_MAP['16rpx']).toBeTruthy()
      expect(FULL_TOKEN_MAP['24rpx']).toBeTruthy()
    })
  })

  describe('COLOR_TOKEN_MAP (向后兼容)', () => {
    it('应包含 ACCENT_COLOR_TOKEN_MAP 的映射', () => {
      expect(COLOR_TOKEN_MAP['#4f46e5']).toBe('var(--accent)')
    })
  })
})
