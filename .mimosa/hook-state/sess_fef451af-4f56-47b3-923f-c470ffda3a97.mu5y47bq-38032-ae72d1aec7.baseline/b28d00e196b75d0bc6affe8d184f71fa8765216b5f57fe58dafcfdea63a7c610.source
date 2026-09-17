import { describe, expect, it } from 'vitest'
import { applyVerificationImage } from './verify-upload.utils'

describe('applyVerificationImage', () => {
  it('replaces the previous image and keeps the latest upload as the submitted value', () => {
    expect(applyVerificationImage(['old-url'], 'new-url')).toEqual({
      images: ['new-url'],
      idCardUrl: 'new-url',
    })
  })

  it('ignores an empty upload result', () => {
    expect(applyVerificationImage(['old-url'], '')).toEqual({
      images: ['old-url'],
      idCardUrl: 'old-url',
    })
  })
})
