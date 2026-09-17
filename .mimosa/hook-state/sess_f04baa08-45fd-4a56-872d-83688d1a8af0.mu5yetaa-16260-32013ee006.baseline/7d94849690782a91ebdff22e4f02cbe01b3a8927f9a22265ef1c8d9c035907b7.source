#!/bin/bash
# P1新增: OpenAPI 文档导出脚本
# 用法: ./scripts/export-openapi.sh
# 前提: 后端以 dev profile 运行在 localhost:8082

set -e

API_URL="http://localhost:8082/v3/api-docs"
OUTPUT_DIR="docs/api"
OUTPUT_FILE="${OUTPUT_DIR}/openapi.json"

mkdir -p "${OUTPUT_DIR}"

echo "📥 正在从 ${API_URL} 导出 OpenAPI 文档..."

# 检查后端是否运行
if ! curl -sf "${API_URL}" > /dev/null 2>&1; then
    echo "❌ 无法连接到后端服务 (${API_URL})"
    echo "   请确保后端以 dev profile 启动: SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run"
    exit 1
fi

# 导出 JSON
curl -sf "${API_URL}" | python3 -m json.tool > "${OUTPUT_FILE}"

echo "✅ OpenAPI 文档已导出到 ${OUTPUT_FILE}"
echo "   文件大小: $(du -h ${OUTPUT_FILE} | cut -f1)"
echo ""
echo "📖 可用工具:"
echo "   - Swagger UI: http://localhost:8082/swagger-ui.html"
echo "   - Knife4j UI: http://localhost:8082/doc.html"
echo "   - 导入 Postman: 导入 ${OUTPUT_FILE}"
