# FIX-109 / R-109 / R-118 证据摘要（2026-10-20）

## 基线
- HEAD: ec86f0142693bfc79582ad6ece90566652f53fbd
- 工作区存在并发工作流未提交改动（jacoco 覆盖率闸等），未触碰、未提交。

## 修复内容（server-v2/pom.xml）
1. `<java-jwt.version>` 4.6.1 → 4.6.2（解除 CVE-2026-85473，受影响范围 4.0.0≤v<4.6.2）
2. 新增 `<tomcat.version>11.0.27</tomcat.version>`（Spring Boot parent 属性契约覆盖；
   Boot 4.1.1 托管 11.0.24 命中 tomcat CVE 簇；11.0.27 = 2026-10-12 最新 GA，含全部修复）

## mvn clean test（mvn-lock 持锁）
- 日志：mvn-clean-test.log
- BUILD SUCCESS / MVN_EXIT=0 / 12 模块全 SUCCESS / 总 02:00 min
- Tests run: 3210, Failures: 0, Errors: 0, Skipped: 0

## dependency-check 复跑
- 命令：mvn -B -ntp -Psecurity verify -DretireJsAnalyzerEnabled=false（持锁）
- 日志：dcheck-rerun.log（exit 1 系门禁 failBuildOnCVSS=7.0，由范围外组件触发，见下）
- 复跑扫描结论（dependency-check-report.json，67 依赖）：

### 修复目标关闭确认
| 组件 | 修复前 | 修复后 |
|---|---|---|
| tomcat-embed-core | 11.0.24，命中 11 个 CVE（含 CVE-2026-65637/65905 CVSS 9.8 等） | 11.0.27，**0 个 CVE** ✅ |
| java-jwt | 4.6.1（CVE-2026-85473，扫描器未映射，以 NVD/Okta advisory 为准） | 4.6.2，**0 个 CVE** ✅ |

### 范围外残留（未在本修复任务处理）
- micrometer-registry-prometheus-1.17.1 + prometheus-metrics-core-1.7.0：CVE-2026-42154(7.5)（另 prometheus 含 CVE-2019-3826 6.1）
- mysql-connector-j-9.7.0：CVE-2026-60586(7.7)/60623(7.1)/60624(6.5)/61082(6.5)
- netty-codec-protobuf / netty-transport 4.2.17.Final：CVE-2026-89044(6.5)
- hibernate-validator-9.1.3.Final：CVE-2025-15104(5.3)
