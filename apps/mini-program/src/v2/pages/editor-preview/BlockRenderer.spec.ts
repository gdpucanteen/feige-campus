import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'

vi.mock('@tarojs/components', () => ({
  Button: 'button',
  Image: 'img',
  RichText: 'div',
  Text: 'span',
  View: 'div',
}))
import BlockRenderer from './BlockRenderer.vue'
import type { BlockData } from '@feige/page-renderer-schema'

// 测试刻意传入任意 type（含 'unknown' 兜底分支），因此这里对字面量做断言式收窄
function block(type: string, props: Record<string, unknown> = {}): BlockData {
  return { id: `${type}-1`, type, props } as BlockData
}

describe('BlockRenderer', () => {
  it('applies the shared mini wrapper style to every block', () => {
    const wrapper = mount(BlockRenderer, {
      props: { block: block('text', { content: 'Hello', marginTop: 12, paddingTop: 8, bgColor: '#fff' }) },
    })

    expect((wrapper.vm as any).wrapperStyle).toMatchObject({ marginTop: '24rpx', paddingTop: '16rpx' })
    expect(wrapper.find('.preview-block').attributes('style')).toContain('background: rgb(255, 255, 255)')
  })

  it('renders unknown blocks as a controlled placeholder', () => {
    const wrapper = mount(BlockRenderer, { props: { block: block('unknown') } })

    expect(wrapper.text()).toContain('暂不支持的组件')
  })

  it('renders rich text without executing or exposing unsafe markup', () => {
    const wrapper = mount(BlockRenderer, {
      props: {
        block: block('rich-text', {
          html: '<p>安全内容</p><script>window.__bad = true</script><img src="x" onerror="window.__bad = true">',
        }),
      },
    })

    expect(wrapper.text()).toContain('安全内容')
    expect(wrapper.html()).not.toContain('script')
    expect(wrapper.html()).not.toContain('onerror')
    expect((globalThis as { __bad?: boolean }).__bad).not.toBe(true)
  })

  it('白名单净化：已知绕过样本全部被拦（嵌套重组/无空格事件/实体编码协议/白名单外标签）', () => {
    const cases: Array<{ name: string; html: string; keep?: string }> = [
      // 嵌套剥离重组：<scr<script>ipt> 去掉内层后重组出 <script>
      { name: '嵌套重组 script', html: '<p>ok</p><scr<script>ipt>alert(1)</script>' },
      // 无空格事件属性：旧正则 \s+on... 不命中
      { name: '无空格 onerror', html: '<img src=x onerror=alert(1)>', keep: '<img src="x">' },
      // 实体编码协议：jav&#x09;ascript: 解码前看不出来
      { name: '实体编码 javascript:', html: '<a href="jav&#x09;ascript:alert(1)">点我</a>', keep: '点我' },
      // 白名单外标签（iframe/meta/base）整体剥掉
      { name: 'iframe 注入', html: '<iframe srcdoc="<script>alert(1)</script>"></iframe><p>正文</p>', keep: '正文' },
      { name: 'meta 刷新', html: '<meta http-equiv="refresh" content="0;url=javascript:alert(1)"><p>正文</p>', keep: '正文' },
      { name: 'base 劫持', html: '<base href="https://evil.example/"><p>正文</p>', keep: '正文' },
      // data: 伪协议（data:text/html 可执行）
      { name: 'data: 协议', html: '<a href="data:text/html,<script>alert(1)</script>">x</a>' },
    ]
    for (const item of cases) {
      const wrapper = mount(BlockRenderer, { props: { block: block('rich-text', { html: item.html }) } })
      const html = wrapper.html().toLowerCase()
      expect(html, item.name).not.toContain('<script')
      expect(html, item.name).not.toContain('onerror')
      expect(html, item.name).not.toContain('javascript:')
      expect(html, item.name).not.toContain('<iframe')
      expect(html, item.name).not.toContain('<meta')
      expect(html, item.name).not.toContain('<base')
      // mock 的 RichText 把净化结果放进 nodes 属性（序列化时仅引号转义，尖括号原样保留）
      if (item.keep) {
        expect(html, item.name).toContain(item.keep.replace(/"/g, '&quot;'))
      }
      wrapper.unmount()
    }
  })

  it('白名单净化：安全标记（链接/图片/加粗）原样保留', () => {
    const wrapper = mount(BlockRenderer, {
      props: {
        block: block('rich-text', {
          html: '<p><strong>加粗</strong></p><a href="https://feige-campus.com/x">链接</a><img src="https://cdn.feige-campus.com/a.png" alt="图">',
        }),
      },
    })
    const html = wrapper.html()
    expect(html).toContain('<strong>加粗</strong>')
    expect(html).toContain('href=&quot;https://feige-campus.com/x&quot;')
    expect(html).toContain('src=&quot;https://cdn.feige-campus.com/a.png&quot;')
    expect(wrapper.text()).toContain('加粗')
    expect(wrapper.text()).toContain('链接')
  })

  it('renders the core campus blocks', () => {
    const types = [
      ['title', '校园动态'],
      ['text', '内容文字'],
      ['button', '开始发布'],
      ['image', ''],
      ['notice', '系统通知'],
      ['grid', '校园服务'],
      ['post-list', '校园帖子'],
      ['secondhand-list', '二手闲置'],
      ['errand-list', '互助跑腿'],
      ['schedule-table', '课程表'],
      ['chat-entry', '私信'],
      ['ai-chat-entry', '飞鸽助手'],
    ] as const

    for (const [type, content] of types) {
      const wrapper = mount(BlockRenderer, {
        props: {
          block: block(type, {
            content,
            text: content,
            title: content,
            items: [{ icon: '◎', text: '校园服务' }],
            src: 'https://example.com/image.png',
            html: `<p>${content}</p>`,
          }),
        },
      })

      expect(wrapper.find('.preview-block').exists(), type).toBe(true)
      if (type === 'image') {
        expect(wrapper.find('img').exists(), type).toBe(true)
      } else {
        expect(wrapper.text(), type).toContain(content)
      }
    }
  })

  it('rejects executable image URLs and action code', () => {
    const wrapper = mount(BlockRenderer, {
      props: {
        block: block('image', { src: 'javascript:alert(1)', actionType: 'navigate', actionUrl: 'javascript:alert(2)' }),
      },
    })

    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.text()).toContain('图片地址不可用')
    expect(wrapper.html()).not.toContain('javascript:')
  })
})


