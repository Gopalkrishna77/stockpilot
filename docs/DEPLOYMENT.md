# Deploying StockPilot (free hosting)

Status: **live since 2026-12-19.**

| Part | Where | Update it with |
|---|---|---|
| Web app | <https://stockpilot-demo.netlify.app> | `scripts/deploy-web.ps1` |
| API | <https://stockpilot-api-t05n.onrender.com> (Render, free, Singapore) | `scripts/deploy-api.ps1`, once GitHub's checks pass |
| Database | Neon project `stockpilot` (PostgreSQL 16, free) | Migrations run when the API starts |

StockPilot has its own Render service, Neon project and Netlify site; nothing is shared with InvoiceGuard. Render's automatic deploys are off: pushing to GitHub deploys nothing until the checks pass and `scripts/deploy-api.ps1` runs. The keys the scripts use are in `.env.deploy`, which Git ignores. Type secrets only into the Neon, Render and Netlify dashboards. Never put them in Git, chat or screenshots.

## 1. Database: Neon
1. Create a project called `stockpilot` with **PostgreSQL 16**, in Singapore if it is offered.
2. Copy the **direct** connection details (connection pooling off): host, database, user and password.

## 2. API: Render
1. **New → Blueprint**, select the GitHub repository. Render reads `render.yaml`.
2. Enter:

| Key | Value |
|---|---|
| `DB_URL` | `jdbc:postgresql://HOST/DATABASE?sslmode=require` |
| `DB_USERNAME` | Neon user |
| `DB_PASSWORD` | Neon password |
| `APP_WEB_ORIGIN` | The Netlify address, `https://YOUR-SITE.netlify.app`, no trailing slash |

`render.yaml` already turns sign-ups off, the demo on and real email off, and limits the demo to 30 sandboxes of 6 hours each (see below).

3. When it is live, `https://YOUR-API.onrender.com/health` shows `{"status":"UP"}`.

**Never set `APP_DEV_MAILBOX=true` on a public server.** It shows every email, including password-reset links, to anyone.

### The public demo and the free database
Each sandbox holds about 10 MB, mostly 2½ years of weekly sales. Neon's free plan stores 0.5 GB, so:

| Key | Value on Render | Meaning |
|---|---|---|
| `APP_DEMO_MAX_LIVE` | `30` | Most sandboxes at one time; more visitors are asked to try again later |
| `APP_DEMO_LIFETIME_HOURS` | `6` | Age at which a sandbox is deleted |
| `APP_DEMO_PER_ADDRESS_PER_HOUR` | `5` | New sandboxes per network address |

Expired sandboxes are deleted every 20 minutes while the server is awake, and before each new demo starts. Each new sandbox runs its first forecast in the background; the Reorder and Analytics pages fill in when it finishes.

## 3. Web app: Netlify
1. Fill in the Render address and the site ID in `scripts/deploy-web.ps1`, then run it. It builds locally and uploads the files, so Netlify never needs the repository.
2. If the site's address differs from the one given to Render, update `APP_WEB_ORIGIN` there.

## 4. Check it
- The sign-in page shows "Everything is running", and the version matches the latest commit.
- The browser console shows no Content Security Policy or CORS errors.
- A demo opens, its forecast finishes, Reorder and Analytics fill in, and a CSV downloads.
- Leave it for 20 minutes, reload, and record the wake-up time in `PLAN.md`.

## Rollback
- **Web app or API:** redeploy an earlier version from the Netlify or Render dashboard.
- **Database:** migrations only go forwards. Fix a bad one with a new migration.

## Backup and restore
1. Run `scripts/backup-db.ps1`. It writes a private SQL file to `backups/`, which Git ignores.
2. Restore it into an **empty** PostgreSQL 16 database: `psql -v ON_ERROR_STOP=1 -1 -d EMPTY_DATABASE -f FILE`.

Don't use `pg_dump` alone: Neon adds a `pg_attver` setting that other servers refuse, and the script removes it. Tested on 2026-12-19: organisations, sales, movements, orders, stock value, ledger value and audit events matched the live database exactly, and the ledger still refused edits.
