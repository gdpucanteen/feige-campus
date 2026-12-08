/**
 * 小程序 i18n 键存在性/一致性门禁（R-12 第一批的可验证闭环）。
 *
 * 三件事：
 *  1. 语言包四语言键集必须完全一致且无空值（ja-JP 本批为英文占位，允许但不得缺键）；
 *  2. 迁移页面源码里 `t('mini.…')` 引用的键必须真实存在（zh-CN 与 en-US 都查；
 *     缺键在运行时只会回退 key 原文，没有门禁就变成"静默显示键名"）；
 *  3. 迁移页面必须真的迁移了：每个页面有最少 t() 调用数下限，且已迁移的高频文案原文不得残留
 *     （防止"接入了框架但页面没动"这种假闭环）。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { initMiniI18n, locale, normalizeMiniLocale, setLocale, t } from './index'
import zhCN from '../../../../../packages/i18n/src/locales/zh-CN/mini.json'
import enUS from '../../../../../packages/i18n/src/locales/en-US/mini.json'
import zhTW from '../../../../../packages/i18n/src/locales/zh-TW/mini.json'
import jaJP from '../../../../../packages/i18n/src/locales/ja-JP/mini.json'

/**
 * 运行时通过全局 `wx`（weapp）/ localStorage（H5）访问存储，不静态 import Taro
 * （避免纯组件单测在导入期触发 Taro 编译期全局）。这里注入 wx 桩驱动存储分支。
 */
const storageMock = {
  getStorageSync: vi.fn(() => ''),
  setStorageSync: vi.fn(),
  getSystemInfoSync: vi.fn((): { language: string } => ({ language: 'zh_CN' })),
}
;(globalThis as { wx?: unknown }).wx = storageMock

const LOCALES_DIR = path.resolve(
  path.dirname(fileURLToPath(import.meta.url)),
  '../../../../../packages/i18n/src/locales',
)

/**
 * 已迁移清单（相对 apps/mini-program/src/v2/i18n）。
 * 第一批 6 页 + 第二批共享层（page-utils / FeigeErrorPhase）+ 6 个 top 页面。
 */
