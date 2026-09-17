import { describe, expect, it, vi } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import BlockRenderers from './block-renderers.vue'
import { createGlobalConfig } from '@/test/mount-helper'

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

const render = (type: string, data: Record<string, unknown> = {}, preview = false) =>
  mount(BlockRenderers, { ...createGlobalConfig(), props: { type, data, preview } })

describe('BlockRenderers business preview contract', () => {
  it('marks fallback business data as preview-only sample data', () => {
    const wrapper = render('activity-signup-list')
    expect(wrapper.find('[data-testid="preview-sample-data"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="preview-sample-data"]').text()).toContain('示例数据')
    wrapper.unmount()
  })

  it('does not mark non-business content as sample data', () => {
    const wrapper = render('text', { content: 'hello' })
    expect(wrapper.find('[data-testid="preview-sample-data"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('hello')
    wrapper.unmount()
  })

  it('renders text, title, button, rich text, and media blocks from schema data', () => {
    const cases: Array<[string, Record<string, unknown>]> = [
      ['title', { content: 'Heading', subTitle: 'Subheading', showDivider: true }],
      ['button', { text: 'Submit', bgColor: '#123456', textColor: '#fff', fullWidth: true, round: true, bold: true }],
      ['rich-text', { html: '<p>Safe <strong>content</strong></p><script>alert(1)</script>' }],
      ['image', { src: 'https://example.test/image.png', width: '80px', height: 40 }],
      ['image', { height: 40 }],
      ['video', { src: 'https://example.test/video.mp4', poster: 'poster.png', controls: true, loop: true }],
      ['video', {}],
      ['ad-banner', { src: 'https://example.test/ad.png' }],
      ['ad-banner', {}],
    ]
    for (const [type, data] of cases) {
      const wrapper = render(type, data)
      expect(wrapper.find('.block-renderer').exists()).toBe(true)
      if (type === 'title') expect(wrapper.text()).toContain('Heading')
      if (type === 'button') expect(wrapper.find('button').text()).toBe('Submit')
      if (type === 'rich-text') {
        expect(wrapper.text()).toContain('Safe content')
        expect(wrapper.find('script').exists()).toBe(false)
      }
      if (type === 'image') expect(wrapper.find('img').exists()).toBe(Boolean(data.src))
      if (type === 'video') expect(wrapper.find('video').exists()).toBe(Boolean(data.src))
      wrapper.unmount()
    }
  })

  it('renders collection, layout, and navigation blocks with parsed records', async () => {
    const cases: Array<[string, Record<string, unknown>]> = [
      ['carousel', { images: JSON.stringify([{ src: 'one.png' }, { src: 'two.png' }]), height: 120 }],
      ['image-group', { images: [{ src: 'one.png' }, { src: 'two.png' }], layout: 'grid', columns: 2 }],
      ['grid', { items: JSON.stringify([{ icon: 'A', text: 'Alpha' }, { icon: 'B', text: 'Beta' }]), columns: 2 }],
      ['flex', { children: [{ text: 'Left', flex: 1 }, { text: 'Right', width: 80, height: 30, align: 'center' }] }],
      ['tabs', { tabs: [{ text: 'First' }, { text: 'Second' }], activeColor: '#111', inactiveColor: '#999' }],
      ['card', { showTitle: true, title: 'Card title', content: 'Card body', shadow: true }],
      ['notice', { text: 'Important notice', scrollable: true, speed: 30 }],
      ['search-bar', { placeholder: 'Search here', shape: 'round', actionType: 'navigate', actionUrl: '/search' }],
      ['post-list', { showAuthor: true, showImage: true, showStats: true }],
      ['product-card', { products: [{ title: 'Book', price: 10, image: 'book.png', tag: 'New' }], showPrice: true, showTag: true }],
    ]
    for (const [type, data] of cases) {
      const wrapper = render(type, data)
      expect(wrapper.find('.block-renderer').exists()).toBe(true)
      if (type === 'carousel') {
        expect(wrapper.find('img').attributes('src')).toBe('one.png')
        await wrapper.findAll('span').at(1)?.trigger('click')
        expect(wrapper.find('img').attributes('src')).toBe('two.png')
      }
      if (type === 'grid') expect(wrapper.text()).toContain('Alpha')
      if (type === 'flex') expect(wrapper.text()).toContain('Right')
      if (type === 'tabs') {
        expect(wrapper.text()).toContain('First')
        await wrapper.findAll('div').filter((node) => node.text() === 'Second').at(-1)?.trigger('click')
      }
      if (type === 'post-list') expect(wrapper.text()).toContain('用户1')
      if (type === 'product-card') expect(wrapper.text()).toContain('Book')
      wrapper.unmount()
    }
  })

  it('renders profile, promotion, and summary blocks', () => {
    const cases: Array<[string, Record<string, unknown>, string]> = [
      ['user-card', { showAvatar: true, showNickname: true, showScore: true, showLevel: true, level: 3 }, 'Lv.3'],
      ['countdown', { label: 'Ends soon', endTime: 'invalid-date' }, 'Ends soon'],
      ['coupon', { amount: 20, unit: 'credits', title: 'Discount', desc: 'For students', expired: true }, 'Discount'],
      ['ranking', { title: 'Top users', limit: 8, showAvatar: true, showScore: true }, 'Top users'],
      ['activity-card', { title: 'Campus event', desc: 'Meetup', image: 'event.png', startTime: '10:00', location: 'Hall', joinCount: 12 }, 'Campus event'],
      ['float-button', { position: 'bottom-right', icon: '+', size: 56 }, '+'],
      ['html', { html: '<h2>Custom HTML</h2><img src="x" onerror="bad()">' }, 'Custom HTML'],
      ['step-guide', { steps: [{ title: 'Step one', desc: 'Start' }, { title: 'Step two', desc: 'Finish', icon: 'done' }] }, 'Step two'],
      ['data-stats', { stats: [{ icon: 'A', value: 10, unit: 'items', label: 'Total' }] }, 'Total'],
      ['icon-list', { items: [{ icon: 'A', text: 'Account', desc: 'Details' }], showDivider: true, showArrow: true }, 'Account'],
      ['contact-card', { name: 'Alice', position: 'Advisor', phone: '123', email: 'a@example.test', address: 'Campus', showEmail: true, showAddress: true, showCallButton: true }, 'Alice'],
      ['tag-cloud', { tags: [{ text: 'Vue', color: '#42b883' }, { text: 'Java' }], layout: 'scroll', tagBorder: true }, 'Vue'],
      ['gradient-header', { title: 'Welcome', subtitle: 'Campus', showIcon: true, icon: 'star' }, 'Welcome'],
    ]
    for (const [type, data, expected] of cases) {
      const wrapper = render(type, data)
      expect(wrapper.text()).toContain(expected)
      if (type === 'html') expect(wrapper.find('[onerror]').exists()).toBe(false)
      if (type === 'ranking') expect(wrapper.findAll('div').length).toBeGreaterThan(10)
      wrapper.unmount()
    }
  })

  it('renders weather, progress, statistics, and QR code blocks', async () => {
    const weatherVariants = ['horizontal', 'square', 'compact', 'glass', 'detailed']
    for (const variant of weatherVariants) {
      const wrapper = render('weather', { variant, city: 'Beijing', temp: 25, weatherDesc: 'Sunny', humidity: '40%', windSpeed: '2m/s', showHumidity: true, showWind: true })
      expect(wrapper.text()).toContain('Beijing')
      expect(wrapper.text()).toContain('25')
      wrapper.unmount()
    }

    const progress = render('progress-bar', { value: 150, max: 100, labelPosition: 'right', showLabel: true, striped: true })
    expect(progress.html()).toContain('width: 100%')
    progress.unmount()

    const ring = render('progress-ring', { value: 25, max: 100, size: 80, strokeWidth: 8, showLabel: true })
    expect(ring.find('svg').exists()).toBe(true)
    expect(ring.text()).toContain('25%')
    ring.unmount()

    const stat = render('stat-card', { label: 'Users', value: 42, unit: 'people', trendType: 'up', trend: 5, layout: 'vertical' })
    expect(stat.text()).toContain('42')
    expect(stat.text()).toContain('5%')
    stat.unmount()

    const qr = render('qrcode-display', { qrContent: 'https://example.test', qrSize: 64, showTitle: true, title: 'Scan', showDesc: true, desc: 'Open' })
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(qr.text()).toContain('Scan')
    expect(qr.find('img').exists() || qr.find('span').exists()).toBe(true)
    qr.unmount()
  })

  it('renders every business preview block with observable content', () => {
    const cases: Array<[string, Record<string, unknown>, (wrapper: VueWrapper) => void]> = [
      ['errand-list', {}, (w) => expect(w.text()).toContain('#1001')],
      ['lottery-wheel', { title: 'Lucky draw' }, (w) => expect(w.text()).toContain('Lucky draw')],
      ['clock-in-calendar', { continuousDays: 4 }, (w) => expect(w.text()).toContain('4')],
      ['rating-card', {}, (w) => expect(w.text()).toContain('4.6')],
      ['reward-list', {}, (w) => expect(w.text()).toContain('50')],
      ['exchange-grid', {}, (w) => expect(w.text()).toContain('500')],
      ['wallet-card', {}, (w) => expect(w.text()).toContain('128.50')],
      ['sign-calendar', { continuousDays: 3 }, (w) => expect(w.text()).toContain('3')],
      ['seven-day-entry', { title: 'Seven days' }, (w) => expect(w.text()).toContain('Seven days')],
      ['vip-card', { level: 2, showBenefits: true, expireTime: '2030-01-01' }, (w) => expect(w.text()).toContain('VIP 2')],
      ['invite-poster', { showQrcode: true, inviteCode: 'ABC123' }, (w) => expect(w.text()).toContain('ABC123')],
      ['schedule-table', {}, (w) => expect(w.findAll('div').length).toBeGreaterThan(15)],
      ['plate-grid', { showPostNum: true }, (w) => expect(w.text()).toContain('123')],
      ['chat-entry', { unreadCount: 2, previewText: 'Hello' }, (w) => expect(w.text()).toContain('Hello')],
      ['ai-chat-entry', { title: 'AI helper', desc: 'Answers' }, (w) => expect(w.text()).toContain('AI helper')],
      ['rider-ranking', { title: 'Riders' }, (w) => expect(w.text()).toContain('Riders')],
      ['secondhand-list', {}, (w) => expect(w.text()).toContain('29')],
      ['party-list', {}, (w) => expect(w.findAll('div').length).toBeGreaterThan(8)],
      ['activity-signup-list', {}, (w) => expect(w.text()).toContain('15')],
    ]
    for (const [type, data, assertRendered] of cases) {
      const wrapper = render(type, data)
      expect(wrapper.find('[data-testid="preview-sample-data"]').exists()).toBe(true)
      expect(wrapper.text().length).toBeGreaterThan(20)
      assertRendered(wrapper)
      wrapper.unmount()
    }
  })

  it('handles interactive preview guards, countdown updates, and cleanup', async () => {
    vi.useFakeTimers()
    const carousel = render('carousel', { images: [{ src: 'one.png' }, { src: 'two.png' }] }, true)
    await carousel.findAll('span').at(1)?.trigger('click')
    expect(carousel.find('img').attributes('src')).toBe('one.png')
    carousel.unmount()

    const countdown = render('countdown', { endTime: new Date(Date.now() + 65000).toISOString() })
    expect(countdown.text()).toContain('01')
    vi.advanceTimersByTime(1000)
    expect(countdown.text()).toContain('00')
    countdown.unmount()
    vi.useRealTimers()
  })
})
