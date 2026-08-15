$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
# Find all lines with @DisplayName that have garbled text
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '@DisplayName') {
        # Check for garbled chars (common GBK->UTF8 mojibake chars)
        $hasGarbled = $false
        foreach ($c in $lines[$i].ToCharArray()) {
            $code = [int]$c
            if ($code -gt 0x3000 -and $code -lt 0x9FFF) {
                # CJK range - could be legit or garbled
                $hasGarbled = $true
                break
            }
        }
        if ($hasGarbled) {
            Write-Host "Line $($i+1): $($lines[$i])"
        }
    }
}
