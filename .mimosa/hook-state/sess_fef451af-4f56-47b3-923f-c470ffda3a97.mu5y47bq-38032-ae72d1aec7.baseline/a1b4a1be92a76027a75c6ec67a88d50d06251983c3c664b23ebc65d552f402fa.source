import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@tarojs/taro', () => ({
  default: {},
}))

describe('HtmlBlock', () => {
  it('uses the shared sanitizer for html fallback content', async () => {
    const mod = await import('./HtmlBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { type: 'html' },
        props: {
          html: '<p>safe</p><script>document.cookie</script><div style="@import url(evil.css)">text</div>',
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
    expect(nodes).not.toContain('document.cookie')
    expect(nodes).not.toContain('@import')
  })
})
