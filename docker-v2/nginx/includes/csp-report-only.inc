# =====================================================================================
# Content-Security-Policy-Report-Only（R-13 / 审计单元4 F1）
#
# 现状（旧行为）：docker-v2 的 H5 静态站只下发 nosniff / X-Frame-Options / Referrer-Policy /
# Permissions-Policy，没有任何 CSP —— XSS 缓解缺一层。因为 H5 端把 access token 存放在
# 浏览器存储中，注入脚本可以直接读走令牌，CSP 对这类攻击是独立于"服务端输出转义"的第二道防线。
#
# 本轮先下发 **Report-Only**（只上报不阻断），观察期判据：
#   1) 浏览器 DevTools 的 CSP 违规报告清零（或只剩已知的第三方/内联例外）；
#   2) 若有 Sentry：把 report-uri / report-to 接到 Sentry CSP 端点（下方占位），
#      在 Sentry 里按 "csp" 标签统计违规来源 URL；
#   3) 观察期 ≥ 一个完整发版周期，且无功能性白屏/资源加载失败。
# 满足后把头部名改为 `Content-Security-Policy`（enforce），并把 script/style 的
# 'unsafe-inline' 逐项收掉；enforce 前不得直接删除本 include。
#
# 为什么 connect-src 允许 https: 通配 + Sentry 占位：
#   - H5 同源 API 与媒体下载都走 'self'（同源 /api/v2）；
#   - 预签名对象存储直传的 host 随 OSS_ENDPOINT 环境而变化，无法在静态 conf 里穷举；
#   - 如果接入 Sentry，上报域名是部署期决定的（占位 sentry.example.invalid），
#     生产接入时替换为真实 ingest 域名，或改成 'self' 由同源反代转发。
# =====================================================================================
add_header Content-Security-Policy-Report-Only "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: https:; font-src 'self' data:; connect-src 'self' blob: https: https://sentry.example.invalid; media-src 'self' blob: https:; worker-src 'self' blob:; frame-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'" always;
# 观察期可选上报端点（当前后端没有接收路径，先注释；接入 Sentry 或自建 collector 后启用）：
# add_header Reporting-Endpoints 'csp-endpoint="https://sentry.example.invalid/api/csp-report"' always;
