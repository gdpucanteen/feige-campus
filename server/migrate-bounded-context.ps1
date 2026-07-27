# Bounded Context Migration Script
# Reorganize flat package structure into domain-based bounded context packages

$ErrorActionPreference = "Stop"
$basePath = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\main\java\com\feige\service"

# ============================================================
# 1. Entity -> Domain mapping
# ============================================================
$EntityDomain = @{
    'User' = 'user'; 'UserPhone' = 'user'; 'UserSchool' = 'user'; 'UserTag' = 'user'
    'UserRecord' = 'user'; 'Token' = 'user'; 'Vip' = 'user'; 'LoginRecord' = 'user'
    'LoginStatistics' = 'user'; 'School' = 'user'; 'SchoolCampus' = 'user'; 'SchoolInfo' = 'user'
    'Sign' = 'user'; 'Focus' = 'user'; 'FocusBan' = 'user'; 'FocusSearchRecord' = 'user'
    'UserInfoCard' = 'user'; 'InfoCard' = 'user'
    'Content' = 'content'; 'Comment' = 'content'; 'CommentKeyWord' = 'content'
    'ContentKeyWord' = 'content'; 'Plate' = 'content'; 'BbsConfig' = 'content'
    'Admire' = 'content'; 'HotPostLibrary' = 'content'; 'HotPostUser' = 'content'
    'CrossSchoolContent' = 'content'; 'BlockRecord' = 'content'; 'Vote' = 'content'
    'VoteResult' = 'content'; 'Inform' = 'content'; 'Mark' = 'content'; 'ShortUrl' = 'content'
    'Cate' = 'content'; 'UserContent' = 'content'; 'UserPlate' = 'content'; 'SearchRecord' = 'content'
    'ErrandOrder' = 'errand'; 'ErrandRider' = 'errand'; 'RiderBalanceRecord' = 'errand'
    'TaskOrder' = 'errand'; 'TaskOrderApplicant' = 'errand'; 'TaskChat' = 'errand'
    'Secondhand' = 'trade'; 'SecondHandChat' = 'trade'; 'SecondHandRider' = 'trade'
    'SecondHandBalanceRecord' = 'trade'; 'ExchangeItem' = 'trade'
    'ExchangeRecord' = 'trade'; 'UserSecondHand' = 'trade'
    'Party' = 'social'; 'PartyJoin' = 'social'; 'PartyKind' = 'social'; 'PartyChatLog' = 'social'
    'GroupMember' = 'social'; 'SevenDayCouple' = 'social'; 'SevenDayPerson' = 'social'
    'SevenDaySquare' = 'social'; 'SignUpActivity' = 'social'; 'SignUpInfo' = 'social'
    'AdvSignUp' = 'social'; 'ActivityOwner' = 'social'; 'Chat' = 'social'
    'BlindBoxRecord' = 'social'; 'BlindBoxUnpackRecord' = 'social'
    'LotteryActivity' = 'social'; 'LotteryParticipant' = 'social'; 'LotteryPrize' = 'social'
    'InviteCodeLottery' = 'social'; 'InviteCodeParticipant' = 'social'
    'ClockInActivity' = 'social'; 'ClockInRecord' = 'social'; 'CheckRecord' = 'social'
    'ScoreRecord' = 'social'; 'Reward' = 'social'; 'SubscriptionCount' = 'social'
    'SubscriptionLog' = 'social'; 'UserAdv' = 'social'; 'UserOrder' = 'social'; 'UserRating' = 'social'
    'PayConfig' = 'payment'; 'PayRecord' = 'payment'
    'AIAgentRecord' = 'ai'; 'AISearchRecord' = 'ai'; 'AIToken' = 'ai'
    'AITokenChangeRecord' = 'ai'; 'CozeDataset' = 'ai'; 'CozeDocument' = 'ai'
    'RagSchoolConfig' = 'ai'; 'RagUploadLog' = 'ai'; 'ExamineQuestion' = 'ai'
    'CourseSchedule' = 'course'; 'CourseTable' = 'course'
    'UserCourseConfig' = 'course'; 'UserCourseRemind' = 'course'
    'RatingCategory' = 'rating'; 'RatingLike' = 'rating'
    'RatingObject' = 'rating'; 'RatingStatistics' = 'rating'
    'OperationRecord' = 'operation'; 'PageTemplate' = 'operation'
    'Advertisement' = 'operation'; 'PopupNoRemind' = 'operation'; 'Remind' = 'operation'
}

