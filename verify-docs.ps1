param()
$ErrorActionPreference = 'Stop'
$files = Get-ChildItem 'C:\Users\Admin\Desktop\feige-campus-*.md'
$f1 = ($files | Where-Object { $_.Length -gt 100000 }).FullName
$f2 = ($files | Where-Object { $_.Length -le 100000 }).FullName
Write-Host ('DOC1 = ' + $f1)
Write-Host ('DOC2 = ' + $f2)

Write-Host '===== [1] D-number definitions in DOC1 ====='
$lines = Get-Content $f1 -Encoding UTF8
$defs = @{}
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '^\|\s*D(\d{2,3})\s*\|') {
        $n = [int]$Matches[1]
        if ($defs.ContainsKey($n)) { $defs[$n] += @($i + 1) } else { $defs[$n] = @($i + 1) }
    }
}
Write-Host ('definition rows count: ' + $defs.Count)
$dup = $defs.GetEnumerator() | Where-Object { $_.Value.Count -gt 1 } | Sort-Object Name
if ($dup) { Write-Host 'DUPLICATES:'; $dup | ForEach-Object { Write-Host ('  D' + $_.Name + ' -> lines ' + ($_.Value -join ',')) } } else { Write-Host 'no duplicate definitions' }
$missing = @()
for ($n = 1; $n -le 170; $n++) { if (-not $defs.ContainsKey($n)) { $missing += $n } }
if ($missing.Count -eq 0) { Write-Host 'D01-D170 continuous, no gaps' } else { Write-Host ('MISSING: ' + ($missing -join ',')) }
$extra = $defs.Keys | Where-Object { $_ -gt 170 }
if ($extra) { Write-Host ('definitions beyond D170: ' + ($extra -join ',')) }

Write-Host ''
Write-Host '===== [2] dangling D references in DOC1 ====='
$allRefs = @{}
for ($i = 0; $i -lt $lines.Count; $i++) {
    $ms = [regex]::Matches($lines[$i], 'D(\d{2,3})')
    foreach ($m in $ms) {
        $n = [int]$m.Groups[1].Value
        if (-not $allRefs.ContainsKey($n)) { $allRefs[$n] = @() }
        $allRefs[$n] += ($i + 1)
    }
}
$dangling = $allRefs.Keys | Where-Object { $_ -le 170 -and -not $defs.ContainsKey($_) } | Sort-Object
if ($dangling) {
    Write-Host 'referenced but undefined:'
    foreach ($d in $dangling) { Write-Host ('  D' + $d + ' at lines ' + (($allRefs[$d] | Select-Object -First 8) -join ',')) }
} else { Write-Host 'all references resolve' }
$over = $allRefs.Keys | Where-Object { $_ -gt 170 } | Sort-Object
if ($over) { Write-Host ('refs > D170: ' + (($over | ForEach-Object { 'D' + $_ }) -join ',')) }

Write-Host ''
Write-Host '===== [4] blindbox mentions ====='
foreach ($f in @($f1, $f2)) {
    Write-Host ('--- ' + (Split-Path $f -Leaf))
    $ls = Get-Content $f -Encoding UTF8
    for ($i = 0; $i -lt $ls.Count; $i++) {
        if ($ls[$i] -match 'blind[-_]?box' -or $ls[$i] -match '\u76f2\u76d2') {
            $t = $ls[$i].Trim()
            Write-Host ('  L' + ($i + 1) + ': ' + $t.Substring(0, [Math]::Min(110, $t.Length)))
        }
    }
}

Write-Host ''
Write-Host '===== [5] mvn commands ====='
foreach ($f in @($f1, $f2)) {
    Write-Host ('--- ' + (Split-Path $f -Leaf))
    $ls = Get-Content $f -Encoding UTF8
    for ($i = 0; $i -lt $ls.Count; $i++) {
        if ($ls[$i] -match 'mvn\b') {
            $hasFlag = $ls[$i] -match 'Denforcer\.skip=true'
            $tag = $(if ($hasFlag) { 'OK    ' } else { 'NOFLAG' })
            $t = $ls[$i].Trim()
            Write-Host ('  [' + $tag + '] L' + ($i + 1) + ': ' + $t.Substring(0, [Math]::Min(140, $t.Length)))
        }
    }
}

Write-Host ''
Write-Host '===== [5b] Sonar mentions in DOC1 ====='
$ls = Get-Content $f1 -Encoding UTF8
for ($i = 0; $i -lt $ls.Count; $i++) {
    if ($ls[$i] -match 'Sonar') { $t = $ls[$i].Trim(); Write-Host ('  L' + ($i + 1) + ': ' + $t.Substring(0, [Math]::Min(140, $t.Length))) }
}

Write-Host ''
Write-Host '===== [6] iron-rule phrasing line numbers ====='
foreach ($f in @($f1, $f2)) {
    Write-Host ('--- ' + (Split-Path $f -Leaf))
    $ls = Get-Content $f -Encoding UTF8
    $hits = @()
    for ($i = 0; $i -lt $ls.Count; $i++) {
        if ($ls[$i] -match '\u517c\u5bb9\u6027\u9002\u914d' -or $ls[$i] -match '\u4e0d\u7559\u517c\u5bb9' -or $ls[$i] -match '\u4e0d\u8bbe\u53cc\u8f68' -or $ls[$i] -match '\u4e0d\u7559\u53cc\u8f68' -or $ls[$i] -match '\u9700\u517c\u5bb9.{0,8}\u91cd\u5199' -or $ls[$i] -match '\u51e1\u9700\u517c\u5bb9.{0,8}\u91cd\u5199') { $hits += ($i + 1) }
    }
    Write-Host ('  lines: ' + ($hits -join ','))
}

Write-Host ''
Write-Host '===== [8] readonly constraint lines in DOC1 ====='
$ls = Get-Content $f1 -Encoding UTF8
for ($i = 0; $i -lt $ls.Count; $i++) {
    if ($ls[$i] -match '\u53ea\u8bfb' -or $ls[$i] -match '\u4e25\u7981\u4fee\u6539' -or $ls[$i] -match '\u5b9e\u65bd\u9636\u6bb5\u4f7f\u7528') {
        $t = $ls[$i].Trim()
        Write-Host ('  L' + ($i + 1) + ': ' + $t.Substring(0, [Math]::Min(120, $t.Length)))
    }
}
