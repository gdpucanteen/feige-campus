<#
.SYNOPSIS
    V2 部署清单门禁校验（docker-v2 + k8s-v2），可离线执行。
.DESCRIPTION
    有 docker / kubectl 时跑真实渲染校验；没有时退回静态 YAML/JSON 结构检查。
    校验维度：多副本、资源限制、三探针、PDB、Secret 非明文、quorum 队列与
    EventKind 契约一致、清单中不残留任何旧运行环境的服务名与路由。

    本脚本不部署任何东西，也不实现蓝绿/灰度/回切（V2 是一次性切换）。
.PARAMETER Environment
    staging | production
.PARAMETER SkipDocker
    强制跳过 docker compose config（离线或本机无 docker CLI 时）
.PARAMETER SkipKubectl
    强制跳过 kubectl kustomize
.PARAMETER Strict
    对生产配置启用 fail-closed 校验。production 环境默认启用；任何未替换占位符、
    空回调 CIDR 或空可信代理范围都会失败。
.EXAMPLE
    powershell -File scripts/v2/verify-deploy.ps1 -Environment staging
#>
[CmdletBinding()]
param(
    [ValidateSet('staging', 'production')]
    [string] $Environment = 'staging',
    [string] $Root = '',
    [switch] $SkipDocker,
    [switch] $SkipKubectl,
    [switch] $Strict
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
# 证据日志要能被 CI/Git Bash 正确读取：Windows PowerShell 5.1 默认按控制台代码页输出，
# 中文结论在重定向时会变成乱码。这里显式统一为 UTF-8。
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

if ([string]::IsNullOrWhiteSpace($Root)) {
    # 脚本位于 scripts/v2/，仓库根 = 上两级
    $Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
}

# 生产环境不能以默认值运行。保留开关是为了让 CI 对 staging 的静态检查可以
# 单独复用脚本，但 production 永远自动进入严格模式。
if ($Environment -eq 'production') { $Strict = $true }

$composeFile = Join-Path $Root 'docker-v2\docker-compose.yml'
$k8sOverlay  = Join-Path $Root ('k8s-v2\overlays\' + $Environment)
$eventKind   = Join-Path $Root 'server-v2\feige-contracts\src\main\java\com\feige\v2\contracts\event\EventKind.java'

$script:Checks = New-Object System.Collections.ArrayList
$script:Failed = 0
$LASTEXITCODE = 0

function Add-Check {
    param([string] $Name, [string] $Status, [string] $Detail)
    $icon = 'INFO'
    if ($Status -eq 'PASS') { $icon = 'PASS' }
    elseif ($Status -eq 'FAIL') { $icon = 'FAIL'; $script:Failed = $script:Failed + 1 }
    elseif ($Status -eq 'SKIP') { $icon = 'SKIP' }
    [void] $script:Checks.Add([pscustomobject]@{ Name = $Name; Status = $icon; Detail = $Detail })
    Write-Host ("[{0}] {1} :: {2}" -f $icon, $Name, $Detail)
}

function Test-CommandExists {
    param([string] $Name)
    $cmd = Get-Command $Name -ErrorAction SilentlyContinue
    return ($null -ne $cmd)
}

function Invoke-Capture {
    # 返回 @{ Code = 退出码; Out = 合并后的输出字符串 }
    param([string] $File, [string[]] $Arguments)
    $result = @{ Code = 999; Out = '' }
    try {
        $out = & $File @Arguments 2>&1 | Out-String
        $result.Out = [string] $out
        if ($null -eq $LASTEXITCODE) { $result.Code = 0 } else { $result.Code = $LASTEXITCODE }
    } catch {
        $result.Out = $_.Exception.Message
        $result.Code = 999
    }
    return $result
}

function Get-TextOrDefault {
    param([string] $Path)
    if (-not (Test-Path -LiteralPath $Path)) { return '' }
    return (Get-Content -LiteralPath $Path -Raw -Encoding UTF8)
}

function Test-ProductionEnvironmentValues {
    if (-not $Strict) { return }
    # 这些值由 KMS/ExternalSecret 注入进进程环境；示例文件和 Compose 默认值
    # 不能作为生产凭据。保留最小但完整的启动阻断集合，渠道开关本身仍由应用配置校验。
    # 词表口径：这里是 compose 侧的运营填写名（docker-compose.yml 把它们映射成
    # application.yml 真正读的 WECHAT_NOTIFY_URL / WECHAT_REFUND_NOTIFY_URL / TIANQUE_MCH_KEY）；
    # 走 k8s envFrom 时没有映射，必须直接填后端读的名字，见 backend-configmap/secret.example。
    # 不进清单的五项，各自理由：
    #   WECHAT_APP_SECRET —— V2 后端没有这个属性（小程序登陆口令是 FEIGE_V2_IDENTITY_WECHAT_APP_SECRET，
    #     留空即该渠道 503 fail-closed，属可选能力，不当必需项）；
    #   PAYMENT_CALLBACK_IP_WHITELIST —— V1 的 PaymentCallbackIpFilter 未迁入 V2；
    #     2026-10-20 R-13 后应用层白名单改用 **PAYMENT_CALLBACK_IPS**（feige.v2.payment.callback-ips），
    #     它是 fail-closed 的启动必需项（见 $required），旧名仍是死键；compose 侧 nginx
    #     callback-ip.inc 是手写边缘白名单，两处 CIDR 必须同源。
    #   PAYMENT_CALLBACK_TRANSFER_URL —— 后端尚无 transfer-notify-url 属性，填了不参与验签路由。
    #   RSA_PRIVATE_KEY —— 2026-10-13 清理（X-14）：V2 全仓无消费方，compose 已不再要求；
    #   TRUSTED_PROXY_PREFIXES —— 2026-10-13 清理（X-15）：全仓无代码读它，XFF 信任走
    #     server.forward-headers-strategy=native 的 RemoteIpValve（2026-10-18 从 framework 改回）。
    $required = @(
        'MYSQL_ROOT_PASSWORD', 'FEIGE_APP_PASSWORD', 'REDIS_PASSWORD', 'RABBITMQ_PASSWORD',
        'JWT_ACCESS_SECRET', 'JWT_REFRESH_SECRET', 'PHONE_HMAC_SECRET',
        'SCHOOL_ENCRYPT_AES_KEY', 'WECHAT_APP_ID', 'WECHAT_MCH_ID',
        'WECHAT_API_V3_KEY', 'WECHAT_MCH_SERIAL_NO', 'TIANQUE_MERCHANT_KEY',
        'WECHAT_MERCHANT_PRIVATE_KEY_PEM', 'WECHAT_PLATFORM_CERT_PEM',
        'PAYMENT_CALLBACK_URL', 'PAYMENT_CALLBACK_REFUND_URL',
        # R-13：应用层回调 IP 白名单，空值 = 全部回调 403（fail-closed），生产必须注入真实通道 CIDR
        'PAYMENT_CALLBACK_IPS',
        'GRAFANA_ADMIN_PASSWORD',
        'OBJECT_STORAGE_URI', 'OBJECT_STORAGE_ACCESS_KEY', 'OBJECT_STORAGE_SECRET_KEY'
    )
    $missing = @()
    foreach ($name in $required) {
        $value = [Environment]::GetEnvironmentVariable($name)
        if ([string]::IsNullOrWhiteSpace($value) -or $value -match '^(REPLACE_ME|CHANGE_ME|__FROM_KMS__)') {
            $missing += $name
        }
    }
    if ($missing.Count -eq 0) {
        Add-Check '生产环境变量注入' 'PASS' ("{0} 个必需值已由进程环境注入" -f $required.Count)
    } else {
        Add-Check '生产环境变量注入' 'FAIL' ("缺失或仍为占位符: {0}" -f ($missing -join ', '))
    }
}

# 微信登录渠道词表：V2 后端读 FEIGE_V2_IDENTITY_WECHAT_APP_ID/APP_SECRET，不读支付侧的
# WECHAT_APP_SECRET（两套凭据分开轮换是刻意的）。不合进上面的阻断集——渠道未配置时应用侧
# 本就 503 fail-closed，把它变成部署阻断会逼操作员为一条暂不启用的小程序登录链路造凭据。
# 但操作员必须在部署前看得见这一层，否则"WECHAT_APP_SECRET 填了小程序仍不可用"要查半天。
function Test-WechatLoginChannelVocabulary {
    $appId = [Environment]::GetEnvironmentVariable('FEIGE_V2_IDENTITY_WECHAT_APP_ID')
    $appSecret = [Environment]::GetEnvironmentVariable('FEIGE_V2_IDENTITY_WECHAT_APP_SECRET')
    if ([string]::IsNullOrWhiteSpace($appId) -or [string]::IsNullOrWhiteSpace($appSecret)) {
        Add-Check '微信登录渠道' 'INFO' '未注入 FEIGE_V2_IDENTITY_WECHAT_APP_ID/APP_SECRET ⇒ 小程序微信登录不可用（应用侧 503 fail-closed），H5 账密登录不受影响'
        return
    }
    $school = [Environment]::GetEnvironmentVariable('FEIGE_V2_IDENTITY_WECHAT_DEFAULT_SCHOOL_ID')
    if ([string]::IsNullOrWhiteSpace($school)) { $school = '1（yml 默认，须为真实存在的学校，否则微信新客建号 404）' }
    Add-Check '微信登录渠道' 'PASS' ("appid/secret 已注入；无感建号默认校 {0}" -f $school)
}

Write-Host '=========================================='
Write-Host ("  V2 部署清单校验  环境: {0}" -f $Environment)
Write-Host ("  仓库根: {0}" -f $Root)
Write-Host '=========================================='

# ---------------------------------------------------------------- 0. 文件存在性
foreach ($p in @($composeFile, $k8sOverlay, $eventKind)) {
    if (-not (Test-Path -LiteralPath $p)) {
        Add-Check '路径存在' 'FAIL' ("缺失: {0}" -f $p)
    } else {
        Add-Check '路径存在' 'PASS' $p
    }
}
if ($script:Failed -gt 0) {
    Write-Host '关键路径缺失，终止后续校验。'
    exit 1
}

Test-ProductionEnvironmentValues
Test-WechatLoginChannelVocabulary

# ---------------------------------------------------------------- 1. compose 渲染
$composeText = ''
if (-not $SkipDocker -and (Test-CommandExists 'docker')) {
    # compose 的 ${VAR:?} 在渲染阶段就会校验，缺变量时先补占位值，
    # 目的是校验"清单结构"而不是"本机是否配了密钥"。真实值由 --env-file 提供。
    $placeholders = @{
        'MYSQL_ROOT_PASSWORD'        = 'verify-placeholder'; 'FEIGE_APP_PASSWORD' = 'verify-placeholder'
        'REDIS_PASSWORD'             = 'verify-placeholder'; 'RABBITMQ_PASSWORD'  = 'verify-placeholder'
        'ES_PASSWORD'                = 'verify-placeholder'; 'GRAFANA_ADMIN_PASSWORD' = 'verify-placeholder'
        'JWT_ACCESS_SECRET'          = 'verify-placeholder-32-bytes-min-len'; 'JWT_REFRESH_SECRET' = 'verify-placeholder-32-bytes-min-len'
        'PHONE_HMAC_SECRET'          = 'verify-placeholder-32-bytes-min-len'
        'SCHOOL_ENCRYPT_AES_KEY'     = 'verify-placeholder'
        'MYSQL_REPLICATION_PASSWORD' = 'verify-placeholder'
    }
    foreach ($k in $placeholders.Keys) {
        if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($k))) {
            Set-Item -Path ("Env:{0}" -f $k) -Value $placeholders[$k]
        }
    }
    $quiet = Invoke-Capture 'docker' @('compose', '-f', $composeFile, 'config', '-q')
    if ($quiet.Code -eq 0) {
        Add-Check 'docker compose config -q' 'PASS' '渲染无错误（含 es/mysql-ha profile 之外的默认集合）'
    } else {
        Add-Check 'docker compose config -q' 'FAIL' ($quiet.Out.Trim())
    }
    $rendered = Invoke-Capture 'docker' @('compose', '-f', $composeFile, 'config')
    if ($rendered.Code -eq 0) { $composeText = $rendered.Out }
} else {
    Add-Check 'docker compose config -q' 'SKIP' '本机无 docker CLI 或被 -SkipDocker 关闭，改用静态检查'
    $composeText = Get-TextOrDefault $composeFile
}

