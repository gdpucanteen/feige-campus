import { describe, it, expect } from 'vitest'
import { ossImage } from './ossImage'

describe('ossImage', () => {
  it('阿里云 OSS 地址追加默认压缩参数（w_300/q_80/webp）', () => {
    const url = 'https://bucket.oss-cn-hangzhou.aliyuncs.com/img/a.jpg'
    expect(ossImage(url)).toBe(
      url + '?x-oss-process=image/resize,w_300/quality,q_80/format,webp',
    )
  })

  it('自定义宽度与高度', () => {
    const url = 'https://bucket.oss-cn-hangzhou.aliyuncs.com/a.jpg'
    expect(ossImage(url, 750)).toContain('w_750')
    expect(ossImage(url, 96, 96)).toContain('resize,w_96,h_96')
  })

  it('已带 query 的 URL 用 & 追加，不覆盖签名参数', () => {
    const url = 'https://bucket.oss-cn-hangzhou.aliyuncs.com/a.jpg?Expires=123&Signature=abc'
    const out = ossImage(url)
    expect(out).toContain('?Expires=123&Signature=abc&x-oss-process=')
  })

  it('非 OSS 地址原样返回（本地临时文件/第三方 CDN）', () => {
    expect(ossImage('wxfile://tmp/img.jpg')).toBe('wxfile://tmp/img.jpg')
    expect(ossImage('https://cdn.example.com/a.jpg')).toBe('https://cdn.example.com/a.jpg')
    expect(ossImage('https://evil-aliyuncs.com.evil.com/a.jpg')).toBe(
      'https://evil-aliyuncs.com.evil.com/a.jpg',
    )
  })

  it('空值安全返回空串', () => {
    expect(ossImage('')).toBe('')
    expect(ossImage(undefined)).toBe('')
    expect(ossImage(null)).toBe('')
  })
})
