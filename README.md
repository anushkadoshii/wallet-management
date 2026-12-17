# Kosh

![CI](https://github.com/anushkadoshii/wallet-management/actions/workflows/ci.yml/badge.svg)

A double-entry wallet and payments ledger. Every money movement is a journal entry whose postings sum to zero,
balances never go negative under concurrent payments, and ledger history can't be edited or deleted.

**Status:** v0.1: `ledger-service` only. Payments, bank connector and Kafka come next.

## Features

- Customer wallets, merchants and system accounts (bank clearing, fee revenue, ...)
- Transfers with an `Idempotency-Key` header (safe to retry)
- Holds: authorize, capture (full or partial), void, auto-expire
- Merchant fees in basis points, wallet limits (max balance, daily outflow, single payment)
- Statements and balance as of any point in time
- Four overdraft strategies (conditional, pessimistic, optimistic, serializable), benchmarked in
  [tests/reports/concurrency.md](tests/reports/concurrency.md)

**Stack:** Java 21, Spring Boot 4, PostgreSQL 16, Flyway, Testcontainers, GitHub Actions.

## Run it

Needs JDK 21 and Docker.

1. Start Postgres. Create `infra/.env` with:
   ```
   POSTGRES_USER=user
   POSTGRES_PASSWORD=password123
   ```
   then:
   ```
   cd infra
   docker compose up -d
   ```
2. Start the service (the `dev` profile adds `POST /dev/top-ups` for adding test money):
   ```
   cd services/ledger-service
   ./mvnw spring-boot:run "-Dspring-boot.run.profiles=dev"
   ```
3. Open the API docs at http://localhost:8080/swagger-ui.html

## Run the tests

```
cd services/ledger-service
./mvnw verify
```

Docker must be running: the tests start their own Postgres with Testcontainers, so `docker compose` isn't needed.
