# GAP2 补读计划（reviewer=GAP2@wave1）

来源：`_tools/覆盖率重算.md`（核心缺口 1,071 文件 / 146,900 行；已豁免 37 文件未计入）。
切分规则：每批 ≤45 文件 / ≤12,000 行；`start` 取已读到的行号。
优先级：①业务源码(server-v2 main / 小程序 pages·services / 后台 views) ②迁移/配置 ③测试 ④i18n 语言包字典(单独成批) ⑤生成物。

## 批次总览（共 31 批）

| 批次 | 模块 | 文件数 | 行数 | 优先级 | 建议顺序 |
|---|---|---|---|---|---|
| GAP2-b1 | server-v2/admin/mini | 10 | 11,743 | P1 | **已读完（本批）** |
| GAP2-b2 | server-v2 | 45 | 6,416 | P1 | 2 |
| GAP2-b3 | server-v2 | 45 | 1,673 | P1 | 3 |
| GAP2-b4 | server-v2 | 45 | 354 | P1 | 4 |
| GAP2-b5 | server-v2 | 45 | 45 | P1 | 5 |
| GAP2-b6 | server-v2 | 45 | 45 | P1 | 6 |
| GAP2-b7 | server-v2 | 45 | 45 | P1 | 7 |
| GAP2-b8 | server-v2 | 45 | 45 | P1 | 8 |
| GAP2-b9 | server-v2 | 45 | 45 | P1 | 9 |
| GAP2-b10 | server-v2 | 45 | 45 | P1 | 10 |
| GAP2-b11 | server-v2 | 45 | 8,517 | P1 | 11 |
| GAP2-b12 | server-v2 | 23 | 11,768 | P3(测试) | 14 |
| GAP2-b13 | server-v2 | 37 | 11,829 | P3(测试) | 15 |
| GAP2-b14 | server-v2 | 45 | 9,890 | P3(测试) | 16 |
| GAP2-b15 | server-v2 | 45 | 7,512 | P3(测试) | 17 |
| GAP2-b16 | server-v2 | 45 | 5,483 | P3(测试) | 18 |
| GAP2-b17 | server-v2 | 45 | 3,654 | P3(测试) | 19 |
| GAP2-b18 | mini-program | 45 | 2,068 | P3(测试) | 20 |
| GAP2-b19 | mini-program | 45 | 636 | P3(测试) | 21 |
| GAP2-b20 | mini-program | 45 | 223 | P3(测试) | 22 |
| GAP2-b21 | server-v2 | 45 | 45 | P3 | 23 |
| GAP2-b22 | packages | 45 | 45 | P3 | 24 |
| GAP2-b23 | server-v2 | 45 | 45 | P3 | 25 |
| GAP2-b24 | server-v2 | 42 | 8,895 | P3 | 26 |
| GAP2-b25 | packages(i18n) | 1 | 8,843 | P4 | 27 |
| GAP2-b26 | packages(i18n) | 1 | 8,843 | P4 | 28 |
| GAP2-b27 | packages(i18n) | 1 | 8,843 | P4 | 29 |
| GAP2-b28 | packages(i18n) | 2 | 11,123 | P4 | 30 |
| GAP2-b29 | packages(i18n) | 2 | 11,122 | P4 | 31 |
| GAP2-b30 | packages(i18n) | 45 | 6,619 | P4 | 32 |
| GAP2-b31 | packages(i18n脚本) | 7 | 441 | P5 | 33 |

## 说明
- P2（迁移/配置：db/migration、application.yml、bootstrap/pom.xml）在本批切分中未单独成批——这些文件在前序 wave 已基本读完，剩余缺口已并入 P1/P3 批次。
- P4 i18n 语言包字典（b25-b30）可整文件批量扫键名/漏译，无需逐行审语义；b31 为 i18n 校验脚本生成物，最低优先。
- b5-b10 每批 45 行 = 45 个文件各补 1 行尾行，可快速批量扫尾。
- 建议执行顺序：b1(已完) → b2-b4 → b11 → b5-b10(扫尾) → b12-b17(server 测试) → b18-b20(mini 测试) → b21-b24 → b25-b30(i18n) → b31。
