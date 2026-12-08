import { V2_BASE_URL } from '../services/api/client'

// WeChat rich-text resolves image sources outside the H5 origin.
export function agreementImageSources(html: string): string {
  const origin = V2_BASE_URL.replace(/\/$/, '')
  return html.replace(/(<img\b[^>]*?\ssrc=")(\/api\/v2\/agreements\/images\/[0-9a-f-]{36}\/preview)(")/g,
    (_, before: string, path: string, after: string) => `${before}${origin}${path}${after}`)
}
