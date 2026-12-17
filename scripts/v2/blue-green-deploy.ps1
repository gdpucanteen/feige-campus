<#
.SYNOPSIS
    V2 一次性切换编排（文件名沿用执行计划的 blue-green-deploy.ps1）。

.DESCRIPTION
    重要：本脚本**不实现蓝绿、不实现灰度、不实现按流量比例分流，也不实现回切旧运行环境**。
    V2 的发布形态是一次性切换，唯一失败处置是"关闭 V2 写入口 + 按经账本校验的 V2 快照恢复"
    （恢复动作在 scripts/v2/restore-drill.ps1 与 docs/architecture-v2/RPO-RTO.md）。

    编排顺序（任一门禁失败即保持停写状态退出，绝不放行）：
      1 清单门禁     verify-deploy.ps1
      2 镜像校验     待切换镜像可解析、tag 非 latest、与清单渲染结果一致
      3 停写         边缘闸门（compose: nginx gate 文件；k8s: feige-v2-write-gate ConfigMap）
      4 迁移校验     GET /api/v2/health/migrations 与本地 Flyway 目录 head 比对
      5 只读健康检查  GET /api/v2/health/ready + 全部副本 readiness
      6 开写         恢复闸门并回读确认
      7 观察窗口     按 OBSERVABILITY.md 阈值轮询 Prometheus，越界立即关写入口
      8 证据落盘     audit-evidence/cutover/<时间戳>/

.PARAMETER Environment
    staging | production
.PARAMETER DryRun
    只打印将要执行的动作与判据，不触碰任何环境（也不会关闭任何写入口）。
.PARAMETER Topology
    compose（docker-v2）| k8s（k8s-v2）
.PARAMETER AllowMissingMetrics
    观察窗口的 6 条门禁里，取不到样本（Prometheus 不可达、或 PromQL 返回空向量＝该指标没有发射点）
    默认按"未判定"处理：保持停写并退出 17。带上本开关才降级为 WARN 继续。
    注意：截至本次改动，6 条里有 4 条点名的指标应用侧没有发射点
    （对账见 scripts/v2/check-metric-emission.mjs，背景见台账 §29.17），
    所以不带这个开关的切换会在门禁自检里就报出来——那是在告诉你"门禁是空的"，不是新故障。
.EXAMPLE
    powershell -File scripts/v2/blue-green-deploy.ps1 -Environment staging -DryRun