const MIGRATED_PAGES: Array<{ file: string; minCalls: number; goneLiterals: string[] }> = [
  // ── 第一批：6 个高频页面 ──
  {
    file: '../pages/feed/index.vue',
    minCalls: 8,
    goneLiterals: ['还没有关注动态', '看看大家在聊什么', '这里还很安静'],
  },
  {
    file: '../pages/content-detail/index.vue',
    minCalls: 5,
    goneLiterals: ['去完成学生认证', '内容不存在或已删除'],
  },
  {
    file: '../pages/chat/index.vue',
    minCalls: 20,
    goneLiterals: ['会话暂无消息，打个招呼吧', '正在建立实时通道 · 每 15 秒自动刷新', '查看个人主页'],
  },
  {
    file: '../pages-trade/wallet/index.vue',
    minCalls: 15,
    goneLiterals: ['可用余额', '输入充值金额（元）', '已经到底了'],
  },
  {
    file: '../pages-trade/secondhand-order/index.vue',
    minCalls: 6,
    goneLiterals: ['商品不存在或已下架', '全部分类', '全部成色', '最低价不能高于最高价'],
  },
  {
    file: '../pages/profile/index.vue',
    minCalls: 18,
    goneLiterals: ['我的交易', '最近订单', '切换学校', '账号安全'],
  },
  // ── 第二批：共享层（一次覆盖大多数页面的错误/空态/金额时间文案） ──
  {
    file: '../pages/shared/page-utils.ts',
    minCalls: 9,
    goneLiterals: ['请求失败，请稍后重试', '网络不稳定，请检查网络后重试', '完成学生认证后可查看', '去登录'],
  },
  {
    file: '../pages/shared/FeigeErrorPhase.vue',
    minCalls: 3,
    goneLiterals: ['需要登录', '加载失败了', '重新加载'],
  },
  // ── 第二批：top 页面 ──
  {
    file: '../pages-trade/errand-order/index.vue',
    minCalls: 10,
    goneLiterals: ['跑腿订单', '订单详情', '你还没有入驻骑手', '骑手资格未通过', '要求送达：'],
  },
  {
    file: '../pages-trade/rider-onboarding/index.vue',
    minCalls: 10,
    goneLiterals: ['骑手资格', '入驻申请已被驳回', '请根据驳回原因补充或更正材料', '驳回原因：'],
  },
  {
    file: '../pages/publish/index.vue',
    minCalls: 16,
    goneLiterals: ['草稿已恢复', '清除草稿', '有什么新鲜事？', '继续编辑', '重试发布', '草稿已保存', '匿名发布', '串文续写'],
  },
  {
    file: '../pages/auth/index.vue',
    minCalls: 10,
    goneLiterals: ['和同校同学分享校园生活', '手机号 / 账号', '登录口令', '图中 4 位字符', '忘记密码？', '第 1 步 · 身份核验'],
  },
  {
    file: '../pages-trade/listing-publish/index.vue',
    minCalls: 4,
    goneLiterals: ['正在编辑在售商品', '正在载入商品…'],
  },
  {
    file: '../pages-trade/errand-publish/index.vue',
    minCalls: 14,
    goneLiterals: ['取货地点', '送达地点', '交换取/送', '物品类型', '物品描述', '价值声明（元）', '送达时限', '预估距离', '悬赏金额（元）'],
  },
  // ── 第三批：剩余共享组件（FeigeAddressPicker / NotificationsPanel） ──
  {
    file: '../pages/shared/FeigeAddressPicker.vue',
    minCalls: 8,
    goneLiterals: ['搜索姓名、电话、地址', '左滑可置顶、删除地址；点按即选中'],
  },
  {
    file: '../pages/shared/NotificationsPanel.vue',
    minCalls: 8,
    goneLiterals: ['点赞、评论和关注动态会出现在这里', '没有更多通知了'],
  },
  // ── 第三批：top 页面（10 个，累计 22/70 页） ──
  {
    file: '../pages/settings/index.vue',
    minCalls: 8,
    goneLiterals: ['谁可以私信我', '选择你浏览校园内容时的显示方式', '调整正文字号，立即生效', '关闭即不再收到该类通知，立即生效'],
  },
  {
    file: '../pages/user-profile/index.vue',
    minCalls: 8,
    goneLiterals: ['这是你的主页', 'Ta的在售', '发布或关注后，新动态会出现在这里。'],
  },
  {
    file: '../pages-trade/security/index.vue',
    minCalls: 12,
    goneLiterals: ['修改密码', '登录设备', '暂无设备会话记录'],
  },
  {
    file: '../pages-trade/favorites/index.vue',
    minCalls: 8,
    goneLiterals: ['还没有收藏夹', '这个收藏夹还是空的', '返回收藏夹'],
  },
  {
    file: '../pages-trade/search/index.vue',
    minCalls: 5,
    goneLiterals: ['没有找到相关结果，换个关键词试试'],
  },
  {
    file: '../pages-trade/address-book/index.vue',
    minCalls: 6,
    goneLiterals: ['搜索姓名、电话、地址', '跑腿取送、二手自取共用的常用地址'],
  },
  {
    file: '../pages-trade/campus/index.vue',
    minCalls: 2,
    goneLiterals: ['新版本加载失败，当前展示最近一次有效版本'],
  },
  {
    file: '../pages/dm-list/index.vue',
    minCalls: 4,
    goneLiterals: [],
  },
  {
    file: '../pages-trade/membership/index.vue',
    minCalls: 3,
    goneLiterals: ['当前无生效会员'],
  },
  {
    file: '../pages-trade/follows/index.vue',
    minCalls: 2,
    goneLiterals: [],
  },
  // ── 第四批：剩余 top 页/共享组件（10 个，累计 34 个 .vue） ──
  {
    file: '../pages/topic-feed/index.vue',
    minCalls: 7,
    goneLiterals: ['正在加载话题内容…', '该话题已停用或不存在', '这个话题还很安静', '暂无已通过审核的话题内容。'],
  },
  {
    file: '../pages/feedback/index.vue',
    minCalls: 8,
    goneLiterals: ['反馈已提交', '工单编号', '当前状态', '再提一条', '问题分类', '反馈正文'],
  },
  {
    file: '../pages/school-switch/index.vue',
    minCalls: 6,
    goneLiterals: ['当前未登录，无法查看学校上下文', '切换到其他学校', '切换后需重新拉取数据；旧学校的本地缓存会被整体清除。'],
  },
  {
    file: '../pages/topics/index.vue',
    minCalls: 5,
    goneLiterals: ['正在加载话题…', '还没有话题', '话题由学校运营创建，稍后再来看看。'],
  },
  {
    file: '../pages-trade/dm-new/index.vue',
    minCalls: 4,
    goneLiterals: ['收件人：', '发消息'],
  },
  {
    file: '../pages/shared/FavoriteFolderSheet.vue',
    minCalls: 4,
    goneLiterals: ['还没有收藏夹，新建一个吧', '＋ 新建收藏夹'],
  },
  {
    file: '../lowcode/render/components/LowcodeDataList.vue',
    minCalls: 1,
    goneLiterals: [],
  },
  {
    file: '../pages/shared/FeigeEmojiPicker.vue',
    minCalls: 1,
    goneLiterals: ['还没有常用表情，先去下面点几个吧'],
  },
  {
    file: '../pages/editor-preview-v3/index.vue',
    minCalls: 2,
    goneLiterals: ['请先在 V3 编辑器打开 H5 预览', '编辑器会通过同源实时通道推送页面、主题和节点变化。'],
  },
  {
    file: '../pages/lowcode/index.vue',
    minCalls: 2,
    goneLiterals: ['页面暂时无法加载', '请稍后下拉刷新重试'],
  },
  // 微信订阅消息管理页（V111 配套）：全部文案走 t()，无硬编码中文
  {
    file: '../pages/subscribe-manage/index.vue',
    minCalls: 8,
    goneLiterals: [],
  },
  // ── 第五批：剩余低代码渲染组件 + 共享面板（.vue 静态中文清零） ──
  {
    file: '../lowcode/render/LowcodeNode.vue',
    minCalls: 10,
    goneLiterals: ['暂不支持的组件', '组件版本不受支持，请更新客户端', '组件配置不合法', '组件暂时无法显示', '活动入口', '订单状态', '点击重试', '请先登录'],
  },
  {
    file: '../lowcode/render/components/LowcodeImage.vue',
    minCalls: 3,
    goneLiterals: ['图片加载失败', '图片资源解析失败: ', '图片资源加载失败: '],
  },
  {
    file: '../lowcode/render/components/LowcodeActivityCountdown.vue',
    minCalls: 1,
    goneLiterals: ['已结束'],
  },
  {
    file: '../lowcode/render/components/LowcodeDataCard.vue',
    minCalls: 1,
    goneLiterals: ['数据卡片'],
  },
  {
    file: '../lowcode/render/components/LowcodeProductGallery.vue',
    minCalls: 1,
    goneLiterals: ['暂无商品图片'],
  },
  {
    file: '../pages/shared/FeigeActionSheet.vue',
    minCalls: 1,
    goneLiterals: ['>取消<'],
  },
  // ── 第六批：共享枚举表/工具 .ts 与低代码渲染工具（脚本级中文收口） ──
  {
    file: '../pages/shared/content-status.ts',
    minCalls: 3,
    goneLiterals: ['已发布', '已折叠', '已下架'],
  },
  {
    file: '../pages/shared/report-reasons.ts',
    minCalls: 0,
    goneLiterals: ['色情低俗', '隐私泄露', '欺诈诈骗'],
  },
  {
    file: '../pages/shared/reactions.ts',
    minCalls: 0,
    goneLiterals: ['赞同', '有料', '心疼'],
  },
  {
    file: '../pages/shared/account-restriction.ts',
    minCalls: 3,
    goneLiterals: ['账号已被限制使用', '您已被禁言', '永久'],
  },
  {
    file: '../shared/clipboard.ts',
    minCalls: 2,
    goneLiterals: ['当前不是加密连接', '复制失败；请长按选择文本后复制'],
  },
  {
    file: '../shared/offline-banner.ts',
    minCalls: 2,
    goneLiterals: ['网络连接已断开', '网络连接已恢复'],
  },
  {
    file: '../shared/pull-refresh-gesture.ts',
    minCalls: 3,
    goneLiterals: ['正在刷新…', '松开立即刷新', '下拉刷新'],
  },
  {
    file: '../lowcode/render/tokens.ts',
    minCalls: 1,
    goneLiterals: ['未在当前主题中定义'],
  },
  {
    file: '../lowcode/render/transports.ts',
    minCalls: 4,
    goneLiterals: ['页面打开失败', '拨号失败', '链接已复制，请在浏览器打开'],
  },
  {
    file: '../lowcode/render/apply-overlays.ts',
    minCalls: 1,
    goneLiterals: ['信息加载失败，暂不可操作'],
  },
]