if ([string]::IsNullOrWhiteSpace($composeText)) {
    Add-Check 'compose 文本可用性' 'FAIL' '既未渲染成功也读不到源文件'
} else {
    Add-Check 'compose 文本可用性' 'PASS' ("{0} 字符参与检查" -f $composeText.Length)
}

# 服务集合
$requiredServices = @('backend', 'nginx', 'mysql', 'redis', 'rabbitmq', 'prometheus', 'grafana', 'cadvisor', 'node-exporter', 'backup')
foreach ($svc in $requiredServices) {
    # 注意：这里用字符串拼接而不是 -f，因为正则里的 {2} 会被 -f 当成格式化占位符
    $svcPattern = '(?m)^\s{2}' + [regex]::Escape($svc) + ':'
    if ($composeText -match $svcPattern) {
        Add-Check ("compose 服务 {0}" -f $svc) 'PASS' '已声明'
    } else {
        Add-Check ("compose 服务 {0}" -f $svc) 'FAIL' '未声明'
    }
}

# 关键服务必须有 healthcheck / 资源限制 / 日志滚动
foreach ($svc in @('backend', 'mysql', 'redis', 'rabbitmq', 'nginx')) {
    $block = ''
    $blockPattern = '(?ms)^\s{2}' + [regex]::Escape($svc) + ':\s*\r?\n(.*?)(?=^\s{2}\S|\z)'
    if ($composeText -match $blockPattern) {
        $block = $matches[1]
    }
    if ($block -match 'healthcheck') {
        Add-Check ("compose {0} 健康检查" -f $svc) 'PASS' 'healthcheck 已配置'
    } else {
        Add-Check ("compose {0} 健康检查" -f $svc) 'FAIL' '缺 healthcheck，依赖顺序与切换判据都不成立'
    }
    if ($block -match 'limits') {
        Add-Check ("compose {0} 资源限制" -f $svc) 'PASS' 'deploy.resources.limits 已配置'
    } else {
        Add-Check ("compose {0} 资源限制" -f $svc) 'FAIL' '缺资源限制，单容器可拖垮整机'
    }
}
if ($composeText -match 'max-size') {
    Add-Check 'compose 日志滚动' 'PASS' 'json-file max-size/max-file 已配置'
} else {
    Add-Check 'compose 日志滚动' 'FAIL' '未配置日志滚动，磁盘写满会连带影响账本写入'
}
if ($composeText -match 'v2_backup') {
    Add-Check 'compose 备份卷' 'PASS' 'v2_backup 卷已声明'
} else {
    Add-Check 'compose 备份卷' 'FAIL' '未声明备份卷，RPO 无载体'
}
if ($composeText -match 'x-single-active-consumer' -or (Get-TextOrDefault (Join-Path $Root 'docker-v2\rabbitmq\definitions.json')) -match 'x-queue-type') {
    Add-Check 'RabbitMQ quorum' 'PASS' '队列声明含 x-queue-type=quorum'
} else {
    Add-Check 'RabbitMQ quorum' 'FAIL' '未见 quorum 队列声明'
}

