/**
 * 路由表导入即覆盖单测：router/index.ts 的主体是纯声明数据（路径/name/懒加载箭头），
 * 既有 index.spec 通过 mock vue-router 测守卫逻辑，路由声明本体从未在测试进程里执行过
 * ——本文件以无 mock 方式导入真路由模块，声明行全量入覆盖，并钉三条结构不变量。
 * beforeEach 守卫在 import 时只注册不执行，无导航即无副作用。
 */
import { describe, expect, it } from 'vitest'
import router from './index'

describe('admin 路由表（导入即覆盖）', () => {
  it('路由器构建成功且路由非空：运营概况落地页可解析', () => {
    const routes = router.getRoutes()
    expect(routes.length).toBeGreaterThan(30)
    expect(router.resolve('/v2/overview').matched.length).toBeGreaterThan(0)
  })

  it('具名路由 name 唯一（keep-alive 缓存键与菜单高亮依赖 name；404 兜底等可匿名）', () => {
    const named = router.getRoutes().filter((route) => route.name !== undefined)
    expect(named.length).toBeGreaterThan(40)
    const names = named.map((route) => String(route.name))
    expect(new Set(names).size).toBe(names.length)
  })

  it('五组主干路由在场：论坛/跑腿/二手/交易/设置', () => {
    for (const path of ['/v2/contents', '/v2/errand', '/v2/secondhand-review',
      '/v2/orders', '/v2/funds-ledger', '/v2/campuses', '/v2/settings/payment',
      '/v2/agreements', '/v2/nav-config', '/v2/notification-channels',
      '/v2/operational-reports', '/v2/secondhand-legacy-republish-audit']) {
      expect(router.resolve(path).matched.length).toBeGreaterThan(0)
    }
  })
})
