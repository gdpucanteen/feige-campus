/**
 * D-FA-084：ja-JP admin.json 缺失 136 键翻译——按 zh-CN 源值逐条日文化。
 * 翻译风格对齐既有 ja-JP 条目（です/ます体、片假名术语）。
 * 用法：node scripts/translate-ja-missing.cjs（在 packages/i18n 目录下）
 */
const fs = require('fs');
const path = require('path');

const zhAdmin = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'src', 'locales', 'zh-CN', 'admin.json'), 'utf8'));
const jaAdminPath = path.join(__dirname, '..', 'src', 'locales', 'ja-JP', 'admin.json');
const jaAdmin = JSON.parse(fs.readFileSync(jaAdminPath, 'utf8'));

// 日文翻译表：key → 日文值（与 zh-CN 源一一对应）
const JA = {
  accessPolicy: {
    title: 'アクセスポリシー（V2）',
    schoolPlaceholder: '学校（テナント）ID、例：101',
    loadButton: 'ポリシー読込',
    loadHint: 'ポリシーの読取/保存の可視範囲はサーバー側で裁定されます：権限超過時は 403/404 が返され、このページではエラーメッセージをそのまま表示します。',
    defaultSchool: 'デフォルトはあなたの所属学校：',
    notLoaded: 'ポリシー未読込：学校（テナント）ID を入力して読み込んでください',
    labelPolicyVersion: 'ポリシーバージョン（楽観ロック）',
    labelUpdatedAt: '最終変更日時',
    labelUpdatedBy: '最終変更者',
    labelMode: 'アクセスモード',
    mode_OFF: 'OFF：制限なし',
    mode_VERIFIED_ONLY: 'VERIFIED_ONLY：認証済み学生のみ',
    mode_VERIFIED_SAME_SCHOOL: 'VERIFIED_SAME_SCHOOL：同校認証済み学生のみ',
    labelAnonymousPublish: '匿名投稿を許可',
    labelExternalViewer: '未認証校友による PUBLIC コンテンツの閲覧を許可',
    labelVerificationGate: '学生認証ゲート（読取専用）',
    gateOn: 'オン',
    gateOff: 'オフ',
    reloadButton: '読込済みバージョンに戻す',
    saveButton: 'ポリシー保存',
    optimisticNote: '保存時は読込済みの policyVersion を expectedVersion（楽観ロック）として使用します。バージョンが古い場合 409 が返され、このページは自動的に再読込されます。直前の変更は反映されません。',
    saveSuccess: 'ポリシーを保存しました。新バージョン {version}'
  },
  contentReview: {
    title: 'コンテンツ審査（V2）',
    reviewOnly: '審査キューのみ表示',
    tenantNote: 'テナントコンテキストは V2 セッションから取得され、このページは schoolId を送信しません。クロースクールの可視性はサーバー側 viewScope で決定され、リストにはサーバーが返した tenantId / tenantName のみ表示されます。',
    empty: '表示可能な範囲にコンテンツがありません',
    colId: 'コンテンツ ID',
    colKind: '種別',
    colAuthor: '投稿者',
    colVerification: '認証',
    colReported: '通報済み',
    colSubmittedAt: '審査提出日時',
    noAction: '利用可能な操作なし',
    dialogContent: 'コンテンツ',
    dialogSubmitted: '提出済み',
    labelReason: '審査コメント（必須、監査ログに記録）',
    reasonPlaceholder: '2〜500 文字：根拠と証拠番号',
    notifyConsumed: 'サーバーで消費済み',
    dialogNote: 'このコメントは実装後に実際のトグルに置き換える必要があります。承認/拒否は審査フローに記録され、その他の 6 つのアクションはコンテンツドメインのガバナンスマイグレーションを経由します。',
    confirmAction: '実行確認',
    approve: '承認',
    reject: '却下',
    viewBody: '全文を見る',
    bodyDrawer: 'コンテンツ本文（審査ビュー）',
    noTitle: '（タイトルなし）'
  },
  dashboard: {
    title: 'ダッシュボード（V2）',
    rangeOption: '過去 {n} 日間',
    labelGeneratedAt: '生成日時',
    labelScope: '集計範囲',
    labelRangeDays: '集計期間',
    scopeCurrentTenant: '自校スコープ',
    scopePlatform: 'プラットフォームスコープ',
    truncated: 'サーバー側でクロースクール詳細が切り詰められたとの通知：現在の表示は全量ではありません',
    tenantsTitle: '分校別統計',
    colTenantName: '学校名',
    cardPublishedContent: '公開済みコンテンツ',
    cardNewContent: '新規コンテンツ',
    cardActiveUsers: 'アクティブユーザー',
    cardNewVerifications: '新規学生認証',
    cardOrders: '注文数',
    cardGmv: 'GMV',
    cardRefund: '返金額'
  },
  forumSettings: {
    title: 'フォーラム設定（V2）',
    version: '設定バージョン',
    restartNote: '保存後はサービスの再起動が必要です（実行時パラメータはアセンブリ時に読込）',
    groupSocial: 'コメント / 通報 / ダイレクトメッセージ',
    groupContent: 'コンテンツ / キャッシュ / 検索',
    commentPageSize: 'トップレベルコメントのページサイズ',
    replyPageSize: '返信コメントのページサイズ',
    foldThreshold: '自動折りたたみしきい値（重複排除後の通報者数）',
    revokeWindow: 'ダイレクトメッセージ取り消しウィンドウ',
    flushBatch: 'オフライン再送のバッチサイズ',
    maxFolders: 'お気に入りフォルダ上限数',
    defaultPageSize: 'フィード/ホームのデフォルトページサイズ',
    maxPageSize: '1 ページあたりのハード上限',
    cacheTtl: '詳細キャッシュ TTL',
    listCacheTtl: 'リストキャッシュ TTL',
    excerpt: '検索/通知の要約長',
    shareTtl: 'シェアトークン有効期限',
    detailCommentPageSize: '詳細ページ埋め込みコメントのページサイズ',
    labelReason: '変更理由（必須、変更履歴に記録）',
    reasonPlaceholder: '2〜200 文字：今回の変更根拠',
    reasonTooShort: '変更理由は 2 文字以上必要です',
    noChanges: '変更がためないため保存の必要はありません',
    save: '設定を保存',
    saved: '保存しました'
  },
  reportReview: {
    title: '通報裁定（V2）',
    tenantNote: 'キューは裁定待ちの通報（保留中 + 折りたたみ済み）のみを保持します。過去の裁定は監査ログで REPORT_UPHELD / REPORT_REJECTED として検索できます。誤報の却下は折りたたまれたコメントの解除（折りたたみ解除の唯一の経路）と連動します。',
    empty: 'この学校には裁定待ちの通報がありません',
    colId: '通報 ID',
    colTarget: '通報対象',
    colReporter: '通報者',
    colReason: '通報理由',
    colDetail: '通報詳細',
    colCreatedAt: '通報日時',
    reject: '却下（折りたたみ解除）',
    uphold: '認定成立',
    dialogReport: '通報',
    dialogTarget: '対象',
    rejectWarn: '却下すると直ちに当該対象の通報折りたたみが解除され（コメントが再び表示されます）、これが誤報であることを確認してください。',
    labelReason: '裁定理由（必須、監査ログに記録）',
    reasonPlaceholder: '2〜500 文字：裁定根拠と証拠番号',
    reasonTooShort: '裁定理由は 2 文字以上必要です（監査ログに記録）',
    reasonTooLong: '裁定理由は最大 500 文字です',
    confirmDecision: '裁定確認',
    decided: '裁定済み',
    targetDrawer: '通報対象プレビュー',
    targetComment: '通報されたコメント（本文は裁定者に表示）',
    targetContent: '掲載コンテンツ（クリックで本文と画像を確認）',
    auditPrefix: '監査',
    auditMissing: '監査ログ ID 未紐付け（管理画面監査マトリクス未接続）'
  },
  security: {
    passwordTitle: 'パスワード変更',
    passwordNote: '現在のパスワードを確認後に再設定します：passwordVersion が +1 され、古いアクセストークンは即時失効。現在のセッションはデフォルトで保持され、他デバイスのセッションはサーバー結果に応じて取り消されます。',
    labelCurrentPassword: '現在のパスワード',
    labelNewPassword: '新しいパスワード',
    labelConfirmPassword: '新しいパスワード（確認）',
    passwordPlaceholder: '8〜72 文字（契約境界）',
    passwordChangeButton: 'パスワード変更',
    passwordLength: '新パスワードは 8〜72 文字の範囲で入力してください（契約 minLength/maxLength）',
    passwordMismatch: '入力した新パスワードが一致しません',
    changeSuccess: 'パスワードを更新しました（passwordVersion {version}）',
    changeEffect: 'パスワード変更により他セッション {revoked} 件を取り消しました。現在のセッションは{kept}',
    keptTrue: '保持されています',
    keptFalse: 'ログアウトされました',
    mfaTitle: '多要素認証（TOTP）',
    mfaNote: 'サーバーは現在 TOTP のみ対応しています：SMS チャネル未設定（呼び出しは常に 503 CAPABILITY_NOT_CONFIGURED）。このため SMS エントリはこのページにありません。',
    mfaStartButton: 'TOTP 登録開始',
    mfaProvisioningLabel: 'TOTP 登録 URI（認証アプリに設定）',
    mfaProvisioningNote: 'この URI は登録期間中のみ有効です：verify 確認（または放棄）後に失効します。',
    mfaExpiresLabel: 'チャレンジ有効期限',
    mfaCodeLabel: '認証コード',
    mfaCodePlaceholder: '認証アプリの現在の 6 桁数字',
    mfaCodeHint: '認証コードは 4〜16 文字の英数字/ハイフン（契約 pattern）。同一コードは 30 秒ウィンドウ内で 1 回のみ使用可能。',
    mfaVerifyButton: '登録確認',
    mfaDiscardButton: '本次の登録を破棄',
    mfaVerified: '登録確認済み（verified=true）',
    mfaNotVerified: 'サーバーが verified=false を返しました：登録未完了のため再発行してください',
    recoveryCodesLabel: 'リカバリーコード（今回のみ表示、大切に保管してください）',
    sessionsTitle: 'デバイスセッション',
    sessionsEmpty: 'このアカウントにはデバイスセッションがありません',
    colDevice: 'デバイス',
    colClientVersion: 'クライアントバージョン',
    colIp: '送信元 IP（マスキング済み）',
    colStatus: 'ステータス',
    colCurrent: '現在',
    currentTag: 'このデバイス',
    colCreatedAt: '作成日時',
    colLastSeen: '最終アクティビティ',
    status_ACTIVE: 'アクティブ',
    status_REVOKED: '取り消し済み',
    status_EXPIRED: '期限切れ',
    revokeButton: '強制ログアウト',
    revokeConfirmTitle: 'このデバイスセッションを取り消しますか？',
    revokeConfirmText: '取り消すとこのデバイス上のトークンは直ちに失効します。',
    revokeCurrentWarning: 'これは現在のセッションです：取り消すとログアウトされます。',
    revokeSuccess: 'セッションを取り消しました'
  }
};

// 合入 jaAdmin
let merged = 0;
for (const [section, values] of Object.entries(JA)) {
  if (!jaAdmin.admin) jaAdmin.admin = {};
  if (!jaAdmin.admin.v2) jaAdmin.admin.v2 = {};
  if (!jaAdmin.admin.v2[section]) jaAdmin.admin.v2[section] = {};
  for (const [key, value] of Object.entries(values)) {
    if (jaAdmin.admin.v2[section][key] === undefined) {
      jaAdmin.admin.v2[section][key] = value;
      merged++;
    }
  }
}

fs.writeFileSync(jaAdminPath, JSON.stringify(jaAdmin, null, 2) + '\n', 'utf8');
console.log(`ja-JP admin.json: ${merged} 键追加完了`);
