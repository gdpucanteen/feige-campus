$ErrorActionPreference='Stop'
$root='C:\Users\Admin\Desktop\feige-campus'
$base=Join-Path $root 'audit-report\全量逐行审查-2026-11-09'
$inv=Join-Path $base '_inventory'
$parts=Join-Path $base 'parts'

function SplitUnit([string]$id,[int]$target=16000){
  $src=Join-Path $inv ($id+'.txt')
  if(-not (Test-Path -LiteralPath $src)){Write-Output "$id missing"; return}
  $lines=[IO.File]::ReadAllLines($src)
  $groups=@{}; $order=@()
  foreach($l in $lines){
    if([string]::IsNullOrWhiteSpace($l)){continue}
    $p=($l -split '\|')[2]
    $segs=$p -split '/'
    $key= if($segs.Count -ge 4){ ($segs[0..2] -join '/') } else { $segs[0] }
    if(-not $groups.ContainsKey($key)){$groups[$key]=@(); $order+=$key}
    $groups[$key]+=$l
  }
  $idx=1; $cur=@(); $curLines=0
  foreach($k in $order){
    $g=$groups[$k]; $gl=0; foreach($x in $g){$gl+=[int](($x -split '\|')[3])}
    if($curLines -gt 0 -and ($curLines+$gl) -gt $target){
      [IO.File]::WriteAllLines((Join-Path $inv ('{0}p{1}.txt' -f $id,$idx)),$cur,(New-Object Text.UTF8Encoding $false))
      Write-Output ('{0}p{1}: {2} files {3} lines' -f $id,$idx,$cur.Count,$curLines)
      $idx++; $cur=@(); $curLines=0
    }
    $cur+=$g; $curLines+=$gl
  }
  if($cur.Count -gt 0){
    [IO.File]::WriteAllLines((Join-Path $inv ('{0}p{1}.txt' -f $id,$idx)),$cur,(New-Object Text.UTF8Encoding $false))
    Write-Output ('{0}p{1}: {2} files {3} lines' -f $id,$idx,$cur.Count,$curLines)
  }
}

# residual from W1-07 ledger
$led=Join-Path $parts 'W1-07-ledger.csv'
if(Test-Path -LiteralPath $led){
  $rows=Import-Csv -LiteralPath $led -Encoding utf8
  $res=@()
  foreach($r in $rows){
    $ln=[int]$r.lines; $rt=0
    try{$rt=[int]$r.read_to_line}catch{$rt=0}
    if($rt -lt $ln){ $res+= ('{0}|{1}|{2}|{3}' -f 'W1-07b',$r.module,$r.file,$ln) }
  }
  [IO.File]::WriteAllLines((Join-Path $inv 'W1-07b.txt'),$res,(New-Object Text.UTF8Encoding $false))
  $sum=0; foreach($x in $res){$sum+=[int](($x -split '\|')[3])}
  Write-Output ('W1-07b residual: {0} files {1} lines' -f $res.Count,$sum)
} else { Write-Output 'W1-07 ledger not found' }

foreach($u in @('W1-11','W1-14','W1-16','W1-19','W1-07b')){ SplitUnit $u 16000 }
