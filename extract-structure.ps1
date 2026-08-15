$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
# Extract class names and method names
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match 'class\s+(\w+)') {
        Write-Host "Line $($i+1): CLASS: $($matches[1])"
    }
    if ($lines[$i] -match 'void\s+(\w+)\s*\(') {
        Write-Host "Line $($i+1): METHOD: $($matches[1])"
    }
    if ($lines[$i] -match '@Nested') {
        Write-Host "Line $($i+1): @Nested"
    }
}
