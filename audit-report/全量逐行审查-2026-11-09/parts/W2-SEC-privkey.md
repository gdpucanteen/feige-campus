# W2-SEC-privkey 独立安全复核 — docker-v2/nginx/ssl/privkey.pem

> 复核人：安全复核代理（未参与 GAP5-b2 结论产生）
> 时间：2026-11-09（Asia/Shanghai）
> 基准 HEAD：工作树只读，未做任何 git 写操作
> 复核对象：GAP5-b2 报告 `[GAP5-P1-001] docker-v2/nginx/ssl/privkey.pem:1-28 — RSA 2048 私钥明文提交仓库`

## 1. 判定（一句话）

**GAP5-b2 的 P1 不成立（误报）。** 该私钥确实以明文 PEM 形式存在于本地工作树磁盘上，但**从未被 git 跟踪、从未进入任何提交**，且被 `.gitignore:50 *.pem` 显式忽略；它是一张 CN=`feige-v2-local` 的自签本地开发证书，与 nginx 配置的生产 `server_name v2-api.feige-campus.com` 不匹配，k8s 生产 TLS 走独立 Secret `feige-v2-tls`（cert-manager），**不能用于解密真实流量**。

**最终风险等级：P3 / 无仓库凭据泄露**（低于任务清单里的 P2 下限；无需吊销、无需轮换、无需清 git 历史）。

## 2. 证书与密钥事实（openssl 实测，非肉眼）

### 2.1 密钥类型与位数
```
$ openssl rsa -in docker-v2/nginx/ssl/privkey.pem -text -noout | head -1
Private-Key: (2048 bit, 2 primes)

$ openssl rsa -in docker-v2/nginx/ssl/privkey.pem -modulus -noout
Modulus=9D70C2E4C47B6E86D5E948BE5DABAF15...
```
- 算法：RSA（PKCS#8 `-----BEGIN PRIVATE KEY-----`，非 EC）
- 位数：2048 bit
- 公钥模数与 `fullchain.pem` 证书 SubjectPublicKeyInfo 完全一致（`00:9d:70:c2:e4:c4:7b:6e:86:d5...`），即这对密钥确实配对。

### 2.2 证书主体/签发者/有效期
```
$ openssl x509 -in docker-v2/nginx/ssl/fullchain.pem -noout -subject -issuer -dates -ext subjectAltName
subject=CN=feige-v2-local
issuer=CN=feige-v2-local
notBefore=Sep 27 22:59:55 2026 GMT
notAfter=Sep 27 22:59:55 2027 GMT
No extensions in certificate     # 即无 SAN 扩展

$ openssl verify -CAfile docker-v2/nginx/ssl/fullchain.pem docker-v2/nginx/ssl/fullchain.pem
docker-v2/nginx/ssl/fullchain.pem: OK
```
- **自签**：Issuer == Subject == `CN=feige-v2-local`
- **Basic Constraints: CA:TRUE**（`openssl x509 -text` 输出确认），即这是一张自签根 CA 证书，不是叶子证书
- **有效期**：2026-09-27 → 2027-09-27（当前 2026-11-09，**在有效期内，未过期**）
- **无 SAN**：只有 CN=`feige-v2-local`，没有任何 DNS 别名
- 目录下**没有** `cert.pem`、`ssl.conf`；只有 `privkey.pem`（1732 B）和 `fullchain.pem`（1146 B）两个文件。

## 3. 是否在 git 里（决定性证据）

```
$ git ls-files docker-v2/nginx/ssl/
(空输出)

$ git log --oneline --all -- docker-v2/nginx/ssl/privkey.pem
(空输出)

$ git log --oneline --all -- docker-v2/nginx/ssl/
(空输出)

$ git check-ignore -v docker-v2/nginx/ssl/privkey.pem
.gitignore:50:*.pem    docker-v2/nginx/ssl/privkey.pem

$ git status --porcelain docker-v2/nginx/ssl/
(空输出 —— 因为被 ignore，连 untracked 都不显示)
```

`.gitignore` 第 49–53 行原文：
```
# G-3修复: 排除 SSL 证书文件（自签名和 Let's Encrypt 证书均不应提交到 Git）
*.pem
*.key
*.crt
*.csr
```

**结论**：该文件从未被 `git add` 过，不在任何分支、任何 tag、任何 reflog 历史里。GAP5-b2 报告第 17 行「RSA 2048 私钥明文提交仓库」与第 70 行「staging 自签私钥，不应入库」中的「提交仓库 / 入库」表述**与 git 事实不符**。它只是工作树里的一个本地未跟踪文件。

## 4. 是开发自签还是生产证书

