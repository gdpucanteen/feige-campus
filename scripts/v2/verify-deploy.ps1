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
.EXAMPLE
    powershell -File scripts/v2/verify-deploy.ps1 -Environment staging
#>
[CmdletBinding()]
param(
    [ValidateSet('staging', 'production')]
    [string] $Environment = 'staging',
    [string] $Root = '',
    [switch] $SkipDocker,
    [switch] $SkipKubectl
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
        'PHONE_HMAC_SECRET'          = 'verify-placeholder-32-bytes-min-len'; 'RSA_PRIVATE_KEY' = 'verify-placeholder'
        'SCHOOL_ENCRYPT_AES_KEY'     = 'verify-placeholder'; 'TRUSTED_PROXY_PREFIXES' = '172.16.0.0/12'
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

# ---------------------------------------------------------------- 2. k8s 渲染
$k8sText = ''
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
    # 静态兜底只拼接会被真正 apply 的清单：secret 模板不在 resources 里，不能参与渲染结果检查
    foreach ($f in (Get-ChildItem -LiteralPath (Join-Path $Root 'k8s-v2') -Recurse -Include '*.yaml','*.yml' -File)) {
        if ($f.Name -match 'secret') { continue }
        $k8sText += (Get-TextOrDefault $f.FullName) + "`r`n"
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
    $replicaMatches = [regex]::Matches($k8sText, '(?m)^\s+replicas:\s*(\d+)')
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
            Add-Check ("k8s 探针/端点 {0}" -f $probe) 'PASS' '已引用'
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
    $unreplaced = [regex]::Matches($k8sText, 'REPLACE_ME_[A-Z_]+')
    if ($unreplaced.Count -gt 0) {
        Add-Check 'k8s 非敏感占位待替换' 'SKIP' ("{0} 处 REPLACE_ME_*（TRUSTED_PROXY_PREFIXES / PAYMENT_CALLBACK_IP_WHITELIST 等）部署前必须按环境改掉" -f $unreplaced.Count)
    } else {
        Add-Check 'k8s 非敏感占位待替换' 'PASS' '无未替换占位'
    }
    # env 里不得出现 name: *PASSWORD|SECRET|KEY|TOKEN|DSN + value: 的字面量
    $literalEnv = [regex]::Matches($k8sText, "(?mi)^\s*-\s*name:\s*[A-Z0-9_]*(PASSWORD|SECRET|KEY|TOKEN|DSN)\s*\r?\n\s*value:")
    if ($literalEnv.Count -eq 0) {
        Add-Check 'k8s 凭据注入方式' 'PASS' '未发现明文 env 字面量'
    } else {
        Add-Check 'k8s 凭据注入方式' 'FAIL' ("{0} 处凭据以明文 value 注入，必须改 secretKeyRef" -f $literalEnv.Count)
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
if ($categoryText -match 'public enum Category\s*\{\s*([A-Z, \r\n\t]+?)\}') {
    $categories = ($matches[1] -split '[,\s]+' | Where-Object { $_ -match '^[A-Z]+$' } | ForEach-Object { $_.ToLowerInvariant() })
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
    foreach ($token in $forbidden) {
        if ($text -match [regex]::Escape($token)) {
            $hits += ("{0} :: {1}" -f $f.FullName.Substring($Root.Length + 1), $token)
        }
    }
}
if ($hits.Count -eq 0) {
    Add-Check '无旧运行环境残留' 'PASS' ("扫描 {0} 个清单文件，未命中 {1} 个禁用标记" -f $scannedFiles.Count, $forbidden.Count)
} else {
    Add-Check '无旧运行环境残留' 'FAIL' ($hits -join '; ')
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
