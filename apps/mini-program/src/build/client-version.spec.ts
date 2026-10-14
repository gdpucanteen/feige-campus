import { describe, expect, it } from 'vitest'
import { numericSegments, resolveClientVersion } from '../../config/client-version'

describe('resolveClientVersion（P3-2 版本闸门）', () => {
  it('未给构建号 → 用包版本（行为与改动前一致）', () => {
    expect(resolveClientVersion('2.0.0')).toBe('2.0.0')
    expect(resolveClientVersion('2.0.0', '')).toBe('2.0.0')
    expect(resolveClientVersion('2.0.0', '   ')).toBe('2.0.0')
    expect(resolveClientVersion('2.0.0', null)).toBe('2.0.0')
  })

  it('数字构建号 → 追加第四段（服务端按点分数字比较，可据此放行/拦截）', () => {
    expect(resolveClientVersion('2.0.0', '7')).toBe('2.0.0.7')
    expect(resolveClientVersion('2.0.1', '20261013')).toBe('2.0.1.20261013')
    expect(resolveClientVersion('2.0.0', ' 42 ')).toBe('2.0.0.42')
  })

  it('非纯数字的构建号一律不加：否则服务端 parseInt 失败 → 全站 426', () => {
    // git 短 SHA / 带点的版本号 / 语义后缀，都会让 V2GatewayGateFilter 判为"旧客户端"
    expect(resolveClientVersion('2.0.0', 'c299e67')).toBe('2.0.0')
    expect(resolveClientVersion('2.0.0', '1.2')).toBe('2.0.0')
    expect(resolveClientVersion('2.0.0', 'rc1')).toBe('2.0.0')
    expect(resolveClientVersion('2.0.0', '-3')).toBe('2.0.0')
  })

  it('拼出来的版本号一定能被服务端的点分数字比较器解析（不得出现 NaN）', () => {
    for (const build of ['', '7', '20261013', 'c299e67', '1.2', 'rc1', '-3', ' ']) {
      const version = resolveClientVersion('2.0.0', build)
      const segments = numericSegments(version)
      expect(segments.some((n) => Number.isNaN(n)), `${build} → ${version}`).toBe(false)
      expect(segments[0]).toBe(2)
    }
  })

  it('带构建号的版本 > 不带构建号的版本（闸门可被真正触发）', () => {
    const compare = (a: number[], b: number[]) => {
      for (let i = 0; i < Math.max(a.length, b.length); i += 1) {
        const l = i < a.length ? a[i] : 0
        const r = i < b.length ? b[i] : 0
        if (l !== r) return l < r ? -1 : 1
      }
      return 0
    }
    const plain = numericSegments(resolveClientVersion('2.0.0'))
    const built = numericSegments(resolveClientVersion('2.0.0', '7'))
    expect(compare(plain, plain)).toBe(0)
    expect(compare(plain, built)).toBe(-1) // 旧客户端 < 服务端下限 → 426
    expect(compare(built, built)).toBe(0)
  })
})
