import { describe, expect, expectTypeOf, it, vi } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue({ id: 'folder-1', name: '学习资料', count: 0 })

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { collectFolderApi, type CollectFolderRow } from './collectFolder'

describe('collectFolderApi', () => {
  it('create returns a typed folder row and sends the folder name', async () => {
    const created = await collectFolderApi.create('学习资料')

    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/collect-folder/create',
      method: 'POST',
      params: { name: '学习资料' },
    })
    expect(created).toEqual({ id: 'folder-1', name: '学习资料', count: 0 })
    expectTypeOf(created).toEqualTypeOf<CollectFolderRow>()
  })
})
