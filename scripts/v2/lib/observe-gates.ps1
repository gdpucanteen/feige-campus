<#
.SYNOPSIS
    切换观察窗口的门禁表与"单条采样 → 判定"纯函数（被 blue-green-deploy.ps1 引用）。

.DESCRIPTION
    存在的理由（台账 §29.17；2026-12-19 补充：计数器已在启动时零值预注册，tenant/payment 两条改用 sum(rate()) 聚合）：观察窗口的 6 条 PromQL 里有 4 条点名的指标
    （feige_v2_ledger_imbalance_total / feige_v2_tenant_mismatch_total / feige_v2_http_requests_total /
    feige_v2_payment_callback_signature_failure_total / feige_v2_payment_callback_received_total /
    feige_v2_cursor_decode_failure_total）在应用侧**没有发射点**（对账见
    scripts/v2/check-metric-emission.mjs）。查不存在的指标返回**空向量**，
    而 blue-green-deploy.ps1 旧实现把"拿不到值"与"值没越界"走同一条路（$value 保持 NaN ⇒
    永不越界）⇒ 4 条门禁永远不会拦，README 却写着"任一越界立即关写入口"。

    这里把判定收成一个可单测的纯函数，三态而不是两态：
      PASS    取到样本且未越界
      FAIL    取到样本且越界
      NODATA  Prometheus 不可达 / 响应解析不了 / 结果为空向量（= 无法判定，**不是通过**）

    自证：powershell -File scripts/v2/lib/observe-gates.ps1 -SelfTest
.PARAMETER SelfTest
    跑内联样本断言三态判定，退出码非 0 表示本文件不可信。
#>
[CmdletBinding()]
param(
    [switch] $SelfTest
)

# 与调用方一致：blue-green-deploy.ps1 开着 Set-StrictMode 2.0（引用不存在的属性会抛）。
# 这里也开着，自证才覆盖到真实运行时的形状，而不是"单独跑很绿、被引用即炸"。
Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'

# 门禁表：Metric 列给自检与 check-metric-emission.mjs 用；Query 是真发的 PromQL。
$script:V2ObservationGates = @(
    @{ Name = '账本不平(5m 增量)'; Metric = 'feige_v2_ledger_imbalance_total';
       Query = 'sum(increase(feige_v2_ledger_imbalance_total[5m]))'; Max = 0 },
    @{ Name = 'outbox 最老未投递(秒)'; Metric = 'feige_v2_outbox_oldest_pending_seconds';
       Query = 'max(feige_v2_outbox_oldest_pending_seconds)'; Max = 300 },
    @{ Name = 'TENANT_MISMATCH 命中率'; Metric = 'feige_v2_tenant_mismatch_total';
       Query = 'sum(rate(feige_v2_tenant_mismatch_total[5m])) / clamp_min(sum(rate(feige_v2_http_requests_total[5m])),1)'; Max = 0.02 },
    @{ Name = '回调验签失败率'; Metric = 'feige_v2_payment_callback_signature_failure_total';
       Query = 'sum(rate(feige_v2_payment_callback_signature_failure_total[5m])) / clamp_min(sum(rate(feige_v2_payment_callback_received_total[5m])),1)'; Max = 0.01 },
    @{ Name = '死信新增(10m)'; Metric = 'feige_v2_dead_letter_total';
       Query = 'sum(increase(feige_v2_dead_letter_total[10m]))'; Max = 0 },
    @{ Name = '游标解码失败速率'; Metric = 'feige_v2_cursor_decode_failure_total';
       Query = 'sum(rate(feige_v2_cursor_decode_failure_total[5m]))'; Max = 1 }
)

<#
.SYNOPSIS
    一条 PromQL 即时查询的响应 → 三态判定。
.DESCRIPTION
    刻意不抛异常、不读环境：所有输入都由调用方给，才能被 -SelfTest 真跑一遍。
.PARAMETER StatusCode
    HTTP 状态码（字符串或数字都接受）。
.PARAMETER Body
    响应体文本。
.PARAMETER Max
    阈值；采样值严格大于它即 FAIL。