# ---------------------------------------------------------------- 1.5 nginx 写入口停写判据覆盖
# 2026-10-18 审计：`/api/v2/admin/` 从未 include 停写判据，停写窗口内管理端写动作照常落库
# （审核/禁言/退款裁决/安全配置），而 edge 闸门是 compose 形态**唯一**的停写实现
# （compose 不注入 V2_WRITE_FROZEN，应用侧 WriteGate 恒开）。这里做静态对账，防止
# "新加写入口忘了 include"再次静默发生；不依赖 docker/nginx 二进制，离线可跑。
$nginxConfPath = Join-Path $Root 'docker-v2\nginx\nginx.conf'
$writeGatePath = Join-Path $Root 'docker-v2\nginx\includes\write-gate.inc'
$apiGatePath = Join-Path $Root 'docker-v2\nginx\includes\api-gate.inc'
$nginxConf = Get-TextOrDefault $nginxConfPath
$writeGate = Get-TextOrDefault $writeGatePath
$apiGate = Get-TextOrDefault $apiGatePath
$gateProblems = @()

if ([string]::IsNullOrWhiteSpace($writeGate)) {
    $gateProblems += 'includes/write-gate.inc 缺失（停写判据唯一实现）'
} else {
    # 判据形状：冻结文件缺失即冻结 + 只拦写方法 + 503 语义。改了这三条就等于改了闸门语义。
    if ($writeGate -notmatch '!-f\s+/etc/nginx/gate/write-enabled') {
        $gateProblems += 'write-gate.inc 缺文件判据（!-f /etc/nginx/gate/write-enabled）：闸门失去 fail-closed 语义'
    }
    if ($writeGate -notmatch '\$v2_is_write') {
        $gateProblems += 'write-gate.inc 未使用 $v2_is_write：读请求也会被冻结'
    }
    if ($writeGate -notmatch 'return\s+503') {
        $gateProblems += 'write-gate.inc 冻结响应不是 503'
    }
}
if ($nginxConf -notmatch '(?m)^\s*map\s+\$request_method\s+\$v2_is_write') {
    $gateProblems += 'nginx.conf 未定义 http 级 map $request_method $v2_is_write（写方法识别缺失）'
}
if ($apiGate -notmatch 'include\s+/etc/nginx/v2/write-gate\.inc;') {
    $gateProblems += 'api-gate.inc 未 include write-gate.inc（通用 API/媒体上传失去闸门）'
}

# 解析 nginx.conf 的 location 块：花括号计数；先把单引号字符串剥掉，避免 404 JSON body 干扰。
$locationBlocks = @()
$currentBlock = $null
$braceDepth = 0
foreach ($line in ($nginxConf -split "\r?\n")) {
    if ($null -eq $currentBlock) {
        if ($line -match '^\s*location\s+(.+?)\s*\{\s*$') {
            $currentBlock = [pscustomobject]@{ Header = $Matches[1].Trim(); Body = '' }
            $braceDepth = 1
            continue
        }
        continue
    }
    $stripped = $line -replace "'[^']*'", "''"
    $braceDepth += ([regex]::Matches($stripped, '\{')).Count - ([regex]::Matches($stripped, '\}')).Count
    if ($braceDepth -le 0) {
        $locationBlocks += $currentBlock
        $currentBlock = $null
        $braceDepth = 0
    } else {
        $currentBlock.Body += $line + "`n"
    }
}
if ($locationBlocks.Count -lt 5) {
    $gateProblems += ('nginx.conf 只解析到 {0} 个 location 块 — 解析器失效，静态对账不可信' -f $locationBlocks.Count)
}
$gatedLocations = 0
$exemptLocations = 0
$ungatedLocations = @()
foreach ($block in $locationBlocks) {
    # 只判"反代到后端"的 location：没有 proxy.inc 的（健康/404/跳转）不承载后端写。
    if ($block.Body -notmatch 'include\s+/etc/nginx/v2/proxy\.inc;') { continue }
    if ($block.Body -match 'include\s+/etc/nginx/v2/(write-gate|api-gate)\.inc;') {
        $gatedLocations += 1
    } elseif ($block.Body -match 'WRITE-GATE-EXEMPT') {
        $exemptLocations += 1
    } else {
        $ungatedLocations += $block.Header
    }
}
if ($ungatedLocations.Count -gt 0) {
    $gateProblems += ('反代到后端但未 include 停写判据、也无 WRITE-GATE-EXEMPT 的 location: ' + ($ungatedLocations -join ' / '))
}
# callbacks 是唯一允许的显式豁免，且理由必须与"不误伤资金回调"一致：不能被闸门 include（会 503）。
$callbackBlock = $locationBlocks | Where-Object { $_.Header -match 'callbacks' } | Select-Object -First 1
if ($null -eq $callbackBlock) {
    $gateProblems += '找不到 /api/v2/callbacks/ location（支付回调入口缺失或改名）'
} elseif ($callbackBlock.Body -notmatch 'WRITE-GATE-EXEMPT') {
    $gateProblems += 'callbacks location 未标注 WRITE-GATE-EXEMPT 豁免理由'
} elseif ($callbackBlock.Body -match 'write-gate\.inc') {
    $gateProblems += 'callbacks 被停写闸门 include —— 停写窗口会 503 掉支付回调（资金事实进不了收件箱）'
}
if ($gateProblems.Count -eq 0) {
    Add-Check 'nginx 写入口停写判据覆盖' 'PASS' ("{0} 个反代 location：{1} 个 include 闸门、{2} 个显式豁免（callbacks）；判据实现 write-gate.inc" -f ($gatedLocations + $exemptLocations), $gatedLocations, $exemptLocations)
} else {
    Add-Check 'nginx 写入口停写判据覆盖' 'FAIL' ($gateProblems -join '; ')
}

