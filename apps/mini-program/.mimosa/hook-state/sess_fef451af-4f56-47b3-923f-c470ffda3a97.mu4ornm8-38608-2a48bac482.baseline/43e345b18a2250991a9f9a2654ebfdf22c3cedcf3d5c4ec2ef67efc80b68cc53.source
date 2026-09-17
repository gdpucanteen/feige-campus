import { describe, expect, it } from 'vitest'
import { isCurrentRequest } from './request-generation.utils'

describe('isCurrentRequest', () => {
  it('accepts the active request generation', () => {
    expect(isCurrentRequest(3, 3)).toBe(true)
  })

  it('rejects a stale request generation', () => {
    expect(isCurrentRequest(2, 3)).toBe(false)
  })
})
