# AimtoFit service and app

Use Docker Compose from this directory. The local stack starts PostgreSQL 17, Spring Boot, and Next.js. Set `POSTGRES_USER` and `POSTGRES_PASSWORD` in your environment or in a local `.env` based on `.env.example`. Use credentials for this local database.

```sh
docker compose -f docker-compose-local-stack.yml up -d --build --wait
docker compose -f docker-compose-local-stack.yml ps
curl -fsS http://localhost:8081/api/test
curl -fsS http://localhost:3001/api/test
```

Both requests return `hello` from a PostgreSQL query. Next.js is at http://localhost:3001 and Spring health is at http://localhost:8081/actuator/health. The local host ports 3001, 8081, and 5433 allow the default MJW local stack on 3000, 8080, and 5432 to run alongside it.

To run Spring directly against a local PostgreSQL instance, export its `POSTGRES_USER` and `POSTGRES_PASSWORD`, then use `mvn spring-boot:run`. The default JDBC target is `localhost:5432/postgres`. Set `DB_PORT=5433` if using the ATF Compose database from the host. Spring creates the local `atf_service` schema before Liquibase runs, using the same startup pattern as MJW.

On OCI, run `docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml up -d` with the existing DB VM settings supplied from the VM environment. See the [deployment runbook](docs/oci-phase-one.md) for schema setup, Caddy bindings, and verification.