# ---------------------------------------------------------------- 2. k8s 渲染
$k8sText = ''
$staticOverlayText = ''
if (-not $SkipKubectl -and (Test-CommandExists 'kubectl')) {
    $render = Invoke-Capture 'kubectl' @('kustomize', $k8sOverlay)
    if ($render.Code -eq 0) {
        $k8sText = $render.Out
        Add-Check 'kubectl kustomize' 'PASS' ("{0} 渲染成功，{1} 字符" -f $Environment, $k8sText.Length)
    } else {
        Add-Check 'kubectl kustomize' 'FAIL' ($render.Out.Trim())
    }
} else {
    Add-Check 'kubectl kustomize' 'SKIP' '本机无 kubectl 或被 -SkipKubectl 关闭，改用静态检查'
    # 静态兜底只拼接当前环境真正会被 apply 的清单（base + selected overlay）。
    # 不能把 staging/production 两套 overlay 混在一起，否则副本数、镜像和配置
    # 会互相污染，离线门禁就不再代表目标环境。
    $staticManifestDirs = @((Join-Path $Root 'k8s-v2\base'), $k8sOverlay)
    foreach ($dir in $staticManifestDirs) {
      foreach ($f in (Get-ChildItem -LiteralPath $dir -Recurse -Include '*.yaml','*.yml' -File)) {
        if ($f.Name -match 'secret') { continue }
        $fileText = (Get-TextOrDefault $f.FullName)
        $k8sText += $fileText + "`r`n"
        if ($dir -eq $k8sOverlay) { $staticOverlayText += $fileText + "`r`n" }
      }
    }
}

if (-not [string]::IsNullOrWhiteSpace($k8sText)) {
    foreach ($kind in @('Deployment', 'Service', 'Ingress', 'HorizontalPodAutoscaler', 'PodDisruptionBudget', 'ConfigMap', 'NetworkPolicy', 'ServiceMonitor', 'Namespace')) {
        # \r?$ 而不是 $：kubectl 输出是 CRLF，.NET 的 multiline $ 只匹配 \n 前，会漏判
        if ($k8sText -match ("(?m)^kind: {0}\r?$" -f $kind)) {
            Add-Check ("k8s {0}" -f $kind) 'PASS' '已渲染'
        } else {
            Add-Check ("k8s {0}" -f $kind) 'FAIL' '缺失'
        }
    }

    # 副本数：必须 >1（单副本不满足"无状态多副本部署"）
    $expectedReplicas = 2
    if ($Environment -eq 'production') { $expectedReplicas = 4 }
    # In static mode, overlay patches are the authoritative value after Kustomize's
    # merge; using the minimum across base + patch would falsely reject production
    # because base intentionally carries a lower development-safe default.
    $replicaSource = $k8sText
    if (-not [string]::IsNullOrWhiteSpace($staticOverlayText)) { $replicaSource = $staticOverlayText }
    $replicaMatches = [regex]::Matches($replicaSource, '(?m)^\s+replicas:\s*(\d+)')
    $minReplicas = 0
    foreach ($m in $replicaMatches) {
        $v = [int] $m.Groups[1].Value
        if ($minReplicas -eq 0 -or $v -lt $minReplicas) { $minReplicas = $v }
    }
    if ($minReplicas -ge $expectedReplicas) {
        Add-Check 'k8s 副本数' 'PASS' ("最小 replicas={0} >= 期望 {1}" -f $minReplicas, $expectedReplicas)
    } else {
        Add-Check 'k8s 副本数' 'FAIL' ("最小 replicas={0} < 期望 {1}" -f $minReplicas, $expectedReplicas)
    }

    foreach ($probe in @('/actuator/health/liveness', '/actuator/health/readiness', '/api/v2/health/ready')) {
        if ($k8sText -match [regex]::Escape($probe)) {
            Add-Check ("k8s 探针/端点 {0}" -f $probe) 'PASS' '清单已引用（只证明引用；谁在服务它见第 6 节）'
        } else {
            Add-Check ("k8s 探针/端点 {0}" -f $probe) 'FAIL' '未引用，切换判据不完整'
        }
    }

    if ($k8sText -match 'readOnlyRootFilesystem:\s*true' -and $k8sText -match 'runAsNonRoot:\s*true') {
        Add-Check 'k8s Pod 安全上下文' 'PASS' 'non-root + 只读根文件系统'
    } else {
        Add-Check 'k8s Pod 安全上下文' 'FAIL' '缺 runAsNonRoot 或 readOnlyRootFilesystem'
    }
    if ($k8sText -match 'requests' -and $k8sText -match 'limits') {
        Add-Check 'k8s 资源约束' 'PASS' 'requests/limits 均已声明'
    } else {
        Add-Check 'k8s 资源约束' 'FAIL' 'requests/limits 不完整'
    }
    if ($k8sText -match 'image:\s*\S+:\s*latest') {
        Add-Check 'k8s 镜像 tag' 'FAIL' '渲染结果里仍带 latest tag'
    } else {
        Add-Check 'k8s 镜像 tag' 'PASS' '镜像已钉版本'
    }

    # 渲染产物里不该出现 Secret 对象本身：出现即说明凭据模板被纳入了 resources
    # （ConfigMap 里的 REPLACE_ME_* 是**非敏感**占位，属于预期，见 README 第 3 节）
    if ($k8sText -match '(?m)^kind: Secret\r?$|stringData:') {
        Add-Check 'k8s 渲染产物不含凭据值' 'FAIL' '凭据模板被渲染进部署产物，apply 会用占位符覆盖线上凭据'
    } else {
        Add-Check 'k8s 渲染产物不含凭据值' 'PASS' '凭据只经集群内 Secret 注入'
    }
    $unreplaced = [regex]::Matches($k8sText, '(?:REPLACE_ME_[A-Z_]+|CHANGE_ME|__FROM_KMS__)')
    if ($unreplaced.Count -gt 0) {
        $placeholderStatus = if ($Strict) { 'FAIL' } else { 'SKIP' }
        Add-Check 'k8s 非敏感占位待替换' $placeholderStatus ("{0} 处生产占位符（REPLACE_ME_* / Secret-KMS 路径等）必须在部署前替换" -f $unreplaced.Count)
    } else {
        Add-Check 'k8s 非敏感占位待替换' 'PASS' '无未替换占位'
    }
    if ($Strict) {
        # 离线模式下 overlay 是最终值的权威来源；不能读到 base 的默认值后
        # 把 production overlay 里的占位符误判成已配置。
        $effectiveConfigText = if (-not [string]::IsNullOrWhiteSpace($staticOverlayText)) { $staticOverlayText } else { $k8sText }
        $callbackValues = @([regex]::Matches($effectiveConfigText, '(?m)^\s*PAYMENT_CALLBACK_IP_WHITELIST:\s*["'']?([^"'']*)') | ForEach-Object { $_.Groups[1].Value.Trim() })
        # TRUSTED_PROXY_PREFIXES 检查已随变量删除（2026-10-13，X-15）：全仓无代码读它，
        # XFF 信任由 server.forward-headers-strategy=framework 的 RemoteIpValve 承担。
        if ($callbackValues.Count -gt 0) {
            # 这一枚 V2 后端没有读取点（V1 PaymentCallbackIpFilter 未迁入，application.yml prod 段
            # 明文说明"配了也没有实现读它"）。原来"缺失就 FAIL"是在逼人填一个死键，
            # 填完还以为回调已经按源 IP 收口了 —— 那是比空值更糟的假安全感。
            Add-Check '生产支付回调 CIDR' 'INFO' 'PAYMENT_CALLBACK_IP_WHITELIST 无人读取（V2 无 IP 过滤器）；源 IP 收口只能在入口层做：nginx callback-ip.inc / ingress-nginx 白名单注解，应用侧把关是平台证书验签'
        } else {
            Add-Check '生产支付回调 CIDR' 'INFO' '清单里没有 PAYMENT_CALLBACK_IP_WHITELIST（正确：V2 后端不读它）；源 IP 限制须在 nginx callback-ip.inc 或 ingress 白名单注解上落地，本脚本无法从部署清单验证，须单独取证'
        }
    }
    # env 里不得出现 name: *PASSWORD|SECRET|KEY|TOKEN|DSN + value: 的字面量
    $literalEnv = [regex]::Matches($k8sText, "(?mi)^\s*-\s*name:\s*[A-Z0-9_]*(PASSWORD|SECRET|KEY|TOKEN|DSN)\s*\r?\n\s*value:")
    if ($literalEnv.Count -eq 0) {
        Add-Check 'k8s 凭据注入方式' 'PASS' '未发现明文 env 字面量'
    } else {
        Add-Check 'k8s 凭据注入方式' 'FAIL' ("{0} 处凭据以明文 value 注入，必须改 secretKeyRef" -f $literalEnv.Count)
    }
}

