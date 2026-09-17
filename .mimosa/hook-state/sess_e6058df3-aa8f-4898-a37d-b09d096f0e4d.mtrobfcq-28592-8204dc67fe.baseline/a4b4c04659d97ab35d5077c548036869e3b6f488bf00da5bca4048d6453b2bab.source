import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@tarojs/taro', () => ({
  default: {},
}))

describe('RichTextBlock', () => {
  it('sanitizes rich text before passing it to the platform renderer', async () => {
    const mod = await import('./RichTextBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { type: 'rich-text' },
        props: {
          content: '<p>safe</p><img src="x" onerror="alert(1)"><script>alert(2)</script>',
        },
      },
      global: {
        stubs: {
          'rich-text': {
            props: { nodes: { type: String, default: '' } },
            template: '<div data-testid="rich-text" :data-nodes="nodes" />',
          },
        },
      },
    })

    const nodes = wrapper.find('[data-testid="rich-text"]').attributes('data-nodes') || ''
    expect(nodes).toContain('<p>safe</p>')
    expect(nodes).not.toContain('onerror')
    expect(nodes).not.toContain('<script')
  })
})