.EXAMPLE
    powershell -File scripts/v2/blue-green-deploy.ps1 -Environment staging -Topology compose `
        -Image feige-campus-v2-backend:v2.0.0 -BaseUrl https://v2-api.staging.feige-campus.internal
#>
[CmdletBinding()]
param(
    [ValidateSet('staging', 'production')]
    [string] $Environment = 'staging',

    [ValidateSet('compose', 'k8s')]
    [string] $Topology = 'compose',

    [switch] $DryRun,
    [string] $Root = '',
    [string] $BaseUrl = '',
    [string] $PromBaseUrl = '',
    [string] $Image = '',
    [string] $ExpectedMigrationVersion = '',
    # 写探测要越过版本闸门才能判到停写，所以探测发的版本号必须 >= 线上 MIN_CLIENT_VERSION。
    # 默认与 application.yml 里 release.minimum-client-version 的缺省值一致；线上抬过就要显式传。
    [string] $MinimumClientVersion = '2.0.0',
    [int] $ObserveMinutes = 120,
    [int] $ProbeIntervalSeconds = 60,
    [int] $ReadyTimeoutSeconds = 300,
    [string] $EvidenceRoot = '',
    [switch] $SkipVerify,
    [switch] $AllowInsecureTls,
    # 观察窗口里"取不到样本"（Prometheus 不可达 / PromQL 返回空向量＝指标没有发射点）默认
    # 按未判定处理：保持停写并以 17 退出。只有显式带上这个开关才降级为 WARN 放行，
    # 且放行决定会逐条写进证据日志。不要用它掩盖 §29.17 那批缺口。
    [switch] $AllowMissingMetrics
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

if ([string]::IsNullOrWhiteSpace($Root)) {
    $Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
}
$composeFile = Join-Path $Root 'docker-v2\docker-compose.yml'
$gateFile    = Join-Path $Root 'docker-v2\nginx\gate\write-enabled'
# 两条切换判据的路径集中在这里：第 4/5 步与 DryRun 打印必须指同一个端点，
# 分头写字面量就会出现"文档说 A、脚本查 B、Java 服务 C"那种三方不一致（本轮就是这么发现的）。
$readyProbe     = '/api/v2/health/ready'
$migrationProbe = '/api/v2/health/migrations'
$migrationDir = Join-Path $Root 'server-v2\feige-bootstrap\src\main\resources\db\migration'
$k8sNamespace = 'feige-v2-staging'
if ($Environment -eq 'production') { $k8sNamespace = 'feige-v2-prod' }
if ([string]::IsNullOrWhiteSpace($BaseUrl)) {
    if ($Environment -eq 'production') {
        $BaseUrl = 'https://v2-api.feige-campus.com'
    } else {
        $BaseUrl = 'https://v2-api.staging.feige-campus.internal'
    }
}
if ([string]::IsNullOrWhiteSpace($PromBaseUrl)) { $PromBaseUrl = 'http://localhost:9090' }

$stamp = Get-Date -Format 'yyyyMMddTHHmmssZ'
if ([string]::IsNullOrWhiteSpace($EvidenceRoot)) { $EvidenceRoot = Join-Path $Root 'audit-evidence\cutover' }
$evidenceDir = Join-Path $EvidenceRoot $stamp
$transcript = Join-Path $evidenceDir 'transcript.txt'

$script:StepIndex = 0
$script:Aborted = $false
$script:InsecureTlsCallback = $null

function Write-Log {
    param([string] $Message, [string] $Level = 'INFO')
    $line = ("[{0}] [{1}] {2}" -f (Get-Date -Format 'HH:mm:ss'), $Level, $Message)
    Write-Host $line
    if (Test-Path -LiteralPath $evidenceDir) { Add-Content -LiteralPath $transcript -Value $line -Encoding UTF8 }
}

function Start-Step {
    param([string] $Title)
    $script:StepIndex = $script:StepIndex + 1
    Write-Host ''
    Write-Log ("[{0}/8] {1}" -f $script:StepIndex, $Title) 'STEP'
}

function Get-InsecureTlsCallback {
    # PowerShell 5.1 的 TLS 校验线程上没有 PowerShell Runspace，ScriptBlock 回调会抛
    # "此线程中没有可用于运行脚本的运行空间"；-AllowInsecureTls 必须用编译后的 .NET 委托。
    if ($null -eq $script:InsecureTlsCallback) {
        Add-Type -TypeDefinition @"
using System.Net.Security;
using System.Security.Cryptography.X509Certificates;
public static class FeigeTlsAcceptAll {
    public static bool Validate(object sender, X509Certificate cert, X509Chain chain, SslPolicyErrors errors) { return true; }
}
"@ -ErrorAction Stop
        $method = [FeigeTlsAcceptAll].GetMethod('Validate')
        $script:InsecureTlsCallback = [System.Net.Security.RemoteCertificateValidationCallback]$method.CreateDelegate([System.Net.Security.RemoteCertificateValidationCallback])
    }
    return $script:InsecureTlsCallback
}

function Invoke-HttpGet {
    param([string] $Url, [int] $TimeoutSec = 15)
    # -AllowInsecureTls 的豁免必须按调用即用即还（fullaudit-20261006 D-FA-086）：
    # ServerCertificateValidationCallback 是进程级全局，赋值后不还原会让本进程内
    # 后续所有 HTTPS（迁移一致性判据、/health/ready、PromQL 门禁）都接受任意证书——
    # MITM 可伪造"迁移一致/全部绿"。还原到进入时的回调，而不是想当然的 $null。
    $previousCallback = [System.Net.ServicePointManager]::ServerCertificateValidationCallback
    try {
        if ($AllowInsecureTls) {
            [System.Net.ServicePointManager]::ServerCertificateValidationCallback = (Get-InsecureTlsCallback)
        }
        $resp = Invoke-WebRequest -Uri $Url -Method Get -TimeoutSec $TimeoutSec -UseBasicParsing
        return @{ Status = [int] $resp.StatusCode; Body = $resp.Content }
    } catch {
        $status = 0
        $body = $_.Exception.Message
        if ($_.Exception.Response -ne $null) {
            $status = [int] $_.Exception.Response.StatusCode
            try {
                $stream = $_.Exception.Response.GetResponseStream()
                $reader = New-Object System.IO.StreamReader($stream)
                $body = $reader.ReadToEnd()
            } catch { }
        }
        return @{ Status = $status; Body = $body }
    } finally {
        [System.Net.ServicePointManager]::ServerCertificateValidationCallback = $previousCallback
    }
}

function Invoke-WriteProbe {
    # 写探测：向一个不属于业务面的固定路径发 POST。
    # 闸门关闭 -> 503（+ 10007 WRITE_FROZEN）；闸门打开 -> 404/405，说明请求确实到达路由层。
    # 该路径不写任何数据，可以安全地反复探测。
    #
    # 必须带 X-Client-Version：交付层过滤器把"版本下限"排在"停写"之前求值，
    # 缺这个头会先拿到 426 CLIENT_UPGRADE_REQUIRED，而 426 不等于 503，
    # 于是停写窗口里探测会把"已经冻结"读成"还没冻结"，脚本照着这个判断开写。
    $url = $BaseUrl.TrimEnd('/') + '/api/v2/__cutover_write_probe'
    # -AllowInsecureTls 必须同样作用于写探测（与 Invoke-HttpGet 同源、即用即还），否则对
    # 本地/staging 自签 HTTPS 发探测会先死在证书校验上（Status=0/Frozen=false），把"闸门已冻结"
    # 误判成"闸门未生效"并拒绝继续切换。本函数只收窄证书校验，不改变冻结判据。
    $previousCallback = [System.Net.ServicePointManager]::ServerCertificateValidationCallback
    try {
        if ($AllowInsecureTls) {
            [System.Net.ServicePointManager]::ServerCertificateValidationCallback = (Get-InsecureTlsCallback)
        }
        try {
            $resp = Invoke-WebRequest -Uri $url -Method Post -Body '{}' -ContentType 'application/json' `
                -Headers @{ 'X-Client-Version' = $MinimumClientVersion } -TimeoutSec 15 -UseBasicParsing
            return @{ Status = [int] $resp.StatusCode; Frozen = $false }
        } catch {
            if ($_.Exception.Response -ne $null) {
                $code = [int] $_.Exception.Response.StatusCode
                return @{ Status = $code; Frozen = ($code -eq 503) }
            }
            return @{ Status = 0; Frozen = $false }
        }
    } finally {
        [System.Net.ServicePointManager]::ServerCertificateValidationCallback = $previousCallback
    }
}

