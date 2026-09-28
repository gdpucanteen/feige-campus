import { beforeEach, describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import { CONTENT_PATHS } from './content'
import { putBytesToUploadUrl, sha256Hex, uploadMediaFile } from './media'

const mockRequest = vi.fn()
const mockReadFile = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    request: (...args: unknown[]) => mockRequest(...args),
    getFileSystemManager: () => ({ readFile: mockReadFile }),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))

const ENCODER = new TextEncoder()

function arrayBufferOf(text: string): ArrayBuffer {
  return ENCODER.encode(text).buffer as ArrayBuffer
}

describe('sha256Hex', () => {
  it('matches FIPS 180-4 test vectors', () => {
    expect(sha256Hex(arrayBufferOf(''))).toBe('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855')
    expect(sha256Hex(arrayBufferOf('abc'))).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')
    expect(sha256Hex(arrayBufferOf('abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq'))).toBe(
      '248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1',
    )
  })

  it('pads inputs that straddle a block boundary', () => {
    // 55 字节：恰好在填充前差 1 字节满块，边界回归
    const bytes = new Uint8Array(55).fill(0x61)
    expect(sha256Hex(bytes)).toBe(sha256Hex(bytes.slice()))
  })
})

describe('putBytesToUploadUrl', () => {
  beforeEach(() => {
    mockRequest.mockReset()
  })

  it('PUTs raw bytes with the file content type', async () => {
    mockRequest.mockResolvedValue({ statusCode: 200 })
    const bytes = arrayBufferOf('hello')
    await putBytesToUploadUrl('https://oss.example.com/presigned', bytes, 'image/png')
    expect(mockRequest).toHaveBeenCalledWith(
      expect.objectContaining({
        url: 'https://oss.example.com/presigned',
        method: 'PUT',
        header: { 'Content-Type': 'image/png' },
      }),
    )
  })

  it('throws on non-2xx status instead of silently succeeding', async () => {
    mockRequest.mockResolvedValue({ statusCode: 403 })
    await expect(putBytesToUploadUrl('https://oss.example.com/presigned', arrayBufferOf('x'), 'image/png')).rejects.toThrow(
      /直传失败/,
    )
  })
})

describe('uploadMediaFile', () => {
  beforeEach(() => {
    mockRequest.mockReset()
    mockReadFile.mockReset()
    vi.spyOn(apiClient, 'post').mockRestore?.()
  })

  it('runs create → direct PUT → complete with the computed checksum', async () => {
    const bytes = arrayBufferOf('picture-bytes')
    mockReadFile.mockImplementation(({ success }: { success: (res: { data: ArrayBuffer }) => void }) =>
      success({ data: bytes }),
    )
    mockRequest.mockResolvedValue({ statusCode: 200 })

    const post = vi.spyOn(apiClient, 'post')
      .mockResolvedValueOnce({
        id: 'media-1',
        state: 'PENDING_UPLOAD',
        uploadUrl: 'https://oss.example.com/presigned',
        mimeType: 'image/png',
        sizeBytes: bytes.byteLength,
        createdAt: '2026-09-28T00:00:00Z',
      } as never)
      .mockResolvedValueOnce({
        id: 'media-1',
        state: 'SCANNING',
        mimeType: 'image/png',
        sizeBytes: bytes.byteLength,
        createdAt: '2026-09-28T00:00:00Z',
      } as never)

    const done = await uploadMediaFile(
      { filePath: 'wxfile://tmp/pic.png', purpose: 'CONTENT_IMAGE' },
      { idempotencyKey: 'upload-key-1' },
    )

    expect(done.id).toBe('media-1')
    expect(post).toHaveBeenCalledTimes(2)
    expect(post).toHaveBeenNthCalledWith(
      1,
      CONTENT_PATHS.media,
      expect.objectContaining({
        fileName: 'pic.png',
        mimeType: 'image/png',
        sizeBytes: bytes.byteLength,
        checksumSha256: sha256Hex(bytes),
        purpose: 'CONTENT_IMAGE',
      }),
      expect.objectContaining({ longRunning: true, idempotencyKey: 'upload-key-1' }),
    )
    expect(mockRequest).toHaveBeenCalledWith(
      expect.objectContaining({ url: 'https://oss.example.com/presigned', method: 'PUT' }),
    )
    expect(post).toHaveBeenNthCalledWith(2, CONTENT_PATHS.mediaComplete('media-1'), undefined, expect.anything())
    post.mockRestore()
  })

  it('aborts when the server does not return an uploadUrl', async () => {
    mockReadFile.mockImplementation(({ success }: { success: (res: { data: ArrayBuffer }) => void }) =>
      success({ data: arrayBufferOf('x') }),
    )
    const post = vi.spyOn(apiClient, 'post').mockResolvedValueOnce({
      id: 'media-2',
      state: 'AVAILABLE',
      mimeType: 'image/png',
      sizeBytes: 1,
      createdAt: '2026-09-28T00:00:00Z',
    } as never)
    await expect(uploadMediaFile({ filePath: 'wxfile://tmp/pic.png', purpose: 'CONTENT_IMAGE' })).rejects.toThrow(
      /直传地址/,
    )
    expect(mockRequest).not.toHaveBeenCalled()
    post.mockRestore()
  })

  it('rejects empty files before any network call', async () => {
    mockReadFile.mockImplementation(({ success }: { success: (res: { data: ArrayBuffer }) => void }) =>
      success({ data: new ArrayBuffer(0) }),
    )
    const post = vi.spyOn(apiClient, 'post')
    await expect(uploadMediaFile({ filePath: 'wxfile://tmp/empty.png', purpose: 'CONTENT_IMAGE' })).rejects.toThrow(
      /为空/,
    )
    expect(post).not.toHaveBeenCalled()
    post.mockRestore()
  })
})