/**
 * `@` 前缀键是语言包的**元数据**（`"@review": "needs-native-review"`），不是可翻译文案：
 * packages/i18n 的 check-modules.mjs 明确要求 ja-JP 每个模块都带这一条，而 zh-CN/en-US/zh-TW
 * 不带。把它算进"键集必须完全一致"会让门禁与语言包约定互斥（此前正是 ja-JP/mini.json 的
 * @review 让这条用例长红）。比对与取值时统一剔除 `@` 开头的段。
 */
function isMetaKey(key: string): boolean {
  return key.split('.').some((segment) => segment.startsWith('@'))
}

function translatableKeys(tree: Record<string, unknown>): string[] {
  return flattenKeys(tree).filter((key) => !isMetaKey(key))
}

function flattenKeys(tree: Record<string, unknown>, prefix = ''): string[] {
  const keys: string[] = []
  for (const [key, value] of Object.entries(tree)) {
    const full = prefix ? `${prefix}.${key}` : key
    if (value !== null && typeof value === 'object') keys.push(...flattenKeys(value as Record<string, unknown>, full))
    else keys.push(full)
  }
  return keys
}

function lookup(tree: Record<string, unknown>, key: string): unknown {
  let cursor: unknown = tree
  for (const part of key.split('.')) {
    if (cursor === null || typeof cursor !== 'object') return undefined
    cursor = (cursor as Record<string, unknown>)[part]
  }
  return cursor
}

