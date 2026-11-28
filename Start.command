#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
if ! command -v docker >/dev/null 2>&1; then
  echo "Установите и запустите Docker Desktop, затем повторите запуск."
  exit 1
fi
if ! docker info >/dev/null 2>&1; then
  echo "Сначала запустите Docker Desktop и дождитесь готовности."
  exit 1
fi
if [ ! -f .env ]; then
  umask 077
  {
    echo "DB_PASSWORD=$(openssl rand -hex 24)"
    echo "JWT_SECRET=$(openssl rand -hex 32)"
    echo "INVITATION_CODE=$(openssl rand -hex 8)"
    echo 'DEMO_PASSWORD=EliseevDemo2026!'
  } > .env
fi
docker compose up -d --build
printf '\nСервер запускается: http://localhost:8080/health\n'
printf 'Вход в приложение: eliseev / EliseevDemo2026!\n'
printf 'Код регистрации других сотрудников: '
sed -n 's/^INVITATION_CODE=//p' .env
printf '\nAndroid-эмулятор: http://10.0.2.2:8080/\n'
printf 'Логи: docker compose logs -f server\nОстановка: docker compose stop\n'
