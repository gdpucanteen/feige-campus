export interface CountdownTarget {
  id: string
  endTime: string | number
}

export interface CountdownViewModel {
  days: string
  hours: string
  minutes: string
  seconds: string
  text: string
}

export const getCountdownText = (value: CountdownViewModel | undefined): string =>
  value?.text || '00:00:00'

export interface CountdownTicker {
  start: () => void
  stop: () => void
  refresh: () => void
}

const pad = (value: number) => String(value).padStart(2, '0')

export const formatCountdown = (
  endTime: string | number,
  now: number,
  endedText = '已结束',
): CountdownViewModel => {
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）；number 直通
  const end = typeof endTime === 'number' ? endTime : new Date(endTime.replace(' ', 'T')).getTime()
  const diff = end - now
  if (!Number.isFinite(end) || diff <= 0) {
    return { days: '00', hours: '00', minutes: '00', seconds: '00', text: endedText }
  }

  const days = Math.floor(diff / 86400000)
  const hours = Math.floor((diff % 86400000) / 3600000)
  const minutes = Math.floor((diff % 3600000) / 60000)
  const seconds = Math.floor((diff % 60000) / 1000)
  return {
    days: pad(days),
    hours: pad(hours),
    minutes: pad(minutes),
    seconds: pad(seconds),
    text: `${days > 0 ? `${days}天 ` : ''}${pad(hours)}:${pad(minutes)}:${pad(seconds)}`,
  }
}

export function createCountdownTicker(
  getTargets: () => readonly CountdownTarget[],
  onUpdate: (id: string, value: CountdownViewModel) => void,
  now: () => number = () => Date.now(),
  endedText = '已结束',
): CountdownTicker {
  let timer: ReturnType<typeof setInterval> | null = null

  const refresh = () => {
    const current = now()
    for (const target of getTargets()) {
      onUpdate(target.id, formatCountdown(target.endTime, current, endedText))
    }
  }

  const start = () => {
    if (timer !== null) return
    refresh()
    if (getTargets().length === 0) return
    timer = setInterval(refresh, 1000)
  }

  const stop = () => {
    if (timer === null) return
    clearInterval(timer)
    timer = null
  }

  return { start, stop, refresh }
}
