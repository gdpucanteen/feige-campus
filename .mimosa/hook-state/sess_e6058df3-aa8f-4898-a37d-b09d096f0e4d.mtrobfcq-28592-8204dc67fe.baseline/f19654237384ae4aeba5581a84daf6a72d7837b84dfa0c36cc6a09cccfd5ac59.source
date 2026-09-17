import { describe, expect, it } from 'vitest'
import { existsSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

describe('clock-in calendar renderer contract', () => {
  it('keeps the renderer module available to the dynamic renderer map', () => {
    expect(existsSync(resolve(dirname(fileURLToPath(import.meta.url)), 'ClockInCalendarBlock.vue'))).toBe(true)
  })
})
