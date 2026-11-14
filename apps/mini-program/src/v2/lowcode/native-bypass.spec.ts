import { describe, expect, it } from 'vitest'
import { isNativeBypass, NATIVE_BYPASS_PARAM, NATIVE_BYPASS_VALUE } from './native-bypass'

describe('整页低代码回原生写旁路', () => {
  it('只认 __lc=native，缺省/其他值不旁路', () => {
    expect(isNativeBypass({ [NATIVE_BYPASS_PARAM]: NATIVE_BYPASS_VALUE })).toBe(true)
    expect(isNativeBypass({})).toBe(false)
    expect(isNativeBypass(undefined)).toBe(false)
    expect(isNativeBypass({ [NATIVE_BYPASS_PARAM]: '1' })).toBe(false)
  })
})