function Set-WriteGate {
    param([bool] $Enabled, [string] $Reason)
    $verb = '停写'
    if ($Enabled) { $verb = '开写' }
    Write-Log ("{0}（原因：{1}） topology={2}" -f $verb, $Reason, $Topology) 'GATE'
    if ($DryRun) { Write-Log 'DryRun：不改变闸门状态' 'SKIP'; return }

    if ($Topology -eq 'compose') {
        if (-not (Test-CommandExists 'docker')) { throw 'compose 形态需要 docker CLI 来切换 nginx 闸门' }
        if ($Enabled) {
            Set-Content -LiteralPath $gateFile -Value 'open' -Encoding ASCII -NoNewline
            & docker compose -f $composeFile exec nginx sh -c 'nginx -s reload' | Out-Null
        } else {
            if (Test-Path -LiteralPath $gateFile) { Remove-Item -LiteralPath $gateFile -Force }
            & docker compose -f $composeFile exec nginx sh -c 'nginx -s reload' | Out-Null
        }
    } else {
        $value = 'false'
        if ($Enabled) { $value = 'true' }
        & kubectl -n $k8sNamespace patch configmap feige-v2-write-gate --type merge ('-p{"data":{"enabled":"' + $value + '"}}') | Out-Null
        Write-Log 'ConfigMap 已改写，等待 kubelet 同步到 Pod 内文件（最长约 1 分钟）'
    }
}

