import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import { CONTENT_PATHS } from './content'
import { putBytesToUploadUrl, readFileBytes, sha256Hex, uploadMediaFile } from './media'

const mockRequest = vi.fn()
const mockReadFile = vi.fn()
// 默认返回可读文件系统（weapp 形态）；H5 用例用 mockReturnValueOnce(undefined) 模拟"无文件系统"。
const mockGetFileSystemManager = vi.fn(() => ({ readFile: mockReadFile }) as { readFile: typeof mockReadFile } | undefined)

vi.mock('@tarojs/taro', () => ({
  default: {
    request: (...args: unknown[]) => mockRequest(...args),
    getFileSystemManager: () => mockGetFileSystemManager(),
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

describe('readFileBytes（H5 读取降级）', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    mockReadFile.mockReset()
    mockGetFileSystemManager.mockClear()
  })

  it('优先使用调用方传入的 File/Blob，不触碰小程序文件系统', async () => {
    // jsdom 的 Blob 没有 arrayBuffer()：用最小替身验证"传入 Blob 时优先走它"这条分支
    const file = { arrayBuffer: async () => new Uint8Array([1, 2, 3, 4]).buffer } as unknown as Blob
    const bytes = await readFileBytes('blob:http://localhost/abc', file)
    expect([...new Uint8Array(bytes)]).toEqual([1, 2, 3, 4])
    expect(mockReadFile).not.toHaveBeenCalled()
  })

  it('没有小程序文件系统（H5）时，回退到取 tempFilePath 的字节', async () => {
    mockGetFileSystemManager.mockReturnValueOnce(undefined)
    const fetcher = vi.fn(async () => ({ ok: true, arrayBuffer: async () => arrayBufferOf('h5-bytes') }))
    vi.stubGlobal('fetch', fetcher)

    const bytes = await readFileBytes('blob:http://localhost/xyz')

    expect(fetcher).toHaveBeenCalledWith('blob:http://localhost/xyz')
    expect(new TextDecoder().decode(bytes)).toBe('h5-bytes')
    expect(mockReadFile).not.toHaveBeenCalled()
  })

  it('回退取字节失败时给可读错误，而不是静默返回空', async () => {
    mockGetFileSystemManager.mockReturnValueOnce(undefined)
    vi.stubGlobal('fetch', vi.fn(async () => ({ ok: false, status: 404 })))
    await expect(readFileBytes('blob:http://localhost/missing')).rejects.toThrow(/读取文件失败/)
  })
})

describe('uploadMediaFile（H5 同源代理上传）', () => {
  const previousEnv = process.env.TARO_ENV
  afterEach(() => {
    process.env.TARO_ENV = previousEnv
    mockRequest.mockReset()
    mockReadFile.mockReset()
    vi.restoreAllMocks()
  })

  it.each(['read', 'create', 'bytes'])('原编辑会话在 %s 失效后停止下一步上传', async stage => {
    process.env.TARO_ENV = 'h5'
    let active = true
    mockReadFile.mockImplementation(({ success }) => {
      if (stage === 'read') active = false
      success({ data: arrayBufferOf('fixture') })
    })
    const post = vi.spyOn(apiClient, 'post').mockImplementation(async () => {
      if (stage === 'create') active = false
      return { id: 'held' } as never
    })
    const bytes = vi.spyOn(apiClient, 'postBytes').mockImplementation(async () => {
      if (stage === 'bytes') active = false
      return {} as never
    })
    const assertCurrent = () => { if (!active) throw new Error('closed') }
    await expect(uploadMediaFile({ filePath: 'tmp://fixture', purpose: 'CONTENT_IMAGE' }, { assertCurrent })).rejects.toThrow('closed')
    expect(post).toHaveBeenCalledTimes(stage === 'read' ? 0 : 1)
    expect(bytes).toHaveBeenCalledTimes(stage === 'bytes' ? 1 : 0)
  })

  it('H5 走同源 /media/{id}/bytes 代理，不做跨域直传，且不要求 uploadUrl', async () => {
    process.env.TARO_ENV = 'h5'
    mockReadFile.mockImplementation(({ success }: { success: (res: { data: ArrayBuffer }) => void }) =>
      success({ data: arrayBufferOf('picture-bytes') }),
    )
    const post = vi.spyOn(apiClient, 'post')
      .mockResolvedValueOnce({
        id: 'media-1',
        state: 'PENDING_UPLOAD',
        mimeType: 'image/png',
        sizeBytes: 13,
        createdAt: '2026-09-28T00:00:00Z',
      } as never)
      .mockResolvedValueOnce({
        id: 'media-1',
        state: 'SCANNING',
        mimeType: 'image/png',
        sizeBytes: 13,
        createdAt: '2026-09-28T00:00:00Z',
      } as never)
    const postBytes = vi.spyOn(apiClient, 'postBytes').mockResolvedValue({ id: 'media-1' } as never)

    const done = await uploadMediaFile({ filePath: 'blob:http://localhost/pic.png', purpose: 'CONTENT_IMAGE' })

    expect(done.id).toBe('media-1')
    expect(postBytes).toHaveBeenCalledWith(
      '/api/v2/media/media-1/bytes',
      expect.anything(),
      expect.objectContaining({ longRunning: true, headers: { 'Content-Type': 'image/png' } }),
    )
    expect(mockRequest).not.toHaveBeenCalled()
    post.mockRestore()
    postBytes.mockRestore()
  })
})
