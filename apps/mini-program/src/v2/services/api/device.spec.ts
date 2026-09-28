/**
 * device.ts 等价性守卫：Number 版 `fnv1aHex` 必须与 BigInt 参考实现逐字节一致。
 * 指纹变化 = 服务端 sameDevice 判定失败 = 撤销全部存量会话，所以这里不许"差不多"。
 * （spec 跑在 Node 上可用 BigInt 作参考实现；产物里则不再出现 BigInt 字面量。）
 */
import { describe, expect, it, vi } from 'vitest'
import { fnv1aHex } from './device'

vi.mock('@tarojs/taro', () => ({
  default: { getStorageSync: vi.fn(), setStorageSync: vi.fn() },
}))

function referenceFnv1a64(input: string): string {
  let h = 0xcbf29ce484222325n
  for (let i = 0; i < input.length; i += 1) {
    h ^= BigInt(input.charCodeAt(i))
    h = (h * 0x100000001b3n) & 0xffffffffffffffffn
  }
  let g = 0x9e3779b97f4a7c15n
  for (let i = input.length - 1; i >= 0; i -= 1) {
    g ^= BigInt(input.charCodeAt(i) + 0x2f)
    g = (g * 0x100000001b3n) & 0xffffffffffffffffn
  }
  return h.toString(16).padStart(16, '0') + g.toString(16).padStart(16, '0')
}

describe('fnv1aHex 与 BigInt 参考实现逐字节一致', () => {
  const samples = [
    '',
    'a',
    'foobar',
    '|',
    'Apple|iPhone15,3|ios|iOS 17.4.1|430|932',
    'Xiaomi|2210132C|android|Android 13|393|873',
    '中文机型|混入非 ASCII|±§',
    '0'.repeat(500),
  ]

  for (const sample of samples) {
    it(`等价：${sample === '' ? '<空串>' : sample.slice(0, 40)}`, () => {
      expect(fnv1aHex(sample)).toBe(referenceFnv1a64(sample))
    })
  }

  it('FNV-1a 已知向量（空串 = 偏移基本身）', () => {
    expect(fnv1aHex('')).toBe('cbf29ce4842223259e3779b97f4a7c15')
  })

  it('输出恒为 32 位十六进制', () => {
    expect(fnv1aHex('anything')).toMatch(/^[0-9a-f]{32}$/)
  })
})
