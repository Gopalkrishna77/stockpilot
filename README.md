# StockPilot

Inventory, demand forecasting and reordering for wholesalers, distributors and retailers. It keeps a traceable stock ledger, imports sales history, forecasts weekly demand and recommends what to order, showing its arithmetic.

**Live demo: <https://stockpilot-demo.netlify.app>** (no sign-up; the free server may take a minute to wake up). Launched 19 December 2026. Sign-in, teams and roles, the audit log, the demo sandbox, products, suppliers, warehouses, a full stock ledger, CSV imports and sales history, demand forecasting (four methods, tested on weeks they never saw, with an automatic choice), reorder suggestions that show their working and record every decision, purchase orders (approved by someone else, received in parts, with lead times tracked), and analytics with charts and CSV downloads all work. See the [guide](docs/GUIDE.md), the [case study](docs/CASE_STUDY.md), how it is [deployed](docs/DEPLOYMENT.md) and [the plan](docs/PLAN.md).

**Stack:** Java 21, Spring Boot 4.1, PostgreSQL 16, React 19 (JavaScript), Vite, Tailwind CSS

## Run it locally (Windows)

You need JDK 21 (with `JAVA_HOME` set), Node 22.22 or newer, and PostgreSQL 16.

**Once**, from this folder:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\setup-local-db.ps1
cd frontend
npm ci
```

The script asks for your PostgreSQL admin password, creates StockPilot's own user and databases, and writes `backend/.env`.

**Each time**, from this folder:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\dev.ps1
```

This opens the API and the web app in two windows and then opens http://localhost:5190. Close the windows to stop them. StockPilot uses ports 5190 and 8090, so it can run next to InvoiceGuard (5180 and 8080).

### Email in local development

No email is really sent. Invitations and password-reset emails are saved, and you can read them at http://localhost:5190/dev/mailbox. That page shows every saved email to anyone who can reach it, so it is switched on only by `APP_DEV_MAILBOX=true` in `backend/.env`. It must never be on for a public site.

## Test it

```powershell
cd backend
.\mvnw.cmd verify
```

```powershell
cd frontend
npm run lint
npm test
```

Back-end tests use the separate `stockpilot_test` database.

**Browser tests** drive Microsoft Edge through whole journeys, including accessibility checks on every page. They start their own API (port 8091) and web app (port 5191) on the test database:

```powershell
cd backend
.\mvnw.cmd package -DskipTests
cd ..\frontend
npm run e2e
```

## Documentation

- [Original specification](docs/SPEC.md)
- [Requirements](docs/PRD.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Plan and progress](docs/PLAN.md)
- [How forecasts are made](docs/FORECASTING.md)

All demo data is fictional. The foundation (sign-in, teams, audit log, demo sandboxes, CI) is adapted from [InvoiceGuard](https://github.com/Gopalkrishna77/invoiceguard).