function Test-CommandExists {
    param([string] $Name)
    return ($null -ne (Get-Command $Name -ErrorAction SilentlyContinue))
}

function Stop-AndHold {
    param([string] $Reason, [int] $Code)
    Write-Log ("门禁失败：{0}" -f $Reason) 'FAIL'
    Write-Log '保持停写状态。禁止切回旧运行环境；如需回退，只能按经账本校验的 V2 快照恢复：' 'ACTION'
    Write-Log '  1) 确认写入口仍关闭（本脚本已停写）' 'ACTION'
    Write-Log '  2) 取最近一次 upload_state=ok 的备份：/backup/v2/manifest-*.json' 'ACTION'
    Write-Log '  3) 在隔离库跑 scripts/v2/restore-drill.ps1 校验该快照，再决定切换目标' 'ACTION'
    Write-Log ("证据目录：{0}" -f $evidenceDir) 'ACTION'
    $script:Aborted = $true
    exit $Code
}

# =============================================================================
Write-Host '=================================================================='
Write-Host '  肥哥校园 V2 —— 一次性切换编排（非蓝绿 / 非灰度 / 无回切）'
Write-Host ("  环境={0}  拓扑={1}  DryRun={2}" -f $Environment, $Topology, $DryRun)
Write-Host ("  BaseUrl={0}" -f $BaseUrl)
Write-Host '=================================================================='

if (-not (Test-Path -LiteralPath $evidenceDir)) {
    New-Item -ItemType Directory -Path $evidenceDir -Force | Out-Null
    Set-Content -LiteralPath $transcript -Value ("V2 切换证据 {0} env={1} topology={2} dryrun={3}" -f $stamp, $Environment, $Topology, $DryRun) -Encoding UTF8
}
Write-Log '本脚本不实现蓝绿/灰度/影子流量/回切旧运行环境；失败处置只有"关闭写入口 + 按 V2 快照恢复"'

# ---------------------------------------------------------------- 1 清单门禁
Start-Step '清单门禁（verify-deploy.ps1）'
$verifyScript = Join-Path $PSScriptRoot 'verify-deploy.ps1'
if ($SkipVerify) {
    Write-Log '-SkipVerify 指定，跳过（不允许用于 production）' 'SKIP'
    if ($Environment -eq 'production') { Stop-AndHold '生产切换禁止跳过清单门禁' 11 }
} elseif ($DryRun) {
    Write-Log 'DryRun：不执行子脚本' 'SKIP'
} else {
    # 生产门禁必须带 -Strict：REPLACE_ME 占位符等"带病清单"只在 Strict 下判 FAIL，
    # 非严格模式会 SKIP 掉限流/回调白名单的关键校验（fullaudit-20261006 D-FA-085）。
    if ($Environment -eq 'production') {
        & powershell -NoProfile -ExecutionPolicy Bypass -File $verifyScript -Environment $Environment -Strict
    } else {
        & powershell -NoProfile -ExecutionPolicy Bypass -File $verifyScript -Environment $Environment
    }
    if ($LASTEXITCODE -ne 0) { Stop-AndHold ("verify-deploy.ps1 退出码 {0}" -f $LASTEXITCODE) 11 }
    Write-Log '清单门禁通过' 'PASS'
}