# Special service name -> domain mapping
$SpecialServiceDomain = @{
    'CourseImportService' = 'course'; 'CourseImportServiceImpl' = 'course'
    'EduSystemService' = 'course'; 'EduSystemServiceImpl' = 'course'
    'EsSearchService' = 'ai'; 'EsSearchServiceImpl' = 'ai'
    'CozeService' = 'ai'; 'CozeServiceImpl' = 'ai'
    'SearchService' = 'content'; 'SearchServiceImpl' = 'content'
    'WalletService' = 'payment'; 'WalletServiceImpl' = 'payment'
    'PaymentService' = 'payment'; 'PaymentServiceImpl' = 'payment'
    'PayConfigService' = 'payment'; 'PayConfigServiceImpl' = 'payment'
    'SocialFeatureService' = 'social'; 'SocialFeatureServiceImpl' = 'social'
    'WeChatSubscribeService' = 'social'; 'WeChatSubscribeServiceImpl' = 'social'
    'WeChatWorkService' = 'social'; 'WeChatWorkServiceImpl' = 'social'
    'WeChatContentModerationService' = 'content'
    'OperationManagementService' = 'operation'; 'OperationManagementServiceImpl' = 'operation'
    'PageTemplateService' = 'operation'; 'PageTemplateServiceImpl' = 'operation'
    'RemindService' = 'operation'; 'RemindServiceImpl' = 'operation'
}

# ============================================================
# 2. Function to get domain from class name
# ============================================================
function Get-ClassDomain($className) {
    if ($SpecialServiceDomain.ContainsKey($className)) {
        return $SpecialServiceDomain[$className]
    }
    $baseName = $className
    if ($className -match '^(.+)ServiceImpl$') {
        $baseName = $Matches[1]
    } elseif ($className -match '^(.+)Service$') {
        $baseName = $Matches[1]
    } elseif ($className -match '^(.+)Mapper$') {
        $baseName = $Matches[1]
    }
    if ($EntityDomain.ContainsKey($baseName)) {
        return $EntityDomain[$baseName]
    }
    if ($baseName -match '^(.+)Service$') {
        $entityName = $Matches[1]
        if ($EntityDomain.ContainsKey($entityName)) {
            return $EntityDomain[$entityName]
        }
    }
    return $null
}

# ============================================================
# 3. Collect files to move
# ============================================================
$filesToMove = @()
$unmappedFiles = @()

# Process entity directory
$entityDir = Join-Path $basePath "entity"
if (Test-Path $entityDir) {
    Get-ChildItem $entityDir -Filter *.java | ForEach-Object {
        $className = [System.IO.Path]::GetFileNameWithoutExtension($_.Name)
        $domain = Get-ClassDomain $className
        if ($domain) {
            $filesToMove += @{
                FilePath = $_.FullName
                FileName = $_.Name
                ClassName = $className
                Domain = $domain
                SubPackage = 'entity'
                OldPackage = 'com.feige.service.entity'
                NewPackage = "com.feige.service.domain.$domain.entity"
            }
        } else {
            $unmappedFiles += $_.FullName
        }
    }
}

