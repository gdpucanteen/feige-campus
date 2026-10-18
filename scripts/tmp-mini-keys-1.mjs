import { readFileSync, writeFileSync } from 'node:fs'

const ROOT = 'C:/Users/Admin/WorkBuddy/Worktrees/feige-campus/codex-lowcode-platform-foundation-9b47695b'

const data = {
  'zh-CN': {
    social: { follows: {
      tabFollowing: '关注', tabFollowers: '粉丝', emptyFollowing: '还没有关注任何人', emptyFollowers: '还没有粉丝',
      processing: '处理中…', followed: '已关注', loadingMore: '正在加载更多…', loadMore: '加载更多',
      noMore: '没有更多了', tapRetry: '点击重试',
    } },
    content: { topics: {
      title: '话题', loading: '正在加载话题…', empty: '还没有话题', emptyCopy: '话题由学校运营创建，稍后再来看看。',
      contentCount: '{n} 条内容', loadingMore: '正在加载更多…', tapRetry: '点击重试', loadMore: '加载更多', noMore: '已经到底了',
    } },
    trade: { membership: {
      activeTitle: '{plan}会员生效中', validUntil: '有效期至 {date}', noActive: '当前无生效会员',
      noActiveHint: '会员提供更高在线商品额度与权益，到期不静默删除商品。',
      expiryTitle: '到期影响预览', expiryQuota: '会员到期后免费额度 {quota} 件，当前在线 {online} 件',
      expiryKeepAll: '超额商品将全部保留（停止新增发布，不静默删除）。',
      expiryDelist: '到期后按策略从旧到新下架 {n} 件（交易占用除外）。',
      creditTitle: '二手信用分', noEnoughData: '暂无足够交易数据', plansSection: '会员套餐',
      planMeta: '时长 {days} 天 · 在线额度 +{bonus} 件', purchasing: '创建支付中…', buyNow: '立即购买',
    } },
  },
  'zh-TW': {
    social: { follows: {
      tabFollowing: '關注', tabFollowers: '粉絲', emptyFollowing: '還沒有關注任何人', emptyFollowers: '還沒有粉絲',
      processing: '處理中…', followed: '已關注', loadingMore: '正在載入更多…', loadMore: '載入更多',
      noMore: '沒有更多了', tapRetry: '點擊重試',
    } },
    content: { topics: {
      title: '話題', loading: '正在載入話題…', empty: '還沒有話題', emptyCopy: '話題由學校營運建立，稍後再來看看。',
      contentCount: '{n} 則內容', loadingMore: '正在載入更多…', tapRetry: '點擊重試', loadMore: '載入更多', noMore: '已經到底了',
    } },
    trade: { membership: {
      activeTitle: '{plan}會員生效中', validUntil: '有效期至 {date}', noActive: '目前無生效會員',
      noActiveHint: '會員提供更高線上商品額度與權益，到期不靜默刪除商品。',
      expiryTitle: '到期影響預覽', expiryQuota: '會員到期後免費額度 {quota} 件，目前線上 {online} 件',
      expiryKeepAll: '超額商品將全部保留（停止新增發布，不靜默刪除）。',
      expiryDelist: '到期後按策略從舊到新下架 {n} 件（交易占用除外）。',
      creditTitle: '二手信用分', noEnoughData: '暫無足夠交易數據', plansSection: '會員套餐',
      planMeta: '時長 {days} 天 · 線上額度 +{bonus} 件', purchasing: '建立支付中…', buyNow: '立即購買',
    } },
  },
  'en-US': {
    social: { follows: {
      tabFollowing: 'Following', tabFollowers: 'Followers', emptyFollowing: 'Not following anyone yet', emptyFollowers: 'No followers yet',
      processing: 'Processing…', followed: 'Following', loadingMore: 'Loading more…', loadMore: 'Load more',
      noMore: 'No more items', tapRetry: 'Tap to retry',
    } },
    content: { topics: {
      title: 'Topics', loading: 'Loading topics…', empty: 'No topics yet', emptyCopy: 'Topics are created by campus operations; check back later.',
      contentCount: '{n} posts', loadingMore: 'Loading more…', tapRetry: 'Tap to retry', loadMore: 'Load more', noMore: 'You have reached the end',
    } },
    trade: { membership: {
      activeTitle: '{plan} membership active', validUntil: 'Valid until {date}', noActive: 'No active membership',
      noActiveHint: 'Membership offers a higher online listing quota and benefits; expired items are never silently deleted.',
      expiryTitle: 'Expiry impact preview', expiryQuota: 'After expiry the free quota is {quota} items; currently {online} online',
      expiryKeepAll: 'All over-quota items are kept (new publishing stops; nothing is silently deleted).',
      expiryDelist: 'After expiry, {n} items will be delisted oldest-first per policy (items locked in trades excluded).',
      creditTitle: 'Secondhand credit score', noEnoughData: 'Not enough trade data yet', plansSection: 'Membership plans',
      planMeta: 'Duration {days} days · online quota +{bonus} items', purchasing: 'Creating payment…', buyNow: 'Buy now',
    } },
  },
  'ja-JP': {
    social: { follows: {
      tabFollowing: 'フォロー中', tabFollowers: 'フォロワー', emptyFollowing: 'まだ誰もフォローしていません', emptyFollowers: 'フォロワーはまだいません',
      processing: '処理中…', followed: 'フォロー中', loadingMore: 'さらに読み込み中…', loadMore: 'さらに読み込む',
      noMore: 'これ以上ありません', tapRetry: 'タップで再試行',
    } },
    content: { topics: {
      title: '話題', loading: '話題を読み込み中…', empty: '話題はまだありません', emptyCopy: '話題は学校運営が作成します。後でもう一度ご確認ください。',
      contentCount: '{n} 件のコンテンツ', loadingMore: 'さらに読み込み中…', tapRetry: 'タップで再試行', loadMore: 'さらに読み込む', noMore: '最後まで表示しました',
    } },
    trade: { membership: {
      activeTitle: '{plan}会員が有効です', validUntil: '有効期限 {date}', noActive: '現在有効な会員はありません',
      noActiveHint: '会員はより多くのオンライン商品枠と特典を提供します。期限切れでも商品は無断削除されません。',
      expiryTitle: '期限切れの影響プレビュー', expiryQuota: '期限切れ後の無料枠は {quota} 件、現在オンライン {online} 件',
      expiryKeepAll: '超過分の商品はすべて保持されます（新規公開は停止、無断削除はしません）。',
      expiryDelist: '期限切れ後、方針に従い古い順に {n} 件を取下げます（取引中の分は除く）。',
      creditTitle: '二手信用スコア', noEnoughData: '取引データがまだ不足', plansSection: '会員プラン',
      planMeta: '期間 {days} 日 · オンライン枠 +{bonus} 件', purchasing: '支払いを作成中…', buyNow: '今すぐ購入',
    } },
  },
}

for (const [lang, groups] of Object.entries(data)) {
  for (const [moduleName, ns] of Object.entries(groups)) {
    const file = `${ROOT}/packages/i18n/src/locales/${lang}/${moduleName}.json`
    const doc = JSON.parse(readFileSync(file, 'utf8'))
    for (const [key, vals] of Object.entries(ns)) {
      doc[moduleName] = doc[moduleName] || {}
      doc[moduleName][key] = vals
    }
    writeFileSync(file, JSON.stringify(doc, null, 2).replace(/\n/g, '\r\n') + '\r\n', 'utf8')
  }
  console.log(`${lang}: follows/topics/membership keys added`)
}
console.log('done')