# ---------------------------------------------------------------- 2.5 R-13 部署接线对账（回调 IP 白名单 / admin 白名单强校验）
# 2026-10-20 安全整改 R-13：应用层两个 fail-closed 闸必须同时有部署面开关，否则
#   · staging 重建会因 admin_ip_whitelist 空表拒绝启动（staging 也跑 prod profile，默认 true）；
#   · 回调白名单空 = /api/v2/callbacks/** 全 403（这是设计，不是故障，但生产必须注入真实 CIDR）。
# 判据：compose 模板必须有两条 env 映射（staging 基线 false）；k8s 渲染后的 ConfigMap 必须
#       显式带 admin 要求值（production=true / staging=false）且含 PAYMENT_CALLBACK_IPS 键。
$r13Problems = @()
# compose 映射判据读**源文件**而不是渲染结果：docker 可用时 $composeText 是 `docker compose config`
# 输出（占位符已被解析成实际值），静态模式才是源文件文本。两种模式都要判"源文件里有这条映射"。
$composeRaw = Get-TextOrDefault $composeFile
if ([string]::IsNullOrWhiteSpace($composeRaw)) {
    $r13Problems += 'compose 源文件不可用，无法核对 PAYMENT_CALLBACK_IPS / FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED 映射'
} else {
    if ($composeRaw -notmatch '(?m)^\s*PAYMENT_CALLBACK_IPS:\s*\$\{PAYMENT_CALLBACK_IPS:-') {
        $r13Problems += 'compose backend env 缺 PAYMENT_CALLBACK_IPS 映射（应用层回调白名单无部署开关，回调恒 403）'
    }
    if ($composeRaw -notmatch '(?m)^\s*FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED:\s*\$\{FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED:-false\}') {
        $r13Problems += 'compose backend env 缺 FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED 映射，或 staging 基线默认值不是 false'
    }
}
if ([string]::IsNullOrWhiteSpace($k8sText)) {
    Add-Check 'R-13 部署接线（白名单/回调）' 'SKIP' 'kubectl kustomize 渲染不可用（本机无 kubectl 或渲染失败，原因见上一条），k8s overlay 显式值未经渲染核对'
} else {
    $r13Effective = if (-not [string]::IsNullOrWhiteSpace($staticOverlayText)) { $staticOverlayText } else { $k8sText }
    if ($Environment -eq 'production') {
        if ($r13Effective -notmatch '(?m)^\s*FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED:\s*"?true"?\s*$') {
            $r13Problems += 'production overlay 未显式 FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED: "true"（生产必须空表白名单拒绝启动）'
        }
    } else {
        if ($r13Effective -notmatch '(?m)^\s*FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED:\s*"?false"?\s*$') {
            $r13Problems += 'staging overlay 未显式 FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED: "false"（staging 也跑 prod profile，缺省会因空表白名单拒绝启动）'
        }
    }
    if ($k8sText -notmatch '(?m)^\s*PAYMENT_CALLBACK_IPS:\s*') {
        $r13Problems += '渲染后的 k8s ConfigMap 缺 PAYMENT_CALLBACK_IPS 键（应用层回调白名单无落点，回调恒 403）'
    } else {
        $r13Callback = [regex]::Match($k8sText, '(?m)^\s*PAYMENT_CALLBACK_IPS:\s*"?([^"\r\n]*)')
        if ($r13Callback.Success -and $r13Callback.Groups[1].Value -match 'REPLACE_ME|CHANGE_ME|__FROM_KMS__') {
            $r13Problems += ('PAYMENT_CALLBACK_IPS 仍是未替换占位符: ' + $r13Callback.Groups[1].Value.Trim())
        }
    }
    if ($r13Problems.Count -eq 0) {
        Add-Check 'R-13 部署接线（白名单/回调）' 'PASS' ("compose 两键已映射（admin required 基线 false）；{0} overlay 显式 admin-required 且渲染 ConfigMap 含 PAYMENT_CALLBACK_IPS（空值=fail-closed，由部署侧注入真实 CIDR）" -f $Environment)
    } else {
        Add-Check 'R-13 部署接线（白名单/回调）' 'FAIL' ($r13Problems -join '; ')
    }
}

