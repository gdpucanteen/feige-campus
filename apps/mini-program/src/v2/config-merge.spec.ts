import { describe, expect, it } from 'vitest'
import { merge } from 'webpack-merge'
import { mergeTaroConfig } from '../../config/merge-taro-config'

describe('mergeTaroConfig', () => {
  it('preserves platform webpack hooks when an environment config has an empty platform object', () => {
    const webpackChain = () => undefined
    const config = mergeTaroConfig(
      merge as (...configs: object[]) => object,
      {
        h5: {
          webpackChain,
          compile: { include: ['packages'] },
        },
      },
      { h5: {} },
    )

    expect(config.h5.webpackChain).toBe(webpackChain)
    expect(config.h5.compile.include).toEqual(['packages'])
  })

  it('lets environment platform values override base values without dropping nested compile options', () => {
    const config = mergeTaroConfig(
      merge as (...configs: object[]) => object,
      {
        h5: {
          publicPath: '/',
          router: { mode: 'browser' },
          compile: { include: ['packages'], exclude: ['legacy'] },
        },
      },
      {
        h5: {
          publicPath: '/preview/',
          compile: { exclude: ['generated'] },
        },
      },
    )

    expect(config.h5.publicPath).toBe('/preview/')
    expect(config.h5.router).toEqual({ mode: 'browser' })
    expect(config.h5.compile).toEqual({
      include: ['packages'],
      exclude: ['generated'],
    })
  })

  it('does not alter the mini platform config', () => {
    const mini = { renderer: 'skyline', compile: { include: ['packages'] } }
    const config = mergeTaroConfig(
      merge as (...configs: object[]) => object,
      { mini, h5: { compile: { include: ['packages'] } } },
      { mini: { renderer: 'dom' }, h5: {} },
    )

    expect(config.mini).toEqual({
      renderer: 'dom',
      compile: { include: ['packages'] },
    })
  })
})
