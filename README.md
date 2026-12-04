# OOP Project

Monorepo: Next.js frontend + Spring Boot backend + PostgreSQL.

| Part     | Path            | Stack                                         | Port |
| -------- | --------------- | --------------------------------------------- | ---- |
| Frontend | `apps/frontend` | Next.js, TypeScript, Tailwind, shadcn/ui      | 3000 |
| Backend  | `apps/backend`  | Spring Boot 4, Java 25, Maven, JPA, Flyway    | 8080 |
| Database | `docker-compose.yml` | PostgreSQL 17                            | 5432 |

## Getting started

Requires Docker, JDK 25, Node.js 24+.

```bash
cp .env.example .env
docker compose up -d
```

```bash
# Backend  → http://localhost:8080/actuator/health
cd apps/backend
./mvnw spring-boot:run
```

```bash
# Frontend → http://localhost:3000
cd apps/frontend
cp .env.example .env.local
npm install
npm run dev
```

## Configuration

| Variable               | Used by  | Default                                 |
| ---------------------- | -------- | --------------------------------------- |
| `POSTGRES_*`           | Database | see `.env.example`                      |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Backend | `jdbc:postgresql://localhost:5432/oop` |
| `CORS_ALLOWED_ORIGINS` | Backend  | `http://localhost:3000`                 |
| `NEXT_PUBLIC_API_URL`  | Frontend | `http://localhost:8080`                 |
