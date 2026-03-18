#!/bin/bash
# sec-verify 一键部署脚本
# 用法: ./deploy.sh [--build-frontend]
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"

echo "=== sec-verify 部署 ==="

# 检查 .env
if [ ! -f "$SCRIPT_DIR/.env" ]; then
    echo "请先配置 .env 文件:"
    echo "  cp $SCRIPT_DIR/.env.example $SCRIPT_DIR/.env"
    echo "  vim $SCRIPT_DIR/.env"
    exit 1
fi

# 构建前端（可选）
if [ "$1" = "--build-frontend" ]; then
    echo ">>> 构建前端..."
    cd "$PROJECT_DIR/sec-verify-web"
    npm install
    npm run build
    echo ">>> 前端构建完成"
fi

# 检查前端 dist 是否存在
DIST_DIR="$PROJECT_DIR/sec-verify-web/dist"
if [ ! -d "$DIST_DIR" ]; then
    echo "前端 dist 目录不存在，请先构建: ./deploy.sh --build-frontend"
    exit 1
fi

# 启动服务
cd "$SCRIPT_DIR"
echo ">>> 启动 Docker 服务..."
docker compose down 2>/dev/null || true

# 将前端 dist 复制到 nginx 容器的 volume
docker compose up -d postgres
echo ">>> 等待数据库就绪..."
sleep 5

docker compose up -d backend ocr
echo ">>> 等待后端和 OCR 服务就绪..."
sleep 10

# 复制前端文件到 nginx volume
docker compose up -d nginx
NGINX_CONTAINER=$(docker compose ps -q nginx)
docker cp "$DIST_DIR/." "$NGINX_CONTAINER:/usr/share/nginx/html/"
docker compose restart nginx

echo ""
echo "=== 部署完成 ==="
echo "访问地址: http://$(hostname -I | awk '{print $1}'):${LISTEN_PORT:-80}"
echo ""
echo "查看日志:"
echo "  docker compose logs -f backend"
echo "  docker compose logs -f ocr"
echo "  docker compose logs -f nginx"