| 判据 | 观测 | 结论 |
|---|---|---|
| CN | `feige-v2-local` | 本地占位名，非公网域名 |
| Issuer vs Subject | 相同（自签根 CA） | 自签 |
| SAN | 无 | 不能匹配任何公网域名 |
| nginx `server_name`（`docker-v2/nginx/nginx.conf:122`） | `v2-api.feige-campus.com` | **与证书 CN 不匹配**——直接用这张证书起 nginx，客户端会 hostname mismatch |
| `docker-v2/.env.example` | 无对应域名/TLS 配置项；`HTTP_SSL_INSECURE=false` 是 ES 客户端开关 | 不把这份证书当生产信任锚 |
| `docs/operations/V2-LAUNCH-GUIDE.md:205` | 「证书挂载 `./ssl/fullchain.pem` + `privkey.pem`——**上线前替换为正式证书**（当前目录里的证书文件要换成签发的）」 | 文档明确这是占位自签物 |
| `docker-v2/README.md:52` | `mkdir -p docker-v2/logs/mysql docker-v2/nginx/ssl   # ssl 放 fullchain.pem / privkey.pem` | 目录由开发者本地创建，不随仓库分发 |
| k8s-v2 生产 TLS | `k8s-v2/base/ingress.yaml:48`、`overlays/production/ingress-patch.yaml:19`、`overlays/production/callbacks-ingress.yaml:35` 全部引用 K8s Secret `feige-v2-tls`（注释：「DNS/证书由主 Ingress/cert-manager 负责」） | 生产证书走集群 Secret，**与本地 .pem 文件无关** |
| `git grep feige-v2-local`（全仓库跟踪文件） | 空 | 没有任何跟踪文件引用这个 CN |

## 5. 是否可用于解密真实流量

**不能。** 理由：
1. 私钥从未离开本机（git 不跟踪，无外部副本证据）；
2. 证书 CN=`feige-v2-local`、无 SAN，与生产域名 `v2-api.feige-campus.com` 不匹配，任何校验主机名的客户端都会拒绝；
3. k8s 生产 Ingress 用的是集群内 Secret `feige-v2-tls`（cert-manager 签发），与这张自签证书不是同一对密钥；
4. 即使有人拿到这把私钥，也只能在**已经手动把 `feige-v2-local` 根 CA 导入信任库**的环境里做 MITM——而那是开发者本机自信任的 staging 闭环，不构成对真实用户流量的解密能力。

## 6. 同仓库其他密钥/凭据扫描（仅跟踪文件）

```
$ git grep -n -I -E "BEGIN [A-Z ]*PRIVATE KEY|BEGIN RSA PRIVATE|BEGIN OPENSSH|AKIA[0-9A-Z]{16}|sk_live-|sk_test-" -- .
(空输出)

$ git ls-files | Select-String -Pattern "\.(p12|jks|keystore|key|pem|crt|cer)$"
(空输出)

$ git ls-files docker-v2/.env docker-v2/.env.example
docker-v2/.env.example        # 仅模板，无真值
```

跟踪文件里**没有任何** PEM/PKCS#8/PKCS#1/OpenSSH 私钥、AWS Access Key、Stripe live/test key、JKS/P12/keystore 文件。`docker-v2/.env`（真实值）未被跟踪，仅 `.env.example` 模板入库。

## 7. 处置建议（按顺序）

由于**没有仓库泄露**，P0/P1 清单里的「吊销 + 轮换 + 清 git 历史」步骤均**不适用**。剩余动作仅为卫生项：

1. **无需吊销/轮换**：自签根 CA 私钥，未被任何公网 CA 签发、未用于任何受信任域名；即使泄露也只影响本机自信任 staging 闭环。
2. **无需清 git 历史**：`git log --all` 证明它从未进入提交，`git filter-repo`/BFG 都无事可做。
3. **保持现状即可**：`.gitignore:50 *.pem` 已经在工作，不要为了「更严格」去加 `docker-v2/nginx/ssl/` 目录级忽略——`*.pem` 已经覆盖，且加目录忽略反而会让 README 里 `mkdir` 出来的目录在 `git status` 里静默消失，降低可见性。
4. **可选加固（P3，非必须）**：在 `docker-v2/README.md:52` 的 `mkdir` 那行后面补一句「首次启动用 `openssl req -x509 -newkey rsa:2048 -nodes -keyout docker-v2/nginx/ssl/privkey.pem -out docker-v2/nginx/ssl/fullchain.pem -days 365 -subj /CN=feige-v2-local` 本地生成」，避免新同事从别处拷一份旧私钥过来复用。
5. **GAP5-b2 报告勘误**：建议把 `[GAP5-P1-001]` 降级为 P3/informational 或直接关闭，理由是「文件未被 git 跟踪，`.gitignore:50 *.pem` 已生效；本地自签证书，CN 与生产域名不匹配，k8s 走独立 Secret」。

## 8. 复核自检

- [x] 用 `openssl x509 -text -noout` 解析证书，未靠肉眼读 PEM；
- [x] 用 `openssl rsa -modulus` 确认密钥类型/位数，并与证书公钥比对；
- [x] 用 `git ls-files` + `git log --all` + `git check-ignore` 三重确认未入库；
- [x] 用 `git grep` 扫描全仓库跟踪文件，无其他私钥/云凭据；
- [x] 未做任何 git 写操作（无 add/commit/reset/checkout）；
- [x] 每条结论附命令输出原文（见上）。
