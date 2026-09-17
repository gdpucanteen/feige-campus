# SSL 证书目录

> **G-3 修复: SSL 证书生成方案完善**

此目录用于存放 Nginx 使用的 SSL 证书，在 `docker-compose.yml` 中被挂载到容器内 `/etc/nginx/ssl/`。

## 文件说明

Nginx 配置 (`docker/nginx/nginx.conf` 和 `nginx-blue-green.conf`) 引用以下文件：

| 文件 | 说明 |
|------|------|
| `fullchain.pem` | SSL 证书链 (含中间证书) |
| `privkey.pem` | SSL 私钥 |

## 证书生成

### 开发环境 (自签名证书)

```bash
./scripts/generate-ssl-cert.sh dev
```

生成有效期 365 天的自签名证书，包含 SAN (Subject Alternative Name)：
- `admin.feige-campus.com`
- `api.feige-campus.com`
- `localhost`
- `127.0.0.1`

> ⚠️ 自签名证书仅用于开发测试，浏览器会提示不安全。

### 生产环境 (Let's Encrypt 免费证书)

```bash
./scripts/generate-ssl-cert.sh prod
```

前置条件：
1. 域名已解析到服务器 IP
2. 已安装 `certbot`
3. 端口 80 可用 (Let's Encrypt HTTP 验证)

证书有效期 90 天，自动续期 CronJob 每两个月 1 号凌晨 3 点执行。

### 使用已有商业证书

将证书文件复制到此目录：
```bash
cp /path/to/your/fullchain.pem docker/nginx/ssl/
cp /path/to/your/privkey.pem docker/nginx/ssl/
```

## 安全注意

- **禁止将真实证书提交到 Git 仓库** (`.gitignore` 已排除 `.pem` 文件)
- 生产环境私钥权限应为 `600`：`chmod 600 docker/nginx/ssl/privkey.pem`
- 证书文件权限应为 `644`：`chmod 644 docker/nginx/ssl/fullchain.pem`
