/**
 * Vitest 测试环境初始化
 * 确保 sessionStorage/localStorage 在 jsdom 环境下可用
 */

// 如果 jsdom 未正确提供 sessionStorage/localStorage，提供 polyfill
function createMemoryStorage(): Storage {
  const store: Record<string, string> = {}
  return {
    getItem: (key: string) => store[key] ?? null,
    setItem: (key: string, val: string) => { store[key] = val },
    removeItem: (key: string) => { delete store[key] },
    clear: () => { Object.keys(store).forEach(k => delete store[k]) },
    key: (index: number) => Object.keys(store)[index] ?? null,
    get length() { return Object.keys(store).length },
  } as Storage
}

Object.defineProperty(globalThis, 'sessionStorage', {
  configurable: true,
  writable: true,
  value: createMemoryStorage(),
})

Object.defineProperty(globalThis, 'localStorage', {
  configurable: true,
  writable: true,
  value: createMemoryStorage(),
})

// Polyfill ResizeObserver for jsdom (echarts / element-plus 组件在测试环境会探测它)
if (typeof globalThis.ResizeObserver === 'undefined') {
  globalThis.ResizeObserver = class ResizeObserver {
    observe(): void { void 0 }
    unobserve(): void { void 0 }
    disconnect(): void { void 0 }
  }
}
