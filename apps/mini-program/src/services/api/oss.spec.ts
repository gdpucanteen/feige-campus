/**
 * 小程序 OSS API 单元测试
 * 覆盖图片/视频上传、响应解析、错误处理
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock @tarojs/taro — 使用 vi.hoisted 确保 mock 变量在 vi.mock 提升时可用
const { uploadFileMock } = vi.hoisted(() => ({
  uploadFileMock: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  default: {
    uploadFile: uploadFileMock,
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
    request: vi.fn(),
  },
}))

// Mock ./auth-di（P3-12修复: oss.ts 改为从 auth-di 获取认证状态）
vi.mock('./auth-di', () => ({
  getAuthProvider: () => ({
    getAccessToken: () => 'test-token',
    getRefreshToken: () => 'test-refresh',
    getSchoolId: () => 1,
    setAccessToken: vi.fn(),
    setRefreshToken: vi.fn(),
    logout: vi.fn(),
  }),
  onCacheClear: (_cb: () => void) => () => { /* cleanup noop */ },
}))

import { ossApi } from './oss'
import { BASE_URL, ApiError } from './core'

describe('OSS API', () => {
  beforeEach(() => {
    uploadFileMock.mockReset()
  })

  describe('uploadImage', () => {
    it('应调用 Taro.uploadFile 并拼装正确的 URL（无 folder）', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: JSON.stringify({ code: 200, message: 'ok', data: 'https://oss.example.com/image.png', timestamp: 0 }),
        })
      })

      const result = await ossApi.uploadImage('/path/to/image.png')
      expect(uploadFileMock).toHaveBeenCalledTimes(1)
      const callArgs = uploadFileMock.mock.calls[0][0] as Record<string, unknown>
      expect(callArgs.url).toBe(`${BASE_URL}/v1/upload/image`)
      expect(callArgs.filePath).toBe('/path/to/image.png')
      expect(callArgs.name).toBe('file')
      expect((callArgs.header as Record<string, string>).Authorization).toBe('Bearer test-token')
      expect(result).toBe('https://oss.example.com/image.png')
    })

    it('应在有 folder 参数时拼装 query string', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: JSON.stringify({ code: 200, message: 'ok', data: 'url', timestamp: 0 }),
        })
      })

      await ossApi.uploadImage('/path/to/image.png', 'avatars')
      const callArgs = uploadFileMock.mock.calls[0][0] as Record<string, unknown>
      expect(callArgs.url).toBe(`${BASE_URL}/v1/upload/image?folder=avatars`)
    })

    it('应在 folder 参数含特殊字符时正确编码', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: JSON.stringify({ code: 200, message: 'ok', data: 'url', timestamp: 0 }),
        })
      })

      await ossApi.uploadImage('/path/to/image.png', 'a b&c')
      const callArgs = uploadFileMock.mock.calls[0][0] as Record<string, unknown>
      expect(callArgs.url).toBe(`${BASE_URL}/v1/upload/image?folder=a%20b%26c`)
    })

    it('应在 code 非 200 时 reject ApiError', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: JSON.stringify({ code: 403, message: '禁止上传', data: null, timestamp: 0 }),
        })
      })

      await expect(ossApi.uploadImage('/path/to/image.png')).rejects.toSatisfy((e: unknown) => {
        return e instanceof ApiError && e.code === 403
      })
    })

    it('应在服务器返回非 JSON 响应时 reject', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: '<html>Internal Server Error</html>',
        })
      })

      await expect(ossApi.uploadImage('/path/to/image.png')).rejects.toSatisfy((e: unknown) => {
        return e instanceof ApiError && e.code === 500
      })
    })

    it('应在 Taro.uploadFile fail 时 reject', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.fail as (err: Error) => void)(new Error('网络错误'))
      })

      await expect(ossApi.uploadImage('/path/to/image.png')).rejects.toThrow('网络错误')
    })
  })

  describe('uploadVideo', () => {
    it('应调用 Taro.uploadFile 并拼装正确的 video URL', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: JSON.stringify({ code: 200, message: 'ok', data: 'https://oss.example.com/video.mp4', timestamp: 0 }),
        })
      })

      const result = await ossApi.uploadVideo('/path/to/video.mp4')
      const callArgs = uploadFileMock.mock.calls[0][0] as Record<string, unknown>
      expect(callArgs.url).toBe(`${BASE_URL}/v1/upload/video`)
      expect(callArgs.filePath).toBe('/path/to/video.mp4')
      expect(callArgs.name).toBe('file')
      expect(result).toBe('https://oss.example.com/video.mp4')
    })

    it('应在有 folder 参数时拼装 video URL 的 query string', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: JSON.stringify({ code: 200, message: 'ok', data: 'url', timestamp: 0 }),
        })
      })

      await ossApi.uploadVideo('/path/to/video.mp4', 'videos')
      const callArgs = uploadFileMock.mock.calls[0][0] as Record<string, unknown>
      expect(callArgs.url).toBe(`${BASE_URL}/v1/upload/video?folder=videos`)
    })

    it('应在 video 上传 code 非 200 时 reject ApiError', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: JSON.stringify({ code: 413, message: '文件过大', data: null, timestamp: 0 }),
        })
      })

      await expect(ossApi.uploadVideo('/path/to/video.mp4')).rejects.toSatisfy((e: unknown) => {
        return e instanceof ApiError && e.code === 413
      })
    })

    it('应在 video 上传返回非 JSON 响应时 reject', async () => {
      uploadFileMock.mockImplementation((opts: Record<string, unknown>) => {
        ;(opts.success as (res: { data: string }) => void)({
          data: 'Gateway Timeout',
        })
      })

      await expect(ossApi.uploadVideo('/path/to/video.mp4')).rejects.toSatisfy((e: unknown) => {
        return e instanceof ApiError && e.code === 500
      })
    })
  })
})
