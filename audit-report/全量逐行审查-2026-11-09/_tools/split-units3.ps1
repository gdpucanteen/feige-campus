$ErrorActionPreference='Stop'
$root='C:\Users\Admin\Desktop\feige-campus'
$base=Join-Path $root 'audit-report\全量逐行审查-2026-11-09'
$inv=Join-Path $base '_inventory'
$parts=Join-Path $base 'parts'

function SplitFile([string]$id,[int]$target=15000){
  $src=Join-Path $inv ($id+'.txt')
  if(-not (Test-Path -LiteralPath $src)){ return }
  $lines=[IO.File]::ReadAllLines($src) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
  Get-ChildItem -LiteralPath $inv -Filter ($id+'q*.txt') -File -ErrorAction SilentlyContinue | Remove-Item -Force
  $idx=1;$cur=@();$curL=0
  foreach($l in $lines){
    $ln=[int](($l -split '\|')[3])
    if($curL -gt 0 -and ($curL+$ln) -gt $target){
      [IO.File]::WriteAllLines((Join-Path $inv ('{0}q{1}.txt' -f $id,$idx)),$cur,(New-Object Text.UTF8Encoding $false))
      Write-Output ('{0}q{1}: {2} files {3} lines' -f $id,$idx,$cur.Count,$curL)
      $idx++;$cur=@();$curL=0
    }
    $cur+=$l;$curL+=$ln
  }
  if($cur.Count -gt 0){
    [IO.File]::WriteAllLines((Join-Path $inv ('{0}q{1}.txt' -f $id,$idx)),$cur,(New-Object Text.UTF8Encoding $false))
    Write-Output ('{0}q{1}: {2} files {3} lines' -f $id,$idx,$cur.Count,$curL)
  }
}

# residuals for units whose ledger shows partial reads
$ledFiles = Get-ChildItem -LiteralPath $parts -Filter '*-ledger.csv' -File -ErrorAction SilentlyContinue
foreach($lf in $ledFiles){
  $unit = $lf.BaseName -replace '-ledger$',''
  if($unit -match '^(W1-12|W1-09|W1-17)$'){
    $rows = Import-Csv -LiteralPath $lf.FullName -Encoding utf8
    if($rows.Count -eq 0){ continue }
    $cols = $rows[0].PSObject.Properties.Name
    $tc = if($cols -contains 'lines'){'lines'} elseif($cols -contains 'total_lines'){'total_lines'} else {$null}
    if(-not $tc){ continue }
    $res=@()
    foreach($r in $rows){
      $t=0;$rt=0
      try{$t=[int]$r.$tc}catch{continue}
      try{$rt=[int]$r.read_to_line}catch{$rt=0}
      if($rt -lt $t){ $res += ('{0}b|{1}|{2}|{3}' -f $unit,$r.module,($r.file -replace '\\','/'),$t) }
    }
    if($res.Count -gt 0){
      [IO.File]::WriteAllLines((Join-Path $inv ($unit+'b.txt')),$res,(New-Object Text.UTF8Encoding $false))
      $s=0;foreach($x in $res){$s+=[int](($x -split '\|')[3])}
      Write-Output ('RESIDUAL {0}b: {1} files {2} lines' -f $unit,$res.Count,$s)
    }
  }
}

foreach($u in @('W1-09b','W1-12b','W1-17')){ SplitFile $u 15000 }