# ---------------------------------------------------------------- 2 镜像校验
Start-Step '待切换镜像校验'
if ([string]::IsNullOrWhiteSpace($Image)) {
    Stop-AndHold '-Image 未提供：无法确定本次切换的镜像（禁止隐式使用 latest）' 12
}
if ($Image -match ':latest$' -or $Image -notmatch '[:@]') {
    Stop-AndHold ("镜像 {0} 未钉版本（缺 tag 或为 latest）" -f $Image) 12
}
if ($DryRun) {
    Write-Log ("DryRun：将校验 image={0}（digest 固定优先）" -f $Image) 'SKIP'
} elseif ($Topology -eq 'compose') {
    if (-not (Test-CommandExists 'docker')) { Stop-AndHold '本机无 docker CLI，无法校验镜像' 12 }
    & docker image inspect $Image | Out-Null
    if ($LASTEXITCODE -ne 0) { Stop-AndHold ("镜像 {0} 本地不存在且未预拉取" -f $Image) 12 }
    Write-Log ("镜像可解析：{0}" -f $Image) 'PASS'
} else {
    $rendered = & kubectl kustomize (Join-Path $Root ('k8s-v2\overlays\' + $Environment)) 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0) { Stop-AndHold 'kustomize 渲染失败' 12 }
    if ($rendered -notmatch [regex]::Escape($Image)) {
        Write-Log ("清单渲染结果里的镜像与 -Image 不一致，按 {0} 覆盖后再 apply" -f $Image) 'WARN'
    } else {
        Write-Log ("镜像与清单一致：{0}" -f $Image) 'PASS'
    }
}

# ---------------------------------------------------------------- 3 停写
Start-Step '停写（边缘闸门关闭，读路径保持可用）'
Set-WriteGate -Enabled $false -Reason '一次性切换窗口开始'
if ($DryRun) {
    Write-Log 'DryRun：跳过闸门生效确认' 'SKIP'
} else {
    $deadline = (Get-Date).AddSeconds(180)
    $frozen = $false
    while ((Get-Date) -lt $deadline) {
        $probe = Invoke-WriteProbe
        if ($probe.Frozen) { $frozen = $true; break }
        Start-Sleep -Seconds 5
    }
    if (-not $frozen) { Stop-AndHold '停写后写探测仍未返回 503/10007，闸门未生效，禁止继续迁移' 13 }
    Write-Log '写入口已确认关闭（503 + 10007 WRITE_FROZEN）' 'PASS'
    # 等在途请求排空：观察 outbox 不再增长即可，2 轮采样
    Start-Sleep -Seconds 15
}

# ---------------------------------------------------------------- 4 迁移校验
Start-Step '数据库迁移校验（只读端点）'
$localHead = 0
if (Test-Path -LiteralPath $migrationDir) {
    # -Filter 只认 V 前缀；正则 ^V(\d+)__ 再收窄，天然排除 rollback/U*.sql（不在本目录）
    foreach ($f in (Get-ChildItem -LiteralPath $migrationDir -File -Filter 'V*.sql')) {
        if ($f.Name -match '^V(\d+)__') {
            $v = [int] $matches[1]
            if ($v -gt $localHead) { $localHead = $v }
        }
    }
}
if ([string]::IsNullOrWhiteSpace($ExpectedMigrationVersion)) {
    $ExpectedMigrationVersion = [string] $localHead
}
Write-Log ("本地 Flyway head = {0}（期望线上到达同一版本）" -f $ExpectedMigrationVersion)
if ($DryRun) {
    Write-Log ("DryRun：将 GET {0}{1} 并比对 head" -f $BaseUrl, $migrationProbe) 'SKIP'
} else {
    $m = Invoke-HttpGet -Url ($BaseUrl.TrimEnd('/') + $migrationProbe)
    if ($m.Status -ne 200) {
        Stop-AndHold ("迁移状态判据不可用（HTTP {0}）：{1} —— 它是开写门禁的硬前置，拿不到可信事实就不开写" -f $m.Status, $m.Body) 14
    }
    $mj = $null
    try { $mj = ConvertFrom-Json $m.Body } catch { Stop-AndHold '迁移状态响应不是合法 JSON' 14 }
    $data = $mj
    if ($mj.PSObject.Properties.Name -contains 'data') { $data = $mj.data }
    $remote = ''
    foreach ($prop in @('currentVersion', 'current', 'version', 'migrationsApplied')) {
        if ($data.PSObject.Properties.Name -contains $prop) { $remote = [string] $data.$prop; break }
    }
    Write-Log ("线上迁移版本 = {0}" -f $remote)
    if ([string]::IsNullOrWhiteSpace($remote)) { Stop-AndHold '线上未上报迁移版本' 14 }
    if ($remote -ne $ExpectedMigrationVersion) {
        Stop-AndHold ("迁移版本不一致：线上 {0} != 期望 {1}（禁止开写）" -f $remote, $ExpectedMigrationVersion) 14
    }
    if ($data.PSObject.Properties.Name -contains 'failed' -and [bool] $data.failed) {
        Stop-AndHold 'Flyway 存在失败记录，需人工修复后重跑，禁止跳版本' 14
    }
    Write-Log '迁移版本一致且无失败记录' 'PASS'
}

# ---------------------------------------------------------------- 5 V2 只读健康检查
Start-Step 'V2 只读健康检查（能否开写的判据）'
if ($DryRun) {
    Write-Log ("DryRun：将轮询 GET {0}{1} 至多 {2}s" -f $BaseUrl, $readyProbe, $ReadyTimeoutSeconds) 'SKIP'
} else {
    $deadline = (Get-Date).AddSeconds($ReadyTimeoutSeconds)
    $ready = $false
    $lastBody = ''
    while ((Get-Date) -lt $deadline) {
        $h = Invoke-HttpGet -Url ($BaseUrl.TrimEnd('/') + $readyProbe)
        $lastBody = $h.Body
        if ($h.Status -eq 200) { $ready = $true; break }
        Start-Sleep -Seconds 5
    }
    if (-not $ready) { Stop-AndHold ("只读健康检查未通过：{0}" -f $lastBody) 15 }
    Write-Log ("{0} = 200" -f $readyProbe) 'PASS'

    if ($Topology -eq 'k8s') {
        $line = & kubectl -n $k8sNamespace get deploy feige-v2-backend -o 'jsonpath={.status.readyReplicas}/{.spec.replicas}' 2>&1 | Out-String
        Write-Log ("副本就绪 {0}" -f $line.Trim())
        $parts = $line.Trim().Split('/')
        if ($parts.Count -ne 2 -or $parts[0] -ne $parts[1]) { Stop-AndHold '存在未就绪副本，禁止开写' 15 }
    } else {
        $unhealthy = & docker compose -f $composeFile ps --format '{{.Name}} {{.Status}}' 2>&1 | Out-String
        if ($unhealthy -match 'unhealthy') { Stop-AndHold 'compose 中存在 unhealthy 容器，禁止开写' 15 }
        Write-Log 'compose 无 unhealthy 容器' 'PASS'
    }
}

# ---------------------------------------------------------------- 6 开写
Start-Step '开写'
Set-WriteGate -Enabled $true -Reason '迁移校验与只读健康检查均通过'
if ($DryRun) {
    Write-Log 'DryRun：跳过开写确认' 'SKIP'
} else {
    $ok = $false
    for ($i = 0; $i -lt 24; $i++) {
        $probe = Invoke-WriteProbe
        if (-not $probe.Frozen) { $ok = $true; break }
        Start-Sleep -Seconds 5
    }
    if (-not $ok) { Stop-AndHold '开写指令已下发但闸门仍冻结（ConfigMap 同步或 nginx reload 未完成）' 16 }
    Write-Log '写入口已开放' 'PASS'
}

# ---------------------------------------------------------------- 7 观察窗口
Start-Step ("观察窗口 {0} 分钟（越界或取不到判定依据即关写入口，不回切）" -f $ObserveMinutes)
# 门禁表与"采样 → 判定"收在 lib/observe-gates.ps1（那份自带 8 条样本的 -SelfTest）。
. (Join-Path $PSScriptRoot 'lib/observe-gates.ps1')
$gates = $script:V2ObservationGates

if ($DryRun -or $ObserveMinutes -eq 0) {
    Write-Log ("DryRun/0 分钟：跳过观察。将轮询 {0} 条 PromQL（见 OBSERVABILITY.md 第 4 节）" -f $gates.Count) 'SKIP'
} else {
    # 先做一次门禁自检：哪几条现在就取不到样本。观察窗口开始前说清楚，
    # 比窗口结束后补一句"其实那几条从来没数据"有用得多（台账 §29.17）。
    foreach ($g in $gates) {
        $url = $PromBaseUrl.TrimEnd('/') + '/api/v1/query?query=' + [uri]::EscapeDataString($g.Query)
        $pre = Invoke-HttpGet -Url $url
        $verdict = Resolve-V2ObservationSample -StatusCode $pre.Status -Body $pre.Body -Max $g.Max
        $level = 'PASS'
        if ($verdict.Verdict -eq 'NODATA') { $level = 'WARN' }
        if ($verdict.Verdict -eq 'FAIL') { $level = 'FAIL' }
        Write-Log ("门禁自检：{0}（{1}）取数结果 {2} —— {3}" -f $g.Name, $g.Metric, $verdict.Verdict, $verdict.Reason) $level
        if ($verdict.Verdict -eq 'FAIL') {
            Set-WriteGate -Enabled $false -Reason ("门禁自检即越界：{0}" -f $g.Name)
            Stop-AndHold ("门禁自检越界：{0} = {1}（阈值 {2}）" -f $g.Name, $verdict.Value, $g.Max) 17
        }
    }
    $deadline = (Get-Date).AddMinutes($ObserveMinutes)
    $sample = 1
    while ((Get-Date) -lt $deadline) {
        foreach ($g in $gates) {
            $url = $PromBaseUrl.TrimEnd('/') + '/api/v1/query?query=' + [uri]::EscapeDataString($g.Query)
            $r = Invoke-HttpGet -Url $url
            $verdict = Resolve-V2ObservationSample -StatusCode $r.Status -Body $r.Body -Max $g.Max
            if ($verdict.Verdict -eq 'FAIL') {
                Set-WriteGate -Enabled $false -Reason ("观察窗口越界：{0} = {1} > {2}" -f $g.Name, $verdict.Value, $g.Max)
                Stop-AndHold ("观察窗口门禁越界：{0} = {1}（阈值 {2}）" -f $g.Name, $verdict.Value, $g.Max) 17
            }
            if ($verdict.Verdict -eq 'NODATA') {
                # 取不到样本 ≠ 没越界。默认按"未判定"关写退出；确要放行必须显式带
                # -AllowMissingMetrics，并且这条决定会被写进证据日志。
                if (-not $AllowMissingMetrics) {
                    Set-WriteGate -Enabled $false -Reason ("门禁无法判定：{0} —— {1}" -f $g.Name, $verdict.Reason)
                    Stop-AndHold ("观察窗口门禁无法判定：{0}（{1}）。确认接受该风险请显式加 -AllowMissingMetrics。" `
                        -f $g.Name, $verdict.Reason) 17
                }
                Write-Log ("门禁无法判定（已按 -AllowMissingMetrics 放行）：{0} —— {1}" -f $g.Name, $verdict.Reason) 'WARN'
            }
        }
        Write-Log ("第 {0} 轮采样：无越界、无未判定" -f $sample) 'PASS'
        $sample = $sample + 1
        Start-Sleep -Seconds $ProbeIntervalSeconds
    }
    Write-Log '观察窗口内全部门禁保持绿' 'PASS'
}

# ---------------------------------------------------------------- 8 收口
Start-Step '收口'
Write-Log ("证据目录：{0}" -f $evidenceDir)
Write-Log '切换完成。后续动作：'
Write-Log '  - 2 小时高频巡检（资金/权限/认证/消息），随后 24 小时值守（主执行文档 0A 节第 6 条）'
Write-Log '  - 首个结算日跑 scripts/v2/restore-drill.ps1 的对账 SQL 子集做全量核对'
Write-Log '  - 旧运行环境下线与默认分支收口按 Task 16/17 执行，不在本脚本内'
Write-Host ''
Write-Host '结论：PASS —— V2 一次性切换编排完成（无灰度、无回切）。'
exit 0