# Process mapper directory
$mapperDir = Join-Path $basePath "mapper"
if (Test-Path $mapperDir) {
    Get-ChildItem $mapperDir -Filter *.java | ForEach-Object {
        $className = [System.IO.Path]::GetFileNameWithoutExtension($_.Name)
        $domain = Get-ClassDomain $className
        if ($domain) {
            $filesToMove += @{
                FilePath = $_.FullName
                FileName = $_.Name
                ClassName = $className
                Domain = $domain
                SubPackage = 'mapper'
                OldPackage = 'com.feige.service.mapper'
                NewPackage = "com.feige.service.domain.$domain.mapper"
            }
        } else {
            $unmappedFiles += $_.FullName
        }
    }
}

# Process service directory
$serviceDir = Join-Path $basePath "service"
if (Test-Path $serviceDir) {
    Get-ChildItem $serviceDir -Filter *.java | ForEach-Object {
        $className = [System.IO.Path]::GetFileNameWithoutExtension($_.Name)
        $domain = Get-ClassDomain $className
        if ($domain) {
            $filesToMove += @{
                FilePath = $_.FullName
                FileName = $_.Name
                ClassName = $className
                Domain = $domain
                SubPackage = 'service'
                OldPackage = 'com.feige.service.service'
                NewPackage = "com.feige.service.domain.$domain.service"
            }
        } else {
            $unmappedFiles += $_.FullName
        }
    }
}

# Process service\impl directory
$implDir = Join-Path $basePath "service\impl"
if (Test-Path $implDir) {
    Get-ChildItem $implDir -Filter *.java | ForEach-Object {
        $className = [System.IO.Path]::GetFileNameWithoutExtension($_.Name)
        $domain = Get-ClassDomain $className
        if ($domain) {
            $filesToMove += @{
                FilePath = $_.FullName
                FileName = $_.Name
                ClassName = $className
                Domain = $domain
                SubPackage = 'service.impl'
                OldPackage = 'com.feige.service.service.impl'
                NewPackage = "com.feige.service.domain.$domain.service.impl"
            }
        } else {
            $unmappedFiles += $_.FullName
        }
    }
}

Write-Host "=== Migration Plan ===" -ForegroundColor Cyan
Write-Host "Files to move: $($filesToMove.Count)"
Write-Host "Unmapped files: $($unmappedFiles.Count)"
if ($unmappedFiles.Count -gt 0) {
    Write-Host "`nUnmapped files:" -ForegroundColor Yellow
    $unmappedFiles | ForEach-Object { Write-Host "  $_" }
}

# Stats by domain
$domainStats = @{}
$filesToMove | ForEach-Object {
    $d = $_.Domain
    if (-not $domainStats.ContainsKey($d)) { $domainStats[$d] = 0 }
    $domainStats[$d]++
}
Write-Host "`nFiles per domain:" -ForegroundColor Green
$domainStats.GetEnumerator() | Sort-Object Name | ForEach-Object {
    Write-Host "  $($_.Key): $($_.Value) files"
}

# ============================================================
# 4. Build import mapping table
# ============================================================
$ImportMapping = @{}
foreach ($item in $filesToMove) {
    $ImportMapping[$item.ClassName] = @{
        OldPackage = $item.OldPackage
        NewPackage = $item.NewPackage
    }
}

# ============================================================
# 5. Execute file migration
# ============================================================
Write-Host "`n=== Moving Files ===" -ForegroundColor Cyan
$movedCount = 0

foreach ($item in $filesToMove) {
    $newDir = Join-Path $basePath "domain\$($item.Domain)\$($item.SubPackage)"
    $newPath = Join-Path $newDir $item.FileName

    if (-not (Test-Path $newDir)) {
        New-Item -ItemType Directory -Path $newDir -Force | Out-Null
    }

    $content = Get-Content $item.FilePath -Raw -Encoding UTF8

    # Update package declaration
    $oldPkgDecl = 'package ' + $item.OldPackage + ';'
    $newPkgDecl = 'package ' + $item.NewPackage + ';'
    $content = $content.Replace($oldPkgDecl, $newPkgDecl)

    [System.IO.File]::WriteAllText($newPath, $content, [System.Text.Encoding]::UTF8)
    Remove-Item $item.FilePath -Force
    $movedCount++
}

