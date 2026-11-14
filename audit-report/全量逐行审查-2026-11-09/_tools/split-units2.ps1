$ErrorActionPreference='Stop'
$root='C:\Users\Admin\Desktop\feige-campus'
$base=Join-Path $root 'audit-report\全量逐行审查-2026-11-09'
$inv=Join-Path $base '_inventory'
$parts=Join-Path $base 'parts'

function GetCol($row,$names){
  foreach($n in $names){ if($row.PSObject.Properties.Name -contains $n){ return $row.$n } }
  return $null
}

function SplitUnit([string]$id,[int]$target=16000){
  $src=Join-Path $inv ($id+'.txt')
  if(-not (Test-Path -LiteralPath $src)){Write-Output "$id missing"; return}
  $lines=[IO.File]::ReadAllLines($src) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
  $idx=1; $cur=@(); $curL=0
  function Dump(){
    param($c,$n)
    if($c.Count -gt 0){
      [IO.File]::WriteAllLines((Join-Path $inv ('{0}p{1}.txt' -f $id,$n)),$c,(New-Object Text.UTF8Encoding $false))
      $s=0; foreach($x in $c){$s+=[int](($x -split '\|')[3])}
      Write-Output ('{0}p{1}: {2} files {3} lines' -f $id,$n,$c.Count,$s)
    }
  }
  foreach($l in $lines){
    $ln=[int](($l -split '\|')[3])
    if($curL -gt 0 -and ($curL+$ln) -gt $target){ Dump $cur $idx; $idx++; $cur=@(); $curL=0 }
    $cur+=$l; $curL+=$ln
  }
  Dump $cur $idx
}

# ---- residual extraction (header tolerant) ----
$ledFiles = Get-ChildItem -LiteralPath $parts -Filter '*-ledger.csv' -File -ErrorAction SilentlyContinue
foreach($lf in $ledFiles){
  $unit = $lf.BaseName -replace '-ledger$',''
  $rows = Import-Csv -LiteralPath $lf.FullName -Encoding utf8
  if($rows.Count -eq 0){ continue }
  $cols = $rows[0].PSObject.Properties.Name
  $totalCol = if($cols -contains 'lines'){'lines'} elseif($cols -contains 'total_lines'){'total_lines'} else {$null}
  if(-not $totalCol -or -not ($cols -contains 'read_to_line') -or -not ($cols -contains 'file')){ continue }
  $res=@()
  foreach($r in $rows){
    $t=0; $rt=0
    try{$t=[int]$r.$totalCol}catch{continue}
    try{$rt=[int]$r.read_to_line}catch{$rt=0}
    if($rt -lt $t){
      $mod = if($cols -contains 'module'){$r.module}else{'unknown'}
      $res += ('{0}|{1}|{2}|{3}' -f ($unit+'b'),$mod,($r.file -replace '\\','/'),$t)
    }
  }
  if($res.Count -gt 0){
    $out=Join-Path $inv ($unit+'b.txt')
    [IO.File]::WriteAllLines($out,$res,(New-Object Text.UTF8Encoding $false))
    $s=0; foreach($x in $res){$s+=[int](($x -split '\|')[3])}
    Write-Output ('RESIDUAL {0}b: {1} files {2} lines' -f $unit,$res.Count,$s)
  }
}

foreach($u in @('W1-11','W1-14','W1-16','W1-19','W1-07b')){
  if(Test-Path -LiteralPath (Join-Path $inv ($u+'.txt'))){
    # remove previous parts
    Get-ChildItem -LiteralPath $inv -Filter ($u+'p*.txt') -File -ErrorAction SilentlyContinue | Remove-Item -Force
    SplitUnit $u 16000
  }
}
