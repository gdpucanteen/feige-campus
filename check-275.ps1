$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
Write-Host "Total lines: $($lines.Count)"
# Show lines 270-282
for ($i = 269; $i -lt 282; $i++) {
    Write-Host "Line $($i+1): $($lines[$i])"
}
