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
and does not query PostgreSQL.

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