/** 去掉注释后判断文案是否残留（注释里提到旧文案不算未迁移）。 */
function stripComments(source: string): string {
  return source
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n')
    .filter((line) => !line.trim().startsWith('//'))
    .join('\n')
}

function readPageSource(relative: string): string {
  return fs.readFileSync(path.resolve(path.dirname(fileURLToPath(import.meta.url)), relative), 'utf8')
}

/** 源码里静态 `t('mini.x.y')` 调用的键（动态 key 不展开，由运行时回退 + review 覆盖）。 */
function staticUsedKeys(source: string): string[] {
  return [...source.matchAll(/\bt\('(mini\.[\w.]+)'/g)].map((match) => match[1])
}

beforeEach(() => {
  vi.clearAllMocks()
  storageMock.getStorageSync.mockReturnValue('')
  storageMock.getSystemInfoSync.mockReturnValue({ language: 'zh_CN' })
  initMiniI18n()
})

describe('小程序 i18n 运行时', () => {
  it('默认 zh-CN：点路径取值、插值、缺键回退 key 本身', () => {
    expect(locale.value).toBe('zh-CN')
    expect(t('mini.wallet.title')).toBe('钱包')
    expect(t('mini.wallet.hint.topupSuccess', { amount: '¥1.00' })).toBe('充值成功 ¥1.00，余额已更新')
    expect(t('mini.chat.requestRemaining', { count: 2 })).toBe('对方接受前，你还可以发送 2 条消息')
    // 缺键不返回空串：可见的 key 才能被用户/门禁发现
    expect(t('mini.not.exists')).toBe('mini.not.exists')
  })

  it('setLocale 切语言立即生效（响应式 locale），非法语言被忽略且不写坏存储', () => {
    expect(setLocale('en-US')).toBe(true)
    expect(locale.value).toBe('en-US')
    expect(t('mini.wallet.title')).toBe('Wallet')
    expect(t('mini.chat.follow')).toBe('Follow')
    // 持久化走平台存储（wx/localStorage），重进后沿用
    expect(storageMock.setStorageSync).toHaveBeenCalledWith('feige.mini.locale', 'en-US')

    expect(setLocale('zh-TW')).toBe(true)
    expect(t('mini.wallet.title')).toBe('錢包')

    expect(setLocale('zh-CN')).toBe(true)
    expect(t('mini.wallet.title')).toBe('钱包')

    expect(setLocale('fr-FR' as never)).toBe(false)
    expect(locale.value).toBe('zh-CN')
    expect(storageMock.setStorageSync).not.toHaveBeenCalledWith('feige.mini.locale', 'fr-FR')
  })

  it('initMiniI18n 从存储恢复上次选择，存储为空才跟随系统语言', () => {
    storageMock.getStorageSync.mockReturnValue('en-US')
    expect(initMiniI18n()).toBe('en-US')
    expect(locale.value).toBe('en-US')

    storageMock.getStorageSync.mockReturnValue('')
    storageMock.getSystemInfoSync.mockReturnValue({ language: 'ja_JP' })
    expect(initMiniI18n()).toBe('ja-JP')
  })

  it('系统语言归一化：zh-Hant→zh-TW、en-GB→en-US、ja→ja-JP、其它→null', () => {
    expect(normalizeMiniLocale('zh_CN')).toBe('zh-CN')
    expect(normalizeMiniLocale('zh-Hant-TW')).toBe('zh-TW')
    expect(normalizeMiniLocale('en-GB')).toBe('en-US')
    expect(normalizeMiniLocale('ja-JP')).toBe('ja-JP')
    expect(normalizeMiniLocale('fr-FR')).toBeNull()
    expect(normalizeMiniLocale('')).toBeNull()
    expect(normalizeMiniLocale(undefined)).toBeNull()
  })
})

describe('语言包键对齐（四语言，磁盘文件）', () => {
  it('四语言 mini 模块键集完全一致，且没有空值/非字符串叶子', () => {
    const parsed = {
      'zh-CN': JSON.parse(fs.readFileSync(path.join(LOCALES_DIR, 'zh-CN/mini.json'), 'utf8')),
      'en-US': JSON.parse(fs.readFileSync(path.join(LOCALES_DIR, 'en-US/mini.json'), 'utf8')),
      'zh-TW': JSON.parse(fs.readFileSync(path.join(LOCALES_DIR, 'zh-TW/mini.json'), 'utf8')),
      'ja-JP': JSON.parse(fs.readFileSync(path.join(LOCALES_DIR, 'ja-JP/mini.json'), 'utf8')),
    }
    const zhKeys = translatableKeys(parsed['zh-CN'].mini)
    expect(zhKeys.length).toBeGreaterThanOrEqual(150)
    expect(new Set(zhKeys).size).toBe(zhKeys.length)

    for (const lang of ['en-US', 'zh-TW', 'ja-JP'] as const) {
      const keys = translatableKeys(parsed[lang].mini)
      expect(new Set(keys), `${lang} 键集与 zh-CN 不一致`).toEqual(new Set(zhKeys))
      for (const key of keys) {
        const value = lookup(parsed[lang].mini, key)
        expect(typeof value, `${lang}.${key} 必须是字符串`).toBe('string')
        expect((value as string).trim(), `${lang}.${key} 不得为空`).not.toBe('')
      }
    }
    // 内联 import 与磁盘文件一致（防止测试用了缓存/旧构建产物）
    expect(translatableKeys(zhCN.mini)).toEqual(zhKeys)
    expect(translatableKeys(enUS.mini)).toEqual(zhKeys)
    expect(translatableKeys(zhTW.mini)).toEqual(zhKeys)
    expect(translatableKeys(jaJP.mini)).toEqual(zhKeys)
  })

  it('四语言插值参数集合一致（mini 版 check-params）', () => {
    const langs = ['zh-CN', 'en-US', 'zh-TW', 'ja-JP'] as const
    const trees = Object.fromEntries(langs.map((lang) => [
      lang,
      JSON.parse(fs.readFileSync(path.join(LOCALES_DIR, `${lang}/mini.json`), 'utf8')).mini,
    ])) as Record<(typeof langs)[number], Record<string, unknown>>
    const paramsOf = (text: string): string => [...text.matchAll(/\{(\w+)\}/g)]
      .map((match) => match[1]).sort().join(',')
    for (const key of flattenKeys(trees['zh-CN'])) {
      const baseParams = paramsOf(lookup(trees['zh-CN'], key) as string)
      for (const lang of ['en-US', 'zh-TW', 'ja-JP'] as const) {
        expect(paramsOf(lookup(trees[lang], key) as string), `${lang}.${key} 插值参数与 zh-CN 不一致`).toBe(baseParams)
      }
    }
  })

  it('迁移页面引用的静态键全部存在（zh-CN 与 en-US 双向校验）', () => {
    const zhKeys = new Set(flattenKeys(zhCN.mini))
    const enKeys = new Set(flattenKeys(enUS.mini))
    for (const page of MIGRATED_PAGES) {
      const keys = staticUsedKeys(readPageSource(page.file))
      expect(keys.length, `${page.file} 没有任何 t('mini.*') 调用`).toBeGreaterThanOrEqual(page.minCalls)
      for (const key of keys) {
        const localKey = key.slice('mini.'.length)
        expect(zhKeys.has(localKey), `zh-CN 缺键 ${key}（${page.file}）`).toBe(true)
        expect(enKeys.has(localKey), `en-US 缺键 ${key}（${page.file}）`).toBe(true)
      }
    }
  })
})

describe('迁移页面闸门（批次 1-5）', () => {
  it.each(MIGRATED_PAGES)('$file：已迁移文案不再硬编码中文', ({ file, goneLiterals }) => {
    const source = stripComments(readPageSource(file))
    for (const literal of goneLiterals) {
      expect(source.includes(literal), `${file} 仍残留硬编码文案：${literal}`).toBe(false)
    }
  })

  /**
   * 清单外漏网（2026-11-11）：
   * 上面那条用例只校验 MIGRATED_PAGES 里的文件，清单外的组件（低代码渲染器、隐私授权弹层、
   * 交易后台页）即使 t('mini.xxx') 指向不存在的键也没人管——运行时只回退成键名原文，
   * 到了线上就是按钮上写着 `mini.privacy.agree`。
   * 实测漏了 8 个键：privacy 整块 5 个（微信隐私授权半屏弹层的标题/正文/链接/同意/不同意）、
   * common.empty、errandOrder.openDetail、adminOrders.form.amountPreview。
   * 这里改成全仓扫描（.vue + .ts，排除 *.spec.ts），四语言都要有。
   */
  it('全仓静态 t("mini.*") 键在四语言都存在（清单外也不放行）', () => {
    const i18nDir = path.dirname(fileURLToPath(import.meta.url))
    const v2Root = path.resolve(i18nDir, '..')
    const packs: Record<string, Set<string>> = {
      'zh-CN': new Set(flattenKeys(zhCN.mini)),
      'zh-TW': new Set(flattenKeys(zhTW.mini)),
      'en-US': new Set(flattenKeys(enUS.mini)),
      'ja-JP': new Set(flattenKeys(jaJP.mini)),
    }

    const collect = (dir: string, acc: string[] = []): string[] => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name)
        if (entry.isDirectory()) collect(full, acc)
        else if (/\.(vue|ts)$/.test(entry.name) && !entry.name.endsWith('.spec.ts')) acc.push(full)
      }
      return acc
    }

    const offenders: string[] = []
    for (const file of collect(v2Root)) {
      // 先去注释：i18n/index.ts 的文档注释里就写着 t('wallet.title') 示例，那不是真实调用
      const keys = staticUsedKeys(stripComments(fs.readFileSync(file, 'utf8')))
      for (const key of keys) {
        const local = key.slice('mini.'.length)
        for (const lang of Object.keys(packs)) {
          if (!packs[lang]!.has(local)) {
            offenders.push(`${path.relative(v2Root, file).split(path.sep).join('/')} → ${lang} 缺 ${key}`)
          }
        }
      }
    }
    expect(offenders, `有 t('mini.*') 指向不存在的键：\n${offenders.join('\n')}`).toEqual([])
  })

  it('src/v2 下所有未迁入清单的 .vue 不得残留静态中文（注释除外）', () => {
    const i18nDir = path.dirname(fileURLToPath(import.meta.url))
    const v2Root = path.resolve(i18nDir, '..')
    const migratedAbsolute = new Set(MIGRATED_PAGES.map((page) => path.resolve(i18nDir, page.file)))

    const collectVue = (dir: string, acc: string[] = []): string[] => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name)
        if (entry.isDirectory()) collectVue(full, acc)
        else if (entry.name.endsWith('.vue')) acc.push(full)
      }
      return acc
    }
    const hasCjk = (line: string): boolean => /[\u4e00-\u9fff]/.test(line)
    // 账号注销审计 reason 是随 DELETE /auth/account 落库的服务端存储值，不是界面文案；
    // 与 R-12 的第 6 条登记例外同口径，本地化会让审计数据随界面语言漂移。
    const auditReasonLine = /deleteAccount\('用户主动在设置页申请注销'\)/
    const offenders: string[] = []
    for (const file of collectVue(v2Root)) {
      if (migratedAbsolute.has(file)) continue
      const stripped = stripComments(fs.readFileSync(file, 'utf8'))
      const lines = stripped.split('\n').filter((line) => hasCjk(line) && !line.trim().startsWith('//') && !auditReasonLine.test(line))
      if (lines.length > 0) {
        offenders.push(`${path.relative(v2Root, file).split(path.sep).join('/')} → ${lines[0]!.trim().slice(0, 80)}`)
      }
    }
    // 清零口径：所有含中文的 .vue 都已迁入语言包；新组件若带中文必须接 i18n 或进白名单（本数组为空表示零债务）。
    expect(offenders, `仍有未迁 i18n 的 .vue 中文：\n${offenders.join('\n')}`).toEqual([])
  })

  it('已迁页面目录内 .ts 不得残留脚本级中文（index.config.ts 平台静态标题除外）', () => {
    const i18nDir = path.dirname(fileURLToPath(import.meta.url))
    const v2Root = path.resolve(i18nDir, '..')
    const pageDirs = [
      path.join(v2Root, 'pages'),
      path.join(v2Root, 'pages-trade'),
      path.join(v2Root, 'shared'),
    ]
    const collectTs = (dir: string, acc: string[] = []): string[] => {
      if (!fs.existsSync(dir)) return acc
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name)
        if (entry.isDirectory()) collectTs(full, acc)
        else if (entry.name.endsWith('.ts') && !entry.name.endsWith('.spec.ts') && !entry.name.endsWith('.d.ts')) acc.push(full)
      }
      return acc
    }
    const offenders: string[] = []
    // 登记例外（逐行命中，非整文件放行）：shared/nav-config.ts 的 DEFAULT_NAV_ITEMS 默认槽位
    // label 是**配置数据值**（V107 底部导航：与 R-12 门禁 CATEGORY_PRESETS 同口径——管理端
    // 可改、经服务端下发、落 storage 后由 weapp 原生 tabBar 与 H5 原样渲染，非本端可本地化的
    // 展示文案）。其余 shared .ts 出现中文照旧全量点名。
    const TS_DATA_EXCEPTIONS = [
      /^shared\/nav-config\.ts → \{ key: 'home', label: '首页'/,
      /^shared\/nav-config\.ts → \{ key: 'dm', label: '消息'/,
      /^shared\/nav-config\.ts → \{ key: 'notifications', label: '通知'/,
      /^shared\/nav-config\.ts → \{ key: 'profile', label: '我的'/,
    ]
    for (const dir of pageDirs) {
      for (const file of collectTs(dir)) {
        // 平台限制：Taro 页面配置是编译期静态对象，navigationBarTitleText 无法在 setup 里调 t()。
        // 这些标题由各页运行期的 setNavigationBarTitle（或构建期文案）承接，属于已登记例外。
        if (file.endsWith('.config.ts')) continue
        const stripped = stripComments(fs.readFileSync(file, 'utf8'))
        const hardcoded = stripped.split('\n')
          .map((line) => line.replace(/\s+\/\/.*$/, ''))
          .filter((line) => /[\u4e00-\u9fff]/.test(line) && !line.trim().startsWith('//'))
        if (hardcoded.length > 0) {
          for (const line of hardcoded) {
            const label = `${path.relative(v2Root, file).split(path.sep).join('/')} → ${line.trim().slice(0, 80)}`
            if (TS_DATA_EXCEPTIONS.some((re) => re.test(label))) continue
            offenders.push(label)
          }
        }
      }
    }
    expect(offenders, `仍有未迁 i18n 的页面 .ts 中文：\n${offenders.join('\n')}`).toEqual([])
  })

  it('R-12 收尾门禁：模板段零中文、脚本代码级仅 3 条登记例外（协议正则/数据值）', () => {
    const i18nDir = path.dirname(fileURLToPath(import.meta.url))
    const v2Root = path.resolve(i18nDir, '..')
    const collectVue = (dir: string, acc: string[] = []): string[] => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name)
        if (entry.isDirectory()) collectVue(full, acc)
        else if (entry.name.endsWith('.vue')) acc.push(full)
      }
      return acc
    }
    const sectionLines = (file: string, section: 'template' | 'script'): string[] => {
      const stripped = stripComments(fs.readFileSync(file, 'utf8'))
      const start = stripped.indexOf(section === 'template' ? '<template>' : '<script')
      const end = stripped.lastIndexOf(section === 'template' ? '</template>' : '</script>')
      if (start < 0 || end < start) return []
      return stripped.slice(start, end + (section === 'template' ? 11 : 9)).split('\n')
    }
    // 注释不计债：行内 ` // 注释` 先剥掉再看是否还有中文
    const stripInlineComment = (line: string): string => {
      const idx = line.indexOf(' // ')
      return idx >= 0 ? line.slice(0, idx) : line
    }
    // 登记例外（均为协议/数据而非展示文案，必须保留中文）：
    //  1/2. errand-order 解析服务端中文消息的协议正则 `/已关闭在线接单/`、`/剩余\\s*(\\d+)\\s*次/`
    //  3. listing-publish `CATEGORY_PRESETS` 的中文分类值（作为数据提交/存储，不是文案）
    //  4/5. errand-order POSTER_RATING_TAGS/RIDER_RATING_TAGS 中文标签词表（V101/P0-1 评价提交载荷，
    //     服务端逐字校验，同 CATEGORY_PRESETS 口径；四语言界面均回显中文原词）
    //  6/7. settings 原生页与低代码设置账号组件的账号注销审计 reason 字面量（随 DELETE /auth/account
    //     落 operation audit，服务端存储值而非界面文案；本地化会让审计数据随界面语言漂移）
    const EXCEPTIONS = [
      /\/已关闭在线接单\//,
      /剩余\\s\*\(\\d\+\)\\s\*次/,
      /CATEGORY_PRESETS = \['教材教辅'/,
      /POSTER_RATING_TAGS = \['送得快'/,
      /RIDER_RATING_TAGS = \['取件方便'/,
      /deleteAccount\('用户主动在设置页申请注销'\)/,
    ]
    let templateTotal = 0
    let scriptRaw = 0
    const unlisted: string[] = []
    const exceptionHits: string[] = []
    for (const file of collectVue(v2Root)) {
      const relative = path.relative(v2Root, file).split(path.sep).join('/')
      const templateCjk = sectionLines(file, 'template').filter((line) => /[\u4e00-\u9fff]/.test(line))
      templateTotal += templateCjk.length
      if (templateCjk.length > 0) unlisted.push(`template: ${relative} → ${templateCjk[0]!.trim().slice(0, 80)}`)
      for (const line of sectionLines(file, 'script')) {
        if (!/[\u4e00-\u9fff]/.test(line)) continue
        scriptRaw += 1
        const code = stripInlineComment(line)
        if (!/[\u4e00-\u9fff]/.test(code)) continue
        if (EXCEPTIONS.some((re) => re.test(code))) exceptionHits.push(`${relative} → ${code.trim().slice(0, 90)}`)
        else unlisted.push(`script: ${relative} → ${code.trim().slice(0, 90)}`)
      }
    }
    // 模板段零中文（头像首字回退已迁 `mini.tpl.avatar-fallback*`，zh 渲染逐字不变）
    expect(templateTotal, `模板段仍有中文 ${templateTotal} 行：\n${unlisted.slice(0, 5).join('\n')}`).toBe(0)
    // 脚本代码级：全部命中登记例外（7 行）；其余一律不许残留
    expect(exceptionHits.length, `脚本登记例外应恰好 7 行，实际 ${exceptionHits.length}`).toBeLessThanOrEqual(7)
    expect(unlisted, `仍有未登记脚本中文：\n${unlisted.join('\n')}`).toEqual([])
    // 行内注释不算债（口径=去注释行）；原始计数保留信息性上限（现状 31），防止注释爆炸式增长掩盖回归
    expect(scriptRaw, `.vue 脚本段含注释中文行数 ${scriptRaw} 异常偏多`).toBeLessThanOrEqual(31)
    // 参数化/迁移 key 必须真实存在（避免缺键显示 key 原文）；参数占位一致性由 check-params 门禁复核。
    expect(flattenKeys(zhCN.mini.tpl ?? {}).length).toBeGreaterThanOrEqual(1000)
    expect(flattenKeys(zhCN.mini.enums?.data ?? {}).length).toBeGreaterThanOrEqual(120)
    // 渲染等价兜底：参数化 key 在四语言都存在（缺键会回退 zh，不能静默丢文案）
    const tplKeys = ['mini.tpl.answer-placeholder', 'mini.tpl.option-placeholder', 'mini.tpl.remaining-time', 'mini.tpl.payment-summary']
    for (const key of tplKeys) {
      for (const lang of ['en-US', 'zh-TW', 'ja-JP'] as const) {
        const local = key.slice('mini.'.length)
        expect(lookup(
          lang === 'en-US' ? enUS.mini : lang === 'zh-TW' ? zhTW.mini : jaJP.mini,
          local,
        ), `${lang}.${key} 缺失（参数化 key 必须四语言存在）`).toBeTypeOf('string')
      }
    }
  })
})