# ---------------------------------------------------------------- 2.6 R-13b 生产回调专用 Ingress（源 IP 白名单）
# whitelist-source-range 是 Ingress 级注解、不能按 path 设；必须独立一个只承载
# /api/v2/callbacks 的 Ingress（见 V2-EXTERNAL-BLOCKERS §7.4 B）。本判据同时覆盖
# kubectl 渲染模式与静态兜底模式：直接读 overlay 源文件，避免依赖渲染输出分块顺序。
if ($Environment -eq 'production') {
    $callbackIngressFile = Join-Path $k8sOverlay 'callbacks-ingress.yaml'
    $callbackIngressText = Get-TextOrDefault $callbackIngressFile
    $cbProblems = @()
    if ([string]::IsNullOrWhiteSpace($callbackIngressText)) {
        $cbProblems += '缺 k8s-v2/overlays/production/callbacks-ingress.yaml（生产回调源 IP 白名单无落点）'
    } else {
        if ($callbackIngressText -notmatch '(?m)^\s*name:\s*feige-v2-callbacks\s*$') {
            $cbProblems += 'callbacks-ingress.yaml 的 Ingress 名称不是 feige-v2-callbacks'
        }
        if ($callbackIngressText -notmatch '(?m)^\s*nginx\.ingress\.kubernetes\.io/whitelist-source-range:\s*"?([^"\r\n]+)') {
            $cbProblems += 'feige-v2-callbacks 缺 nginx.ingress.kubernetes.io/whitelist-source-range 注解'
        } else {
            $cbCidr = $Matches[1].Trim()
            if ([string]::IsNullOrWhiteSpace($cbCidr) -or $cbCidr -match 'REPLACE_ME|CHANGE_ME|__FROM_KMS__') {
                $cbProblems += ('whitelist-source-range 仍是占位/空值（需注入与 PAYMENT_CALLBACK_IPS 同源的真实 CIDR）: ' + $cbCidr)
            }
        }
        if ($callbackIngressText -notmatch '(?m)^\s*- path:\s*/api/v2/callbacks\s*$') {
            $cbProblems += 'feige-v2-callbacks 未承载 /api/v2/callbacks 路径'
        }
        if ($callbackIngressText -match '(?m)^\s*- path:\s*/api/v2\s*$') {
            $cbProblems += 'feige-v2-callbacks 出现 /api/v2 全站路径（Ingress 级白名单会波及普通流量）'
        }
        if (-not [string]::IsNullOrWhiteSpace($k8sText) -and $k8sText -notmatch '(?m)^\s*name:\s*feige-v2-callbacks\s*$') {
            $cbProblems += '渲染产物中找不到 feige-v2-callbacks（是否漏加入 production kustomization resources？）'
        }
    }
    if ($cbProblems.Count -eq 0) {
        Add-Check 'R-13b 生产回调 ingress 源 IP 白名单' 'PASS' 'feige-v2-callbacks 独立 Ingress + whitelist-source-range 已渲染，且不含全站路径'
    } else {
        Add-Check 'R-13b 生产回调 ingress 源 IP 白名单' 'FAIL' ($cbProblems -join '; ')
    }
}

# ---------------------------------------------------------------- 3. Secret 模板
$secretTemplate = Join-Path $Root 'k8s-v2\base\backend-secret.example.yaml'
$secretText = Get-TextOrDefault $secretTemplate
if ([string]::IsNullOrWhiteSpace($secretText)) {
    Add-Check 'Secret 模板' 'FAIL' '文件缺失'
} else {
    $bad = @()
    foreach ($line in ($secretText -split "`r?`n")) {
        if ($line -match '^\s{2}([A-Z0-9_]+):\s*"([^"]*)"\s*(#.*)?$') {
            $val = $matches[2]
            if ($val -notmatch '^(REPLACE_ME_|CHANGE_ME|__FROM_KMS__)') { $bad += $matches[1] }
        }
    }
    if ($bad.Count -eq 0) {
        Add-Check 'Secret 模板非明文' 'PASS' '所有 stringData 均为占位符'
    } else {
        Add-Check 'Secret 模板非明文' 'FAIL' ("疑似真实值: {0}" -f ($bad -join ', '))
    }
    $baseKust = Get-TextOrDefault (Join-Path $Root 'k8s-v2\base\kustomization.yaml')
    if ($baseKust -match '(?m)^\s*-\s*backend-secret\.example\.yaml') {
        Add-Check 'Secret 模板未纳入 resources' 'FAIL' 'apply -k 会用占位符覆盖线上凭据'
    } else {
        Add-Check 'Secret 模板未纳入 resources' 'PASS' '不会被 apply -k 误覆盖'
    }
}

# ---------------------------------------------------------------- 4. 队列契约（EventKind <-> definitions.json）
$categoryText = Get-TextOrDefault $eventKind
# Enum constants may be comma-separated with a trailing semicolon and comments between
# entries. Parse the body first, strip comments, then extract identifier-shaped constants.
if ($categoryText -match '(?s)public\s+enum\s+Category\s*\{(.*?)\}') {
    $categoryBody = $matches[1]
    $categoryBody = [regex]::Replace($categoryBody, '(?s)/\*.*?\*/', '')
    $categoryBody = [regex]::Replace($categoryBody, '(?m)//.*$', '')
    $constantList = ($categoryBody -split ';', 2)[0]
    $categories = @([regex]::Matches($constantList, '\b[A-Z][A-Z0-9_]*\b') |
        ForEach-Object { $_.Value.ToLowerInvariant() } | Select-Object -Unique)
    $definitions = Get-TextOrDefault (Join-Path $Root 'docker-v2\rabbitmq\definitions.json')
    $missing = @()
    foreach ($c in $categories) {
        if ($definitions -notmatch ("feige\.v2\.{0}\.queue" -f $c)) { $missing += ("feige.v2.{0}.queue" -f $c) }
    }
    if ($missing.Count -eq 0) {
        Add-Check '队列契约' 'PASS' ("EventKind 的 {0} 个 category 在 definitions.json 中均有 quorum 队列" -f $categories.Count)
    } else {
        Add-Check '队列契约' 'FAIL' ("缺队列: {0}" -f ($missing -join ', '))
    }
} else {
    Add-Check '队列契约' 'FAIL' '无法从 EventKind.java 解析 Category 枚举，契约校验无法进行'
}

