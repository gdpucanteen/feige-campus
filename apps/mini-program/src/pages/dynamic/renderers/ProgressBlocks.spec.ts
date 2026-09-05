import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@tarojs/taro', () => ({ default: {} }))

describe('progress renderers', () => {
  it('shows zero percent when max is zero in a progress bar', async () => {
    const mod = await import('./ProgressBarBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { type: 'progress-bar' },
        props: { label: 'Progress', value: 10, max: 0 },
      },
    })

    expect(wrapper.text()).toContain('Progress: 0%')
  })

  it('shows zero percent when max is zero in a progress ring', async () => {
    const mod = await import('./ProgressRingBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { type: 'progress-ring' },
        props: { value: 10, max: 0 },
      },
    })

    expect(wrapper.text()).toContain('0%')
  })
})
