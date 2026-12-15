# LiveSignalMap

Backend for Wi-Fi and mobile signal heatmap in university buildings.

## 📖 About

(Что делает проект, зачем, для кого)

## 🛠 Tech Stack

- Java 21
- Spring Boot 3.5.10
- PostgreSQL 17
- Liquibase
- QueryDSL
- OpenClover (coverage)
- Docker + GitHub Actions

## 🚀 Getting Started

### Prerequisites
- Java 21
- Docker Desktop
- Maven (или использовать `./mvnw`)

### Run with Docker (recommended)

Скопируйте `.env.example` в `.env` и заполните `ADMIN_USERNAME` и
`ADMIN_PASSWORD_HASH` существующим логином и BCrypt-хешем. Хеш в `.env`
заключите в одинарные кавычки, чтобы Compose сохранил знаки `$`.

Для уже запущенной базы примените окружение командой
`docker compose up -d --no-deps --force-recreate app`.
Справочник доступен на `http://localhost:8081/api/auditoriums/map-regions`.

docker-compose up --build

### Run locally
./mvnw spring-boot:run

## Production на VPS

Команды выполняются в Bash из корня backend-репозитория на Ubuntu 24.04.
Для HTTPS подготовьте DNS-запись API и сертификат с приватным ключом для этого домена.

### Настройка окружения

```bash
sudo apt-get update
sudo apt-get install -y nginx apache2-utils openssl
(
  set -euo pipefail
  set -o noclobber
  umask 077
  admin_hash=$(htpasswd -nBC 10 admin)
  postgres_password=$(openssl rand -hex 32)
  printf "ADMIN_USERNAME=admin\nADMIN_PASSWORD_HASH='%s'\nPOSTGRES_PASSWORD=%s\n" \
    "${admin_hash#admin:}" "$postgres_password" > .env
)
chmod 600 .env
```

`htpasswd` запросит пароль администратора интерактивно и создаст BCrypt-хеш
с префиксом `$2y$`, который принимает текущий `BCryptPasswordEncoder`.
Если заполняете `.env` вручную, заключите весь хеш в одинарные кавычки.
Оставьте каждый знак `$` в исходном виде. Compose снимет кавычки и передаст
хеш приложению без подстановки. При создании файла блок выше остановится,
если `.env` уже существует. Используйте тот же пароль PostgreSQL при повторном
запуске с существующим томом. PostgreSQL применяет `POSTGRES_PASSWORD` при
первичной инициализации тома.

### Запуск и проверка

```bash
chmod +x mvnw
docker compose --env-file .env -f docker-compose.prod.yaml config --quiet
docker compose --env-file .env -f docker-compose.prod.yaml up -d --build --wait --wait-timeout 180
docker compose --env-file .env -f docker-compose.prod.yaml ps
curl -fsS http://127.0.0.1:8081/actuator/health
```

Ожидаемый ответ API — `{"status":"UP"}`. Проверка учитывает доступность PostgreSQL.
Compose создаёт том `livesignalmap-prod_postgres-data` для production.

Создайте `/etc/nginx/sites-available/livesignalmap`. Подставьте свой домен и
пути к цепочке сертификатов и приватному ключу.

```nginx
server {
    listen 443 ssl;
    server_name api.example.com;

    ssl_certificate /etc/letsencrypt/live/api.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/api.example.com/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8081;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

```bash
sudo ln -s /etc/nginx/sites-available/livesignalmap /etc/nginx/sites-enabled/livesignalmap
sudo nginx -t && sudo systemctl reload nginx
curl -fsS https://api.example.com/actuator/health
```

### Резервное копирование и остановка

Создайте дамп PostgreSQL перед остановкой. Команда сохраняет итоговый файл
после успешного завершения `pg_dump`.

```bash
(
  set -e
  umask 077
  backup_dir="$HOME/livesignalmap-backups"
  mkdir -p "$backup_dir"
  backup=$(mktemp "$backup_dir/signalmap-$(date -u +%Y%m%dT%H%M%SZ).XXXXXX")
  trap 'rm -f -- "$backup"' EXIT
  docker compose --env-file .env -f docker-compose.prod.yaml exec -T db \
    pg_dump -U signalmap -d signalmap -Fc > "$backup"
  mv -- "$backup" "$backup.dump"
)
docker compose --env-file .env -f docker-compose.prod.yaml down
```

`down` сохраняет именованный том PostgreSQL.

## 🔌 API Endpoints

| Method | Endpoint | Access |
|--------|----------|--------|
| GET | /api/auditoriums/map-regions | Public |
| GET | /api/v2/heatmap/wifi | Public |
| GET | /api/v2/heatmap/mobile | Public |
| GET | /api/heatmap/wifi, /api/heatmap/mobile | Blocked for all clients |
| POST | /api/v2/measurements/wifi | Public |
| POST | /api/v2/measurements/mobile | Public |
| GET | /actuator/health | Public service health status |
| GET | /api/auditoriums, /api/auditoriums/{id} | ADMIN |
| GET | /api/bssid, /api/bssid/{bssid} | ADMIN |
| POST | /api/auditoriums, /api/bssid | ADMIN |
| PUT | /api/auditoriums/{id} | ADMIN |
| DELETE | /api/auditoriums/{id}, /api/bssid/{id} | ADMIN |

The legacy heatmap routes return HTTP 401 to anonymous clients and HTTP 403 to
authenticated clients, including ADMIN.

Admin routes require HTTP Basic authentication. Legacy measurement POST routes,
Swagger UI, OpenAPI and other Actuator routes are blocked. The Compose app
healthcheck uses `GET /actuator/health`, which returns only the overall status
and checks PostgreSQL in production.

## 🧪 Testing

./mvnw clean verify

- 21 tests passing
- Coverage: 57.1% (code), 71.4% (classes)
- Testcontainers for isolation
- OpenClover report: `target/site/clover/index.html`

## 🐳 Docker

docker-compose up --build

## 🔧 Configuration

Environment variables:
- `SPRING_DATASOURCE_URL`
- `SPRING_DATASOURCE_USERNAME`
- `SPRING_DATASOURCE_PASSWORD`

## 📊 Coverage

![Clover Report](docs/clover-screenshot.png)

## 📝 Design Decisions

- **Kafka not used**: for the current load (hundreds of measurements per semester),
  monolith + PostgreSQL is sufficient. Kafka would be added if load grows
  or if microservices are introduced.
- **Aggregation on server**: client sends raw measurements, server computes
  averages. This ensures a single source of truth and allows clients
  (Android, iOS, web) to stay thin.
- **Filtering**: measurements with zero or unrealistic values are excluded
  from heatmap. Groups with fewer than 3 measurements are hidden
  to avoid misleading statistics.

## 👥 Team

- Backend: Maxim
- Mobile: Maxim
- UI/UX: (name)
- QA: (name)

## 📄 License

Educational project. Not for commercial use.
