# FIX-01/R-01+R-02 证据（2026-10-20）

## 改动
.github/workflows/cd-v2.yml（并发骨架已建：workflow_dispatch + digest 固定 + V2_DEPLOY_ENABLED 默认关闭；
本轮增补：preflight job（6 道只读门禁）+ release-signoff job（production 签核归档，绑 environment: production required reviewers）。

## 与 v2-image job（ci-v2.yml:264-295）的衔接
- v2-image push main 产出 ghcr.io/<repo>/v2-backend:{main, sha-<sha>}；
- cd-v2 由人工 workflow_dispatch 输入 image_digest（sha256:<64hex>，不可变寻址），不依赖浮动 tag；
- 已知漂移（骨架头部 :28-30 已登记）：k8s 清单镜像名 ghcr.io/feige/feige-campus-v2-backend
  与 CI 实际推送名 ghcr.io/<github.repository>/v2-backend 可能不一致，由 image 输入显式给定。

## 校验
python pyyaml safe_load 通过（yaml-validation.txt）；act 本机不可用，未做 runner 级演练。

## 启用前置（仓库外设置，YAML 无法表达）
1. Variables: V2_DEPLOY_ENABLED=true
2. Secrets: KUBECONFIG_BASE64（staging/production 分开）
3. Environments: staging/production；production 配 Required reviewers（审批即签核）
