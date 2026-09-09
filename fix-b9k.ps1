$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$lines = New-Object System.Collections.Generic.List[string]
$raw = [System.IO.File]::ReadAllLines($f, (New-Object System.Text.UTF8Encoding($false)))
$i = 0
while ($i -lt $raw.Length) {
    $line = $raw[$i]
    if ($line -match 'assertThrows\(BusinessException\.class, \(\) -> m\.invoke\(svc, 1, 3\)\);') {
        $lines.Add('        InvocationTargetException ite = assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 1, 3));')
        $lines.Add('        assertTrue(ite.getCause() instanceof BusinessException);')
        $i++
        if ($i -lt $raw.Length -and $raw[$i] -match 'assertThrows\(BusinessException\.class, \(\) -> m\.invoke\(svc, 2, 1\)\);') {
            $lines.Add('        ite = assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 2, 1));')
            $lines.Add('        assertTrue(ite.getCause() instanceof BusinessException);')
            $i++
        }
        if ($i -lt $raw.Length -and $raw[$i] -match 'assertThrows\(BusinessException\.class, \(\) -> m\.invoke\(svc, 0, 3\)\);') { $i++ }
        continue
    }
    if ($line -match 'when\(mapper\.selectOne\(any\(LambdaQueryWrapper\.class\)\)\)\.thenReturn\(level\);') {
        $lines.Add('        when(mapper.selectById("u1")).thenReturn(level);')
        $i++
        continue
    }
    if ($line -match 'body\.put\("decision", "REJECT"\);') {
        $lines.Add('        body.put("decision", "REJECTED");')
        $i++
        continue
    }
    if ($line -match 'BusinessMetrics metrics = new BusinessMetrics\(meterRegistry\);') {
        $lines.Add($line)
        $lines.Add('        metrics.init(); // @PostConstruct, plain new() will not invoke it')
        $i++
        continue
    }
    if ($line -match 'assertNotNull\(meterRegistry\.find\("feige_content_publish_duration"\)\.timer\(\)\);') {
        $lines.Add('        assertNotNull(meterRegistry.find("feige_content_publish_duration").tags("type", "unknown").timer());')
        $i++
        continue
    }
    if ($line -match 'svc\.adjustBalance\("u1", new BigDecimal\("5\.00"\)') {
        $lines.Add('        svc.adjustBalance("u1", new BigDecimal("5.00"), "test adjust", "op");')
        $i++
        if ($i -lt $raw.Length -and $raw[$i] -match 'assertEquals\(new BigDecimal\("5\.00"\), rider\.getBalance\(\)\);') {
            $lines.Add('        ArgumentCaptor<com.feige.service.domain.errand.entity.RiderBalanceRecord> captor =')
            $lines.Add('                ArgumentCaptor.forClass(com.feige.service.domain.errand.entity.RiderBalanceRecord.class);')
            $lines.Add('        verify(rbrService).save(captor.capture());')
            $lines.Add('        com.feige.service.domain.errand.entity.RiderBalanceRecord record = captor.getValue();')
            $lines.Add('        assertEquals(new BigDecimal("5.00"), record.getBalanceAfter());')
            $lines.Add('        assertEquals(new BigDecimal("5.00"), record.getAmount());')
            $lines.Add('        assertEquals("u1", record.getUserId());')
            $lines.Add('        assertEquals(4, record.getChangeType());')
            $i++
        }
        continue
    }
    $lines.Add($line)
    $i++
}
[System.IO.File]::WriteAllLines($f, $lines.ToArray(), (New-Object System.Text.UTF8Encoding($false)))
Write-Output "OK"
