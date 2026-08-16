# =====================================================
# 肥哥校园 — 开发环境一键启动脚本 (PowerShell)
# 功能:
#   1. 检查 .env 文件是否存在，不存在则从 .env.example 复制
#   2. 生成随机密钥（JWT/HMAC/密码）填充 .env 中的占位符
#   3. 使用 docker-compose.dev.yml 启动基础设施（MySQL+Redis+ES+RabbitMQ）
#   4. 等待健康检查通过
#   5. 提示开发者后端/前端的启动命令
# =====================================================

param(
    [switch]$SkipInfra,
    [switch]$BuildBackend,
    [switch]$BuildAdmin,
    [switch]$BuildAll
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ProjectRoot

function Write-Step($msg) { Write-Host "[STEP] $msg" -ForegroundColor Cyan }
function Write-OK($msg)   { Write-Host "[OK]   $msg" -ForegroundColor Green }
function Write-Warn($msg) { Write-Host "[WARN] $msg" -ForegroundColor Yellow }
function Write-Err($msg)  { Write-Host "[ERR]  $msg" -ForegroundColor Red }

# =====================================================
# 1. 检查/生成 .env 文件
# =====================================================
Write-Step "检查 .env 文件..."

$EnvFile = Join-Path $ProjectRoot ".env"
$EnvExample = Join-Path $ProjectRoot ".env.example"

if (-not (Test-Path $EnvFile)) {
    if (Test-Path $EnvExample) {
        Copy-Item $EnvExample $EnvFile
        Write-Warn "已从 .env.example 复制创建 .env 文件，正在生成随机密钥..."
    } else {
        Write-Err "未找到 .env 或 .env.example 文件"
        exit 1
    }

    $envContent = Get-Content $EnvFile -Raw

    # 生成随机密钥
    $jwtAccess = -join ((48..122) | Get-Random -Count 48 | ForEach-Object { [char]$_ })
    $jwtRefresh = -join ((48..122) | Get-Random -Count 48 | ForEach-Object { [char]$_ })
    $hmacSecret = -join ((48..122) | Get-Random -Count 48 | ForEach-Object { [char]$_ })
    $mysqlPwd = -join ((48..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
    $redisPwd = -join ((48..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
    $rabbitPwd = -join ((48..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
    $appPwd = -join ((48..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
    $esPwd = -join ((48..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })

    $envContent = $envContent -replace 'your_jwt_access_secret_at_least_32_chars_long', $jwtAccess
    $envContent = $envContent -replace 'your_jwt_refresh_secret_at_least_32_chars_long', $jwtRefresh
    $envContent = $envContent -replace 'your_phone_hmac_secret_at_least_32_chars', $hmacSecret
    $envContent = $envContent -replace 'your_strong_mysql_password_here', $mysqlPwd
    $envContent = $envContent -replace 'your_feige_app_password_here', $appPwd
    $envContent = $envContent -replace 'your_strong_redis_password_here', $redisPwd
    $envContent = $envContent -replace 'your_strong_rabbitmq_password_here', $rabbitPwd
    $envContent = $envContent -replace 'your_strong_es_password_here', $esPwd

    Set-Content $EnvFile $envContent -Encoding UTF8
    Write-OK ".env 文件已生成，密钥已自动填充"
} else {
    Write-OK ".env 文件已存在"
}

# =====================================================
# 2. 启动基础设施
# =====================================================
if (-not $SkipInfra) {
    Write-Step "启动基础设施 (MySQL + Redis + ES + RabbitMQ)..."

    docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d mysql redis elasticsearch rabbitmq

    if ($LASTEXITCODE -ne 0) {
        Write-Err "Docker Compose 启动失败，请检查 Docker 是否运行"
        exit 1
    }

    Write-Step "等待服务健康检查通过..."
    $maxWait = 120
    $waited = 0
    while ($waited -lt $maxWait) {
        $healthy = docker compose -f docker-compose.yml ps --format json 2>$null | Select-String "healthy"
        $mysqlOk = docker inspect --format='{{.State.Health.Status}}' feige-mysql 2>$null
        $redisOk = docker inspect --format='{{.State.Health.Status}}' feige-redis 2>$null

        if ($mysqlOk -eq "healthy" -and $redisOk -eq "healthy") {
            Write-OK "MySQL 和 Redis 健康检查通过"
            break
        }

        Start-Sleep -Seconds 5
        $waited += 5
        Write-Host "  等待中... ($waited/$maxWait)s MySQL=$mysqlOk Redis=$redisOk"
    }

    if ($waited -ge $maxWait) {
        Write-Warn "部分服务可能尚未就绪，请手动检查: docker compose ps"
    }
}

# =====================================================
# 3. 构建和启动后端/前端
# =====================================================
if ($BuildAll -or $BuildBackend) {
    Write-Step "构建并启动后端..."
    docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build backend
    Write-OK "后端已启动: http://localhost:8082"
}

if ($BuildAll -or $BuildAdmin) {
    Write-Step "构建并启动管理后台..."
    docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build admin
    Write-OK "管理后台已启动: http://localhost"
}

# =====================================================
# 4. 显示服务端口和访问信息
# =====================================================
Write-Host ""
Write-Host "========================================" -ForegroundColor Cyan
Write-Host "  肥哥校园 — 开发环境信息" -ForegroundColor Cyan
Write-Host "========================================" -ForegroundColor Cyan
Write-Host "  MySQL:      localhost:3306  (bbs_feige)" -ForegroundColor White
Write-Host "  Redis:      localhost:6379" -ForegroundColor White
Write-Host "  ES:         localhost:9200" -ForegroundColor White
Write-Host "  RabbitMQ:   localhost:5672 (管理:15672)" -ForegroundColor White
if ($BuildAll -or $BuildBackend) {
    Write-Host "  后端API:    http://localhost:8082" -ForegroundColor Green
}
if ($BuildAll -or $BuildAdmin) {
    Write-Host "  管理后台:   http://localhost" -ForegroundColor Green
}
Write-Host ""
Write-Host "  本地开发后端: cd server; mvn spring-boot:run -Dspring-boot.run.profiles=dev" -ForegroundColor Yellow
Write-Host "  本地开发前端: cd apps/admin; pnpm dev" -ForegroundColor Yellow
Write-Host "========================================" -ForegroundColor Cyan