Write-Host "Moved $movedCount files" -ForegroundColor Green

# ============================================================
# 6. Update all import statements in all Java files
# ============================================================
Write-Host "`n=== Updating Imports ===" -ForegroundColor Cyan

$allJavaFiles = Get-ChildItem "C:\Users\Admin\Desktop\feige-campus\server" -Recurse -Filter *.java |
    Where-Object { $_.FullName -notmatch 'target' }

$updatedFiles = 0

# Sort by class name length descending to avoid partial matches
$sortedKeys = $ImportMapping.Keys | Sort-Object { $_.Length } -Descending

foreach ($javaFile in $allJavaFiles) {
    $content = Get-Content $javaFile.FullName -Raw -Encoding UTF8
    $originalContent = $content
    $modified = $false

    foreach ($className in $sortedKeys) {
        $mapping = $ImportMapping[$className]
        $oldPkg = $mapping.OldPackage
        $newPkg = $mapping.NewPackage

        # Replace import statement
        $oldImport = 'import ' + $oldPkg + '.' + $className + ';'
        $newImport = 'import ' + $newPkg + '.' + $className + ';'
        if ($content.Contains($oldImport)) {
            $content = $content.Replace($oldImport, $newImport)
            $modified = $true
        }

        # Replace fully qualified name references
        $oldFqn = $oldPkg + '.' + $className
        $newFqn = $newPkg + '.' + $className
        $pattern = [regex]::Escape($oldFqn) + '(?![A-Za-z0-9_])'
        $regexResult = [regex]::Matches($content, $pattern)
        if ($regexResult.Count -gt 0) {
            $content = [regex]::Replace($content, $pattern, [System.Text.RegularExpressions.MatchEvaluator]{ param($m) return $newFqn })
            $modified = $true
        }
    }

    if ($modified) {
        [System.IO.File]::WriteAllText($javaFile.FullName, $content, [System.Text.Encoding]::UTF8)
        $updatedFiles++
    }
}

Write-Host "Updated imports in $updatedFiles files" -ForegroundColor Green

# ============================================================
# 7. Clean up empty directories
# ============================================================
Write-Host "`n=== Cleaning Up ===" -ForegroundColor Cyan

$oldDirs = @(
    (Join-Path $basePath "entity"),
    (Join-Path $basePath "mapper"),
    (Join-Path $basePath "service\impl")
)
foreach ($dir in $oldDirs) {
    if (Test-Path $dir) {
        $remaining = Get-ChildItem $dir -Filter *.java -ErrorAction SilentlyContinue
        if (-not $remaining -or $remaining.Count -eq 0) {
            Remove-Item $dir -Force -Recurse -ErrorAction SilentlyContinue
            Write-Host "  Deleted empty dir: $dir"
        } else {
            Write-Host "  Dir not empty, kept: $dir ($($remaining.Count) files remain)" -ForegroundColor Yellow
        }
    }
}

# Check service dir
$svcDir = Join-Path $basePath "service"
if (Test-Path $svcDir) {
    $remaining = Get-ChildItem $svcDir -Filter *.java -ErrorAction SilentlyContinue
    $subDirs = Get-ChildItem $svcDir -Directory -ErrorAction SilentlyContinue
    if ((-not $remaining -or $remaining.Count -eq 0) -and (-not $subDirs -or $subDirs.Count -eq 0)) {
        Remove-Item $svcDir -Force -Recurse -ErrorAction SilentlyContinue
        Write-Host "  Deleted empty dir: $svcDir"
    }
}

Write-Host "`n=== Migration Complete ===" -ForegroundColor Green
Write-Host "Total: moved $movedCount files, updated imports in $updatedFiles files"