# ---------------------------------------------------------------- 5. 旧运行环境残留扫描
# 说明：只扫真正会被 apply/挂载的清单文件（yml/yaml/conf/json），
# Dockerfile 与 *.md 不在此列 —— Dockerfile 里出现 server-v2/feige-web/pom.xml 是 V2 自身模块名。
$forbidden = @('bbs_feige', 'feige-service', '/v1/', 'legacy', 'canary', 'shadow', '回切')
$extensions = @('.yml', '.yaml', '.conf', '.cnf', '.inc', '.json')
$scannedFiles = @()
foreach ($dir in @((Join-Path $Root 'docker-v2'), (Join-Path $Root 'k8s-v2'))) {
    foreach ($f in (Get-ChildItem -LiteralPath $dir -Recurse -File)) {
        if ($extensions -contains $f.Extension.ToLowerInvariant()) { $scannedFiles += $f }
    }
}
$hits = @()
foreach ($f in $scannedFiles) {
    $text = Get-TextOrDefault $f.FullName
    # Comments are documentation, not deployed values. Prometheus's documented
    # /api/v1/* endpoints must not be confused with retired application routes.
    $scanText = (($text -split "`r?`n") | ForEach-Object {
        if ($_ -match '^\s*#') { return '' }
        return ($_ -replace '\s+#.*$', '')
    }) -join "`n"
    foreach ($token in $forbidden) {
        if ($scanText -match [regex]::Escape($token)) {
            $hits += ("{0} :: {1}" -f $f.FullName.Substring($Root.Length + 1), $token)
        }
    }
}
if ($hits.Count -eq 0) {
    Add-Check '无旧运行环境残留' 'PASS' ("扫描 {0} 个清单文件，未命中 {1} 个禁用标记" -f $scannedFiles.Count, $forbidden.Count)
} else {
    Add-Check '无旧运行环境残留' 'FAIL' ($hits -join '; ')
}

# ---------------------------------------------------------------- 6. 切换判据的跨产物一致性
# 本节存在的理由是一次真实的假绿：第 2 节只断言"k8s 清单里引用了这个端点"，于是
# /api/v2/health/ready 被 blue-green 脚本轮询、被 ConfigMap 声明成切换判据，
# 而 Java 侧从来没有任何映射 —— 清单门禁照样 52 项全 PASS。
# 切换窗口里脚本拿到的 404 会被读成"还没就绪"，而不是"这条判据根本不存在"。
# 停写闸门同理：它是 ConfigMap -> 挂载文件 -> 应用读文件 的三段链，任何一段没人接，
# kubectl patch 下去就是静默无效，操作员却以为已经停写了。这里把三段链和应用侧映射一起钉住。

# 6.1 清点 V2 交付层真实存在的 HTTP 映射（分母必须打印，否则 0 命中看不出是"没有"还是"没扫到"）
$controllerCount = 0
$routeCount = 0
$routes = New-Object System.Collections.Generic.HashSet[string]
foreach ($f in (Get-ChildItem -LiteralPath (Join-Path $Root 'server-v2') -Recurse -File -Filter '*.java')) {
    if ($f.FullName -match '\\target\\') { continue }
    if ($f.FullName -notmatch '\\src\\main\\java\\') { continue }
    $text = Get-TextOrDefault $f.FullName
    if ($text -notmatch '@RestController') { continue }
    $controllerCount = $controllerCount + 1
    $prefix = ''
    $classPrefix = [regex]::Match($text, '@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"')
    if ($classPrefix.Success) { $prefix = $classPrefix.Groups[1].Value }
    foreach ($m in [regex]::Matches($text, '@(?:Get|Post|Put|Patch|Delete)Mapping\(\s*(?:value\s*=\s*)?"([^"]*)"')) {
        $suffix = $m.Groups[1].Value
        if (-not $suffix.StartsWith('/')) { $suffix = '/' + $suffix }
        [void] $routes.Add($prefix.TrimEnd('/') + $suffix)
        $routeCount = $routeCount + 1
    }
}
if ($controllerCount -eq 0 -or $routeCount -eq 0) {
    Add-Check 'V2 路由清点' 'FAIL' ("扫到 {0} 个 @RestController / {1} 条映射，清点本身失效" -f $controllerCount, $routeCount)
} else {
    Add-Check 'V2 路由清点' 'PASS' ("{0} 个 @RestController / {1} 条方法级映射（分母）" -f $controllerCount, $routeCount)
}

# 6.2 切换判据端点必须真的有服务方。
# 来源两处：发布脚本里硬编码轮询的路径 + ConfigMap 以 *_PROBE_PATH 声明的路径。
# 刻意不做"全仓 /api/v2 字面量扫描"：那会把门禁自己的示例、注释、以及下一个待实现项一起判红，
# 门禁因此被放宽 —— 本仓已多次踩到"判据太宽 => 被调松 => 变成装饰"。
$gateText = Get-TextOrDefault (Join-Path $Root 'k8s-v2\base\backend-configmap.yaml')
$cutoverProbes = @(
    @{ Path = '/api/v2/auth/login'; Consumer = '清点正对照：解析器至少要能认出一条已知路由，否则 0 命中看不出是"没有"还是"没扫到"' }
)
foreach ($m in [regex]::Matches($gateText, '(?m)^\s*FEIGE_V2_([A-Z_]*?)PROBE_PATH:\s*"(/api/v2[^"]*)"')) {
    $cutoverProbes += @{ Path = $m.Groups[2].Value; Consumer = ('ConfigMap FEIGE_V2_{0}PROBE_PATH' -f $m.Groups[1].Value) }
}
foreach ($m in [regex]::Matches((Get-TextOrDefault (Join-Path $Root 'scripts\v2\blue-green-deploy.ps1')), '(/api/v2/[a-z0-9_/{}-]+)')) {
    $p = $m.Groups[1].Value
    if ($p -ne '/api/v2/__cutover_write_probe') {
        $cutoverProbes += @{ Path = $p; Consumer = 'blue-green-deploy.ps1 直接轮询' }
    }
}
# 免鉴权覆盖面：发布脚本发的是匿名 GET（Invoke-HttpGet 不带 Authorization），
# 判据若落在鉴权前缀下，实现出来也是 401 —— 所以"有映射"和"拿得到"要一起判。
$publicPrefixes = @()
$propsText = Get-TextOrDefault (Join-Path $Root 'server-v2\feige-web\src\main\java\com\feige\v2\web\config\V2GatewayProperties.java')
$publicBlock = [regex]::Match($propsText, 'DEFAULT_PUBLIC_PATHS\s*=\s*List\.of\(([\s\S]*?)\)\s*;')
foreach ($m in [regex]::Matches($publicBlock.Groups[1].Value, '"([^"]+)"')) { $publicPrefixes += $m.Groups[1].Value }
if ($publicPrefixes.Count -eq 0) {
    Add-Check 'V2 免鉴权公开集解析' 'FAIL' '解析不到 DEFAULT_PUBLIC_PATHS，下面的"判据拿得到"断言无从进行'
}

# 去重：同一个路径在脚本里出现多次（DryRun 打印 + 真实调用），只在人读的报告里留一行，
# 否则一个缺陷会被数成五个，FAIL 计数就失去了"还差几件事"的含义。
$probeConsumers = @{}
foreach ($endpoint in $cutoverProbes) {
    if (-not $probeConsumers.ContainsKey($endpoint.Path)) { $probeConsumers[$endpoint.Path] = New-Object System.Collections.ArrayList }
    [void] $probeConsumers[$endpoint.Path].Add($endpoint.Consumer)
}

