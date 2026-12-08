import { describe, expect, it } from 'vitest'
import { loadPack, STATIC_PACKS } from './packs'

describe('weapp language packs', () => {
  it('ships all four static locales and keeps the async loader fail-closed', async () => {
    expect(Object.keys(STATIC_PACKS).sort()).toEqual(['en-US', 'ja-JP', 'zh-CN', 'zh-TW'])
    await expect(loadPack('en-US')).resolves.toBeNull()
  })
})
