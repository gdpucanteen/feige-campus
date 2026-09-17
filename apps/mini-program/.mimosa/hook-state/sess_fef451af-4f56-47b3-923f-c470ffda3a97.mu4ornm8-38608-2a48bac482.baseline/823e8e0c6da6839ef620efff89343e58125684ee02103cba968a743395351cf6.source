import { describe, expect, it } from 'vitest'
import {
  conditionLabel,
  detectProhibitedWords,
  firstOrderImg,
  formatPrice,
  formatRelativeTime,
  parseOrderImgs,
} from './shared'

describe('parseOrderImgs (P0-1 多图裂图修复)', () => {
  it('解析 JSON 数组串为图片数组', () => {
    expect(parseOrderImgs(JSON.stringify(['http://a/1.jpg', 'http://a/2.jpg']))).toEqual([
      'http://a/1.jpg',
      'http://a/2.jpg',
    ])
  })

  it('单 URL 返回单元素数组', () => {
    expect(parseOrderImgs('http://a/1.jpg')).toEqual(['http://a/1.jpg'])
  })

  it('空值/空白/非字符串返回空数组', () => {
    expect(parseOrderImgs(undefined)).toEqual([])
    expect(parseOrderImgs(null)).toEqual([])
    expect(parseOrderImgs('')).toEqual([])
    expect(parseOrderImgs('   ')).toEqual([])
  })

  it('过滤数组中的非字符串与空串', () => {
    expect(parseOrderImgs('["http://a/1.jpg","", 123, null]')).toEqual(['http://a/1.jpg'])
  })

  it('非法 JSON 数组串按单元素兜底不抛错', () => {
    expect(parseOrderImgs('[http://a/1.jpg')).toEqual(['[http://a/1.jpg'])
  })

  it('JSON 字符串标量解析为单元素', () => {
    expect(parseOrderImgs('"http://a/1.jpg"')).toEqual(['http://a/1.jpg'])
  })

  it('firstOrderImg 取首图，空值返回空串', () => {
    expect(firstOrderImg(JSON.stringify(['http://a/1.jpg', 'http://a/2.jpg']))).toBe('http://a/1.jpg')
    expect(firstOrderImg('http://a/1.jpg')).toBe('http://a/1.jpg')
    expect(firstOrderImg('')).toBe('')
  })
})

describe('formatPrice', () => {
  it('数字与字符串均格式化为两位小数', () => {
    expect(formatPrice(12.5)).toBe('12.50')
    expect(formatPrice('8')).toBe('8.00')
    expect(formatPrice(0)).toBe('0.00')
  })

  it('非法输入返回 0.00', () => {
    expect(formatPrice(undefined)).toBe('0.00')
    expect(formatPrice(null)).toBe('0.00')
    expect(formatPrice('abc')).toBe('0.00')
  })
})

describe('formatRelativeTime', () => {
  const now = new Date('2026-09-09T12:00:00').getTime()

  it('相对时间分档', () => {
    expect(formatRelativeTime('2026-09-09 11:59:40', undefined, now)).toBe('刚刚')
    expect(formatRelativeTime('2026-09-09 11:30:00', undefined, now)).toBe('30分钟前')
    expect(formatRelativeTime('2026-09-09 09:00:00', undefined, now)).toBe('3小时前')
    expect(formatRelativeTime('2026-09-07 12:00:00', undefined, now)).toBe('2天前')
  })

  it('超过 7 天回退为日期', () => {
    expect(formatRelativeTime('2026-08-20 12:00:00', undefined, now)).toBe('2026-08-20')
  })

  it('空值与非法时间返回空串', () => {
    expect(formatRelativeTime(undefined, undefined, now)).toBe('')
    expect(formatRelativeTime('not-a-time', undefined, now)).toBe('')
    expect(formatRelativeTime('2026-09-09 13:00:00', undefined, now)).toBe('')
  })

  it('translate 参与单元词翻译', () => {
    const t = (s: string) => `<${s}>`
    expect(formatRelativeTime('2026-09-09 11:30:00', t, now)).toBe('30<分钟前>')
  })
})

describe('conditionLabel', () => {
  it('0-3 档位文案对齐', () => {
    expect(conditionLabel(0)).toBe('全新')
    expect(conditionLabel(2)).toBe('轻微使用')
  })

  it('未知档位/空值返回空串', () => {
    expect(conditionLabel(9)).toBe('')
    expect(conditionLabel(undefined)).toBe('')
  })
})

describe('detectProhibitedWords (P0-5 发布预检)', () => {
  it('命中违禁词返回词项', () => {
    expect(detectProhibitedWords('九成新电动车电池', '')).toBe('电动车电池')
    expect(detectProhibitedWords('代考服务', '')).toBe('代考')
  })

  it('正常商品返回 null', () => {
    expect(detectProhibitedWords('九成新iPhone', '电池健康 90%')).toBeNull()
    expect(detectProhibitedWords('', '')).toBeNull()
  })
})
