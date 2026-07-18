# 修复 feige-service 中 Java 源文件的无效 UTF-8 字符
$sourceDir = 'C:\Users\Admin\Desktop\feige-campus\server'
$javaFiles = Get-ChildItem -Path $sourceDir -Filter '*.java' -Recurse
$fixedCount = 0
$errorCount = 0

foreach ($file in $javaFiles) {
    $bytes = [System.IO.File]::ReadAllBytes($file.FullName)
    
    # 尝试用 UTF-8 解码，使用 ReplacementFallback 处理无效字节
    $utf8WithFallback = New-Object System.Text.UTF8Encoding($false, $true)
    $decoder = $utf8WithFallback.GetDecoder()
    $decoder.Fallback = New-Object System.Text.DecoderReplacementFallback('?')
    
    $chars = New-Object char[] ($bytes.Length)
    $bytesUsed = 0
    $charsUsed = 0
    $completed = $false
    
    try {
        $decoder.Convert($bytes, 0, $bytes.Length, $chars, 0, $chars.Length, $true, [ref]$bytesUsed, [ref]$charsUsed, [ref]$completed)
        $content = New-Object string($chars, 0, $charsUsed)
        
        # 检查是否有替换字符（说明有无效 UTF-8）
        $hadInvalidBytes = $content.Contains('?') -and ($false -eq $completed)
        
        # 重新检查：对比原始字节和重新编码后的字节
        $reencodedBytes = [System.Text.Encoding]::UTF8.GetBytes($content)
        if ($reencodedBytes.Length -ne $bytes.Length) {
            # 长度不同说明有字符被替换
            $fixedCount++
            # 保存修复后的文件（无 BOM 的 UTF-8）
            $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
            [System.IO.File]::WriteAllText($file.FullName, $content, $utf8NoBom)
            Write-Output "FIXED: $($file.FullName)"
        } else {
            # 逐字节比较
            $diff = $false
            for ($i = 0; $i -lt $bytes.Length; $i++) {
                if ($bytes[$i] -ne $reencodedBytes[$i]) {
                    $diff = $true
                    break
                }
            }
            if ($diff) {
                $fixedCount++
                $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
                [System.IO.File]::WriteAllText($file.FullName, $content, $utf8NoBom)
                Write-Output "FIXED: $($file.FullName)"
            }
        }
    } catch {
        $errorCount++
        Write-Output "ERROR: $($file.FullName) - $_"
    }
}

Write-Output "===SUMMARY==="
Write-Output "Total files: $($javaFiles.Count)"
Write-Output "Fixed: $fixedCount"
Write-Output "Errors: $errorCount"
