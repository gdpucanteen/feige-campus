import { describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import { completeMediaUpload, CONTENT_PATHS } from './content'

vi.mock('@tarojs/taro', () => ({
  default: {
    request: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))

describe('media upload completion', () => {
  it('posts the completion command with the caller idempotency options', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({} as never)
    try {
      await completeMediaUpload('media-1', { idempotencyKey: 'media-complete-key' })
      expect(post).toHaveBeenCalledWith(CONTENT_PATHS.mediaComplete('media-1'), undefined, {
        longRunning: true,
        idempotencyKey: 'media-complete-key',
      })
    } finally {
      post.mockRestore()
    }
  })
})
