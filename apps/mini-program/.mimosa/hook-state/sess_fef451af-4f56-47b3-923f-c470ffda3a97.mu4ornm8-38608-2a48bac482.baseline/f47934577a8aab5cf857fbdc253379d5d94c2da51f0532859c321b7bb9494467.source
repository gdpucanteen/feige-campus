import { describe, expect, it } from 'vitest'
import { vi } from 'vitest'
vi.mock('./core', () => ({ request: vi.fn() }))
import { ACTIVITY_OPEN_STATE, isActivitySignupOpen } from './activity'

describe('activity state contract', () => {
  it('uses service state 0 as the only signup-open state', () => {
    expect(ACTIVITY_OPEN_STATE).toBe(0)
    expect(isActivitySignupOpen(0)).toBe(true)
    expect(isActivitySignupOpen(1)).toBe(false)
    expect(isActivitySignupOpen(2)).toBe(false)
    expect(isActivitySignupOpen(3)).toBe(false)
  })
})
