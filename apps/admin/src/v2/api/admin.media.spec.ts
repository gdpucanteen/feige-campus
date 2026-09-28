import { describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import { ADMIN_PATHS, completeMediaUpload } from './admin'

describe('media upload completion', () => {
  it('posts the completion command with the caller idempotency options', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({} as never)
    try {
      await completeMediaUpload('media-1', { idempotencyKey: 'media-complete-key' })
      expect(post).toHaveBeenCalledWith(ADMIN_PATHS.mediaComplete('media-1'), undefined, {
        idempotencyKey: 'media-complete-key',
      })
    } finally {
      post.mockRestore()
    }
  })
})
