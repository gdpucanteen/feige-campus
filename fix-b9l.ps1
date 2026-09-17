$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$txt = [System.IO.File]::ReadAllText($f, (New-Object System.Text.UTF8Encoding($false)))
$nl = "`r`n"
$anchor = "import org.apache.ibatis.builder.MapperBuilderAssistant;"
$add = "import java.lang.reflect.InvocationTargetException;" + $nl +
       "import org.mockito.ArgumentCaptor;" + $nl + $anchor
if ($txt.Contains($anchor) -and -not $txt.Contains("InvocationTargetException;")) {
    $txt = $txt.Replace($anchor, $add)
    [System.IO.File]::WriteAllText($f, $txt, (New-Object System.Text.UTF8Encoding($false)))
    Write-Output "OK"
} else { Write-Output "SKIP/MISS" }
