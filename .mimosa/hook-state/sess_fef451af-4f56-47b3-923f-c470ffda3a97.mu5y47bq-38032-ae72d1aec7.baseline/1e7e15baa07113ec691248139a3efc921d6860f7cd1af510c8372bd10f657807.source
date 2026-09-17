#!/bin/bash
# ============================================================
# 肥哥校园 — K8s 部署验证脚本
# 用法: ./k8s/verify-deploy.sh [staging|production]
# ============================================================
set -euo pipefail

ENV="${1:-staging}"
# BUG-10修复: staging 与 production 命名空间隔离（与 overlays/*/kustomization.yaml 保持一致）
if [ "$ENV" = "production" ]; then
    NAMESPACE="feige-prod"
else
    NAMESPACE="feige-staging"
    ENV="staging"
fi

echo "=========================================="
echo "  肥哥校园 K8s 部署验证"
echo "  环境: $ENV"
echo "  命名空间: $NAMESPACE"
echo "=========================================="

# 1. 验证 K8s 连接
echo ""
echo "📋 [1/8] 验证 K8s 集群连接..."
if ! kubectl cluster-info >/dev/null 2>&1; then
    echo "❌ 无法连接 K8s 集群"
    exit 1
fi
echo "✅ K8s 集群连接正常"

# 2. 创建命名空间
echo ""
echo "📋 [2/8] 确保命名空间存在..."
kubectl apply -f k8s/base/namespace.yaml

# 3. 应用配置
echo ""
echo "📋 [3/8] 应用 ConfigMap 和 Secret..."
kubectl apply -f k8s/base/backend-configmap.yaml -n "$NAMESPACE"
# BUG-23修复: 不再 apply backend-secret.yaml — 文件内容为 CHANGE_ME_IN_PRODUCTION 占位符，
# 直接 apply 会把生产上用 kubectl create secret 创建的真实密钥覆盖回占位值，
# 导致随后的滚动更新全体认证失败。这里只校验 Secret 存在且非占位值。
if ! kubectl get secret backend-secret -n "$NAMESPACE" >/dev/null 2>&1; then
    echo "❌ backend-secret 不存在于命名空间 $NAMESPACE，请先创建:"
    echo "   kubectl create secret generic backend-secret --from-literal=DB_PASSWORD=... -n $NAMESPACE"
    exit 1
fi
PLACEHOLDER_COUNT=$(kubectl get secret backend-secret -n "$NAMESPACE" -o jsonpath='{.data}' \
    | grep -o 'Q0hBTkdFX01FX0lOX1BST0RVQ1RJT04=' | wc -l || true)
if [ "${PLACEHOLDER_COUNT:-0}" -gt 0 ]; then
    echo "❌ backend-secret 中仍含 CHANGE_ME_IN_PRODUCTION 占位值，请先更新真实密钥"
    exit 1
fi
echo "✅ ConfigMap 已应用，Secret 已存在且无占位值"

# 4. 部署应用
echo ""
echo "📋 [4/8] 部署应用 (Kustomize: $ENV)..."
kubectl apply -k "k8s/overlays/$ENV"
echo "✅ 部署已应用"

# 5. 等待 Pod 就绪
echo ""
echo "📋 [5/8] 等待 Pod 就绪 (最多 300s)..."
if kubectl wait --for=condition=ready pod -l app=backend -n "$NAMESPACE" --timeout=300s; then
    echo "✅ 所有 Pod 已就绪"
else
    echo "⚠️  部分 Pod 未在 300s 内就绪，请检查日志"
    kubectl get pods -n "$NAMESPACE" -l app=backend
fi

# 6. 验证 HPA
echo ""
echo "📋 [6/8] 验证 HPA..."
kubectl get hpa -n "$NAMESPACE"
HPA_COUNT=$(kubectl get hpa -n "$NAMESPACE" -o jsonpath='{.items[*].metadata.name}' | wc -w)
if [ "$HPA_COUNT" -gt 0 ]; then
    echo "✅ HPA 已配置"
else
    echo "⚠️  未找到 HPA"
fi

# 7. 验证 Ingress
echo ""
echo "📋 [7/8] 验证 Ingress..."
kubectl get ingress -n "$NAMESPACE"
INGRESS_COUNT=$(kubectl get ingress -n "$NAMESPACE" -o jsonpath='{.items[*].metadata.name}' | wc -w)
if [ "$INGRESS_COUNT" -gt 0 ]; then
    echo "✅ Ingress 已配置"
else
    echo "⚠️  未找到 Ingress"
fi

# 8. 健康检查
echo ""
echo "📋 [8/8] 健康检查..."
BACKEND_SVC=$(kubectl get svc backend -n "$NAMESPACE" -o jsonpath='{.spec.clusterIP}' 2>/dev/null || echo "")
if [ -n "$BACKEND_SVC" ]; then
    echo "  尝试健康检查..."
    # 使用 port-forward 检查
    kubectl port-forward svc/backend 18082:8082 -n "$NAMESPACE" &
    PF_PID=$!
    sleep 5
    
    HEALTH=$(curl -s -o /dev/null -w "%{http_code}" http://localhost:18082/actuator/health 2>/dev/null || echo "000")
    if [ "$HEALTH" = "200" ]; then
        echo "✅ 健康检查通过 (HTTP 200)"
    else
        echo "⚠️  健康检查返回: $HEALTH"
    fi
    
    kill $PF_PID 2>/dev/null || true
else
    echo "⚠️  未找到 backend Service"
fi

# 滚动更新测试说明
echo ""
echo "=========================================="
echo "  部署验证完成!"
echo "=========================================="
echo ""
echo "📝 滚动更新验证:"
echo "  kubectl set image deployment/backend backend=ghcr.io/owner/feige-backend:v2 -n $NAMESPACE"
echo "  kubectl rollout status deployment/backend -n $NAMESPACE"
echo ""
echo "📝 回滚:"
echo "  kubectl rollout undo deployment/backend -n $NAMESPACE"
echo ""
echo "📝 查看 HPA 状态:"
echo "  kubectl describe hpa backend-hpa -n $NAMESPACE"
echo ""
echo "📝 查看 Pod 日志:"
echo "  kubectl logs -l app=backend -n $NAMESPACE --tail=100"
