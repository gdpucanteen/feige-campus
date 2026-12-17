# ============================
# V2 写入口闸门判据（唯一实现）
#
# 判据：/etc/nginx/gate/write-enabled 存在 = 允许写入；不存在 = 冻结。
#   * 写方法（POST/PUT/PATCH/DELETE，由 http 级 map $request_method $v2_is_write 识别）
#     在冻结期返回 503 + 业务码 10007 WRITE_FROZEN；
#   * 读方法（GET/HEAD）在任何闸门状态下都放行——切换/灾备窗口仍要能查账。
#
# 被 include 的位置（每一处都必须 include，否则该入口在停写窗口里仍能写）：
#   * includes/api-gate.inc  —— 通用 /api/v2/ 与媒体字节上传
#   * nginx.conf 的 /api/v2/admin/（V86/V88/V91 的审核/禁言/退款裁决/安全配置等写动作）
#   * nginx.conf 的 auth / sms / pay 写入口
#   * nginx.conf 的 health/ready 与 actuator（只读为主，纳入以避免"漏了哪个 location"）
#   * nginx.conf 的审核通知 SSE 与 AI 流式（POST 建流仍属写方法）
# 显式豁免（刻意不 include，并有 WRITE-GATE-EXEMPT 标记）：/api/v2/callbacks/——
#   支付渠道回调必须能在停写窗口到达，详见 nginx.conf 该 location 的注释。
#
# 为什么独立成文件：2026-10-18 审计发现 admin location 从未 include 闸门判据，
#   停写窗口内管理端写动作会照常落库。把判据收成一份，新加写入口时 include 一次即可，
#   并由 scripts/v2/verify-deploy.ps1 的静态对账守住"反代到后端的 location 必须含本文件"。
#
# 注意：本文件刻意**不含 add_header**。nginx 的 add_header 继承规则是"location 里出现任意
#   add_header 就整体覆盖 server 级继承"，把 X-V2-Write-Gate 放进这里会让 admin/auth 等
#   location 静默丢掉 server 级的 nosniff/HSTS 等安全头。状态头只在 api-gate.inc 里加。
# ============================
set $v2_gate_state "open";
set $v2_gate_block "";
if (!-f /etc/nginx/gate/write-enabled) {
    set $v2_gate_state "frozen";
    set $v2_gate_block "${v2_gate_block}F";
}
if ($v2_is_write) {
    set $v2_gate_block "${v2_gate_block}W";
}
if ($v2_gate_block = "FW") {
    # 10007 = ErrorCode.WRITE_FROZEN；客户端只能退避重试，不得改写请求
    return 503 '{"code":10007,"errorCode":"WRITE_FROZEN","message":"系统冻结写入中，请稍后重试","retryable":true,"traceId":"$request_id"}';
}
