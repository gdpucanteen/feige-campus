$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$lines = [System.IO.File]::ReadAllLines($f, (New-Object System.Text.UTF8Encoding($false)))
$idx = -1
for ($i = 0; $i -lt $lines.Length; $i++) {
    if ($lines[$i] -match 'assertNull\(m\.invoke\(svc, \(Object\) null, "title"\)\);') { $idx = $i; break }
}
if ($idx -lt 0) { Write-Output "MISS"; exit 1 }
$m2 = [regex]::Match($lines[$idx+1], 'm\.invoke\(svc, "([^"]+)"')
$m3 = [regex]::Match($lines[$idx+2], 'm\.invoke\(svc, "[^"]+", "([^"]+)"')
if (-not $m2.Success -or -not $m3.Success) { Write-Output "UNEXPECTED"; exit 1 }
$normal = $m2.Groups[1].Value
$wechat = $m3.Groups[1].Value
$lines[$idx]   = "        assertNull(m.invoke(svc, (Object) null));"
$lines[$idx+1] = "        assertNull(m.invoke(svc, `"$normal`"));"
$lines[$idx+2] = "        String warning = (String) m.invoke(svc, `"$wechat`");"
[System.IO.File]::WriteAllLines($f, $lines, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "OK"
