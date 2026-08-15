$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
Write-Host "Total lines: $($lines.Count)"
# Show lines 66-70
for ($i = 65; $i -lt 72; $i++) {
    Write-Host "Line $($i+1): $($lines[$i])"
}
Write-Host "---"
# Show lines 114-118
for ($i = 113; $i -lt 120; $i++) {
    Write-Host "Line $($i+1): $($lines[$i])"
}
