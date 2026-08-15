$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
# Check line 68
$line68 = $lines[67]
Write-Host "Line 68: $line68"
$lineBytes = [System.Text.Encoding]::UTF8.GetBytes($line68)
Write-Host "Line 68 hex:"
($lineBytes | ForEach-Object { $_.ToString('X2') }) -join ' '
# Check if there's a BOM or weird char
Write-Host ""
Write-Host "Checking for replacement char (U+FFFD):"
$hasFFFD = $false
foreach ($c in $line68.ToCharArray()) {
    if ([int]$c -eq 0xFFFD) { $hasFFFD = $true; Write-Host "Found U+FFFD at position $([Array]::IndexOf($line68.ToCharArray(), $c))" }
}
if (-not $hasFFFD) { Write-Host "No U+FFFD found" }

# Also check line 116
$line116 = $lines[115]
Write-Host ""
Write-Host "Line 116: $line116"