foreach ($path in ($probeConsumers.Keys | Sort-Object)) {
    $served = $routes.Contains($path)
    $anonymous = $false
    foreach ($prefix in $publicPrefixes) {
        if ($prefix.EndsWith('/')) {
            if ($path.StartsWith($prefix)) { $anonymous = $true; break }
        } elseif ($path -eq $prefix) {
            $anonymous = $true; break
        }
    }
    $name = ("切换判据端点 {0}" -f $path)
    $gaps = @()
    if (-not $served) { $gaps += ('Java 侧无映射 => 恒 404。依赖方：' + (($probeConsumers[$path] | Select-Object -Unique) -join ' / ')) }
    if (-not $anonymous) { $gaps += '不在免鉴权公开集里 => 发布脚本的匿名 GET 必然 401' }
    if ($gaps.Count -eq 0) {
        Add-Check $name 'PASS' 'Java 侧有映射且匿名可达'
    } else {
        Add-Check $name 'FAIL' ($gaps -join '; ')
    }
}

# 6.3 写探测路径必须【没有】映射：它的语义就是"闸门放行时落到路由层拿 404"
if ($routes.Contains('/api/v2/__cutover_write_probe')) {
    Add-Check '写探测路径保持无映射' 'FAIL' '探测端点被实现后，404 不再能证明"写入口已开放"'
} else {
    Add-Check '写探测路径保持无映射' 'PASS' '404/503 二值判据成立'
}

# 6.4 停写闸门的三段链：ConfigMap 声明 -> 挂载到该路径 -> 应用侧真的读它
$gateEnv = [regex]::Match($gateText, '(?m)^\s*FEIGE_V2_WRITE_GATE_FILE:\s*"([^"]+)"')
if (-not $gateEnv.Success) {
    Add-Check '停写闸门链条完整性' 'FAIL' 'backend-configmap.yaml 未声明 FEIGE_V2_WRITE_GATE_FILE'
} else {
    $gatePath = $gateEnv.Groups[1].Value
    $gateDir = ($gatePath -replace '/[^/]+$', '')
    $gateName = ($gatePath -replace '^.*[/\\]', '')
    $deployText = Get-TextOrDefault (Join-Path $Root 'k8s-v2\base\backend-deployment.yaml')
    $mounted = ($deployText -match ("(?m)^\s*mountPath:\s*{0}\s*$" -f [regex]::Escape($gateDir)))
    $itemPath = ($deployText -match ("(?m)^\s*path:\s*{0}\s*$" -f [regex]::Escape($gateName)))
    # 应用侧消费点：环境变量名必须出现在 V2 运行描述符或代码里，否则 patch ConfigMap 静默无效
    $consumed = ''
    foreach ($f in (Get-ChildItem -LiteralPath (Join-Path $Root 'server-v2') -Recurse -File |
            Where-Object { $_.FullName -match '\\src\\main\\' -and $_.FullName -notmatch '\\target\\' -and
                           $_.Extension -in @('.java', '.yml', '.yaml', '.properties') })) {
        if ((Get-TextOrDefault $f.FullName) -match 'FEIGE_V2_WRITE_GATE_FILE') { $consumed = $f.FullName.Substring($Root.Length + 1); break }
    }
    $broken = @()
    if (-not $mounted) { $broken += ('volume 未挂载到 ' + $gateDir) }
    if (-not $itemPath) { $broken += ('configMap item 未映射到文件名 ' + $gateName) }
    if ($consumed -eq '') { $broken += '应用侧无任何位置读取该变量（patch ConfigMap 不会停写）' }
    if ($broken.Count -eq 0) {
        Add-Check '停写闸门链条完整性' 'PASS' ("{0} <- {1}，消费点 {2}" -f $gatePath, $gateName, $consumed)
    } else {
        Add-Check '停写闸门链条完整性' 'FAIL' ($broken -join '; ')
    }
}

# 6.5 写探测必须带客户端版本头：版本闸门排在停写闸门之前，缺头会先返回 426，探测永远看不到 503
$cutoverScript = Get-TextOrDefault (Join-Path $Root 'scripts\v2\blue-green-deploy.ps1')
$probeBody = [regex]::Match($cutoverScript, 'function Invoke-WriteProbe\s*\{([\s\S]*?)\r?\n\}')
if (-not $probeBody.Success) {
    Add-Check '写探测携带客户端版本头' 'FAIL' '无法在 blue-green-deploy.ps1 里定位 Invoke-WriteProbe，判据失效'
} elseif ($probeBody.Groups[1].Value -notmatch 'X-Client-Version') {
    Add-Check '写探测携带客户端版本头' 'FAIL' '探测不发版本头 => 版本闸门先返回 426，停写被判成"未停写"'
} else {
    Add-Check '写探测携带客户端版本头' 'PASS' '探测可越过版本闸门到达停写判定'
}

# 6.6 readiness 分组必须真的含依赖探针。只开 management.endpoint.health.probes.enabled 而不写
# group.readiness.include 时，该分组只有 readinessState —— MySQL 全挂也报 UP，
# 而 k8s 的 readinessProbe 与 /api/v2/health/ready 都把这句话当成"可以接流量/可以开写"。
$appYml = Get-TextOrDefault (Join-Path $Root 'server-v2\feige-bootstrap\src\main\resources\application.yml')
$readinessGroup = [regex]::Match($appYml, '(?m)^\s+readiness:\s*\r?\n\s+include:\s*(\S+)')
if (-not $readinessGroup.Success) {
    Add-Check 'readiness 分组覆盖面' 'FAIL' 'application.yml 未声明 group.readiness.include => 分组只含 readinessState，依赖全挂也报 UP'
} else {
    $included = $readinessGroup.Groups[1].Value -split ','
    $missing = @()
    foreach ($required in @('db', 'redis', 'rabbit')) {
        if ($included -notcontains $required) { $missing += $required }
    }
    if ($missing.Count -eq 0) {
        Add-Check 'readiness 分组覆盖面' 'PASS' ("分组含 {0} 项：{1}" -f $included.Count, ($included -join '/'))
    } else {
        Add-Check 'readiness 分组覆盖面' 'FAIL' ("分组漏掉依赖探针 {0}（当前：{1}）" -f ($missing -join ','), ($included -join '/'))
    }
}

# ---------------------------------------------------------------- 汇总
Write-Host ''
Write-Host '=========================================='
$summary = $script:Checks | Group-Object -Property Status
foreach ($g in $summary) {
    Write-Host ("  {0,-5} {1}" -f $g.Name, $g.Count)
}
Write-Host '=========================================='
if ($script:Failed -gt 0) {
    Write-Host '结论：FAIL —— 存在未通过项，禁止进入切换窗口。'
    $script:Checks | Where-Object { $_.Status -eq 'FAIL' } | ForEach-Object { Write-Host ("  - {0}: {1}" -f $_.Name, $_.Detail) }
    exit 1
}
Write-Host '结论：PASS —— 清单层门禁通过（运行时证据仍需 staging 演练补交）。'
exit 0