#>
function Resolve-V2ObservationSample {
    [CmdletBinding()]
    param(
        $StatusCode,
        [string] $Body,
        [double] $Max
    )
    if ("$StatusCode" -ne '200') {
        return [pscustomobject]@{ Verdict = 'NODATA'; Value = $null
            Reason = "Prometheus HTTP $StatusCode，取不到判定依据" }
    }
    $parsed = $null
    try { $parsed = $Body | ConvertFrom-Json } catch {
        return [pscustomobject]@{ Verdict = 'NODATA'; Value = $null; Reason = '响应不是合法 JSON' }
    }
    # 逐层按"属性存在吗"取，不按"属性值是什么"取：调用方（blue-green-deploy.ps1）开着
    # Set-StrictMode 2.0，引用不存在的属性会直接抛，而不是安静返回 $null。
    $data = $null
    if ($null -ne $parsed) {
        $prop = $parsed.PSObject.Properties['data']
        if ($null -ne $prop) { $data = $prop.Value }
    }
    $result = $null
    if ($null -ne $data) {
        $prop = $data.PSObject.Properties['result']
        if ($null -ne $prop) { $result = $prop.Value }
    }
    if ($null -eq $result -or @($result).Count -eq 0) {
        # 这一支就是旧实现静默放行的那条路：查不存在的指标 ⇒ 空向量 ⇒ 曾经等于"通过"
        return [pscustomobject]@{ Verdict = 'NODATA'; Value = $null
            Reason = '空向量：该 PromQL 没有样本（多半是指标没有发射点，见 check-metric-emission.mjs）' }
    }
    $raw = $null
    try { $raw = @($result)[0].value[1] } catch {
        return [pscustomobject]@{ Verdict = 'NODATA'; Value = $null; Reason = 'result[0].value 形状不认识' }
    }
    $value = 0.0
    if (-not [double]::TryParse("$raw", [ref] $value)) {
        return [pscustomobject]@{ Verdict = 'NODATA'; Value = $null; Reason = "采样值不是数字：'$raw'" }
    }
    if ([double]::IsNaN($value) -or [double]::IsInfinity($value)) {
        # 空区间 / 0÷0 会返回 NaN 或 ±Inf；把它们当成"没越界"放行，正是这次要修的那类错
        return [pscustomobject]@{ Verdict = 'NODATA'; Value = $null; Reason = "采样值是 $raw：不是可用读数" }
    }
    if ($value -gt $Max) {
        return [pscustomobject]@{ Verdict = 'FAIL'; Value = $value; Reason = "$value > $Max" }
    }
    return [pscustomobject]@{ Verdict = 'PASS'; Value = $value; Reason = "$value <= $Max" }
}

if ($SelfTest) {
    $samples = @(
        @{ Id = 'PASS 未越界'; Call = @{ StatusCode = 200; Max = 0
                Body = '{"status":"success","data":{"result":[{"value":[1700000000,"0"]}]}}' }; Expect = 'PASS' },
        @{ Id = 'FAIL 越界'; Call = @{ StatusCode = 200; Max = 0
                Body = '{"status":"success","data":{"result":[{"value":[1700000000,"3"]}]}}' }; Expect = 'FAIL' },
        @{ Id = 'NODATA 空向量（不存在的指标走这条）'; Call = @{ StatusCode = 200; Max = 0
                Body = '{"status":"success","data":{"result":[]}}' }; Expect = 'NODATA' },
        @{ Id = 'NODATA result 缺失'; Call = @{ StatusCode = 200; Max = 0
                Body = '{"status":"success","data":{}}' }; Expect = 'NODATA' },
        @{ Id = 'NODATA 响应不是 JSON'; Call = @{ StatusCode = 200; Max = 0
                Body = '<html>502 Bad Gateway</html>' }; Expect = 'NODATA' },
        @{ Id = 'NODATA Prometheus 不可达'; Call = @{ StatusCode = 503; Max = 0
                Body = '' }; Expect = 'NODATA' },
        @{ Id = 'NODATA 值是 NaN（Prometheus 对空区间会返回 "NaN"）'; Call = @{ StatusCode = 200; Max = 0
                Body = '{"status":"success","data":{"result":[{"value":[1700000000,"NaN"]}]}}' }; Expect = 'NODATA' },
        @{ Id = 'NODATA result 有元素但缺 value 属性（StrictMode 2.0 下会抛，必须被吞成 NODATA）';
            Call = @{ StatusCode = 200; Max = 0
                Body = '{"status":"success","data":{"result":[{"metric":{"__name__":"x"}}]}}' }; Expect = 'NODATA' }
    )
    $bad = 0
    foreach ($s in $samples) {
        $call = $s.Call
        $r = Resolve-V2ObservationSample @call
        $ok = ($r.Verdict -eq $s.Expect)
        if (-not $ok) { $bad += 1 }
        $mark = '✗'
        if ($ok) { $mark = '✓' }
        Write-Output ('{0} {1} → {2}（期望 {3}） {4}' -f $mark, $s.Id, $r.Verdict, $s.Expect, $r.Reason)
    }
    Write-Output ("门禁表 {0} 条：{1}" -f $script:V2ObservationGates.Count,
        (($script:V2ObservationGates | ForEach-Object { $_.Metric }) -join ', '))
    if ($bad -gt 0) { Write-Error "自证失败 $bad 项：判定函数不可信"; exit 1 }
    Write-Output ('observe-gates 自证通过（{0} 条样本，含"空向量不等于通过"这条主判据）' -f $samples.Count)
    exit 0
}
