# GAP2 batching script: parse 覆盖率重算.md table, categorize, batch
$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09'
$src = Join-Path $root '_tools\覆盖率重算.md'
$invDir = Join-Path $root '_inventory'

$lines = Get-Content -LiteralPath $src -Encoding UTF8
$items = @()
foreach ($ln in $lines) {
    if ($ln -notmatch '^\|\s*`') { continue }
    # split by |
    $parts = $ln -split '\|'
    # parts[0] empty, parts[1]=path, parts[2]=slice, parts[3]=module, parts[4]=total, parts[5]=read_to, parts[6]=gap, parts[7]=reason(optional)
    if ($parts.Count -lt 7) { continue }
    $path = $parts[1].Trim().Trim('`').Trim()
    $slice = $parts[2].Trim()
    $module = $parts[3].Trim()
    $total = 0; [int]::TryParse($parts[4].Trim(), [ref]$total) | Out-Null
    $readTo = 0; [int]::TryParse($parts[5].Trim(), [ref]$readTo) | Out-Null
    $gap = 0; [int]::TryParse($parts[6].Trim(), [ref]$gap) | Out-Null
    $reason = ''
    if ($parts.Count -ge 8) { $reason = $parts[7].Trim() }
    if ($gap -le 0) { continue }
    # exempt files: reason column non-empty
    $isExempt = -not [string]::IsNullOrWhiteSpace($reason)
    $items += [PSCustomObject]@{
        Path=$path; Slice=$slice; Module=$module; Total=$total; ReadTo=$readTo; Gap=$gap; Reason=$reason; Exempt=$isExempt
    }
}

Write-Host "Parsed rows with gap>0: $($items.Count)"
$core = $items | Where-Object { -not $_.Exempt }
$exempt = $items | Where-Object { $_.Exempt }
Write-Host "Core (must read): $($core.Count), Exempt: $($exempt.Count)"

# Categorize priority
function Get-Priority($p) {
    # P4: i18n locale json dictionaries
    if ($p -match 'packages/i18n/src/locales/.*\.json$') { return 4 }
    # P5: generated artifacts / scripts in i18n (check-*.mjs)
    if ($p -match 'packages/i18n/scripts/') { return 5 }
    if ($p -match 'packages/i18n/package\.json$' -or $p -match 'packages/i18n/tsconfig\.json$' -or $p -match 'packages/i18n/turbo\.json$') { return 5 }
    # P3: tests FIRST (src/test, *.spec.ts) — must be checked before P1 views/pages
    if ($p -match '/src/test/') { return 3 }
    if ($p -match '\.spec\.ts$') { return 3 }
    if ($p -match '\.deep\.spec\.ts$') { return 3 }
    # P2: migrations / config (Flyway, application.yml, pom)
    if ($p -match 'db/migration/') { return 2 }
    if ($p -match 'application\.yml$') { return 2 }
    if ($p -match 'bootstrap/pom\.xml$') { return 2 }
    # P1: business source code
    # server-v2 main (non-test)
    if ($p -match 'server-v2/.*/src/main/') { return 1 }
    # mini-program pages/services (non-spec)
    if ($p -match 'apps/mini-program/src/v2/pages') { return 1 }
    if ($p -match 'apps/mini-program/src/v2/services/') { return 1 }
    # admin views (non-spec)
    if ($p -match 'apps/admin/src/v2/views/') { return 1 }
    # P3: other shared / infra / lowcode source
    return 3
}

foreach ($it in $core) { $it | Add-Member -NotePropertyName Pri -NotePropertyValue (Get-Priority $it.Path) -Force }

# Sort: priority asc, then gap desc (biggest gaps first within priority)
$sorted = $core | Sort-Object Pri, @{Expression='Gap'; Descending=$true}

# Batch: <=45 files, <=12000 lines
$batches = @()
$cur = @()
$curLines = 0
foreach ($it in $sorted) {
    if ($cur.Count -gt 0 -and ($cur.Count -ge 45 -or ($curLines + $it.Gap) -gt 12000)) {
        $batches += ,@($cur)
        $cur = @()
        $curLines = 0
    }
    $cur += $it
    $curLines += $it.Gap
}
if ($cur.Count -gt 0) { $batches += ,@($cur) }

Write-Host "Total batches: $($batches.Count)"

# Write batch files
$batchSummary = @()
for ($i=0; $i -lt $batches.Count; $i++) {
    $b = $batches[$i]
    $num = $i + 1
    $fname = "GAP2-b$num.txt"
    $fpath = Join-Path $invDir $fname
    $sb = New-Object System.Text.StringBuilder
    foreach ($it in $b) {
        [void]$sb.AppendLine("GAP|$($it.Module)|$($it.Path)|$($it.Gap)|$($it.ReadTo)")
    }
    [System.IO.File]::WriteAllText($fpath, $sb.ToString(), (New-Object System.Text.UTF8Encoding($false)))
    $bLines = ($b | Measure-Object Gap -Sum).Sum
    $bPri = ($b | Select-Object -First 1).Pri
    $bModule = ($b | Group-Object Module | Sort-Object Count -Descending | Select-Object -First 1).Name
    $batchSummary += [PSCustomObject]@{
        Batch="GAP2-b$num"; Files=$b.Count; Lines=$bLines; Pri=$bPri; MainModule=$bModule
    }
    Write-Host "GAP2-b$num : $($b.Count) files, $bLines lines, pri=$bPri, module=$bModule"
}

# Output summary CSV for the plan
$planPath = Join-Path $root '_tools\GAP2-batch-summary.csv'
$batchSummary | Export-Csv -LiteralPath $planPath -NoTypeInformation -Encoding UTF8

Write-Host "Done. Batches: $($batches.Count)"
