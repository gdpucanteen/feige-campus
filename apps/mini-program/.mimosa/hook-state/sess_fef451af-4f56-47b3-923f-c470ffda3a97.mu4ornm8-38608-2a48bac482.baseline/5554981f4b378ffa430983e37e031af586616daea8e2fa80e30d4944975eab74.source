export interface VerificationImageState {
  images: string[]
  idCardUrl: string
}

/** Keep identity verification to one authoritative image. */
export function applyVerificationImage(current: string[], uploaded: string): VerificationImageState {
  const value = uploaded.trim()
  if (!value) {
    return { images: current.slice(0, 1), idCardUrl: current[0] || '' }
  }
  return { images: [value], idCardUrl: value }
}
