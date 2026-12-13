# SelfBlog — agent notes

Entrypoint for agents. Two independent projects: `backend/` (Spring Boot 3.3 + MyBatis Plus + Java 21) and `frontend/` (Vue 3.5 + Vite 6 + Pinia). There is no root build manifest or npm workspace; run commands inside the relevant project.

## Read the detailed notes first

Start with [CONTRIBUTING.md](CONTRIBUTING.md) for current commands and validation; [docs/README.md](docs/README.md) indexes other guides.

- Touching `backend/` → read **`docs/agents/backend.md`**: verified Maven Wrapper commands, H2/MySQL/SQLite schema rules, change boundaries, reader HTML/discovery/JSON-LD rules, post-publishing and unique-constraint fixes.
- Touching `frontend/` → read **`docs/agents/frontend.md`**: provisioned-Node setup, all gates, jsdom/`?raw` testing traps, dark-mode and GFM contracts.
- Preserve the rules in root `CLAUDE.md` and `frontend/CLAUDE.md`: before backend edits, read the complete related Controller → Service → Mapper → Entity chain; update affected README files and `CHANGELOG.md` for code changes. Their version/setup details can be stale; use manifests and configuration as authority.

## Fast path

Run the backend runner at the repository root with JDK 21 and Python 3.9+, using `scripts/test_backend.py h2` or `sqlite`. Use the isolated MySQL configuration from CI, never a production database. Run frontend checks inside `frontend/` with a Node version from `package.json`. For focused Maven tests, pass `-Dskip.frontend=true` to skip rebuilding frontend assets.

## CI (`.github/workflows/ci.yml`)

Keep every check green; backend checks share the repository test runner:

- `backend`: full suites on H2 and isolated SQLite files (Temurin 21).
- `frontend`: `npm ci` (Node 24.15.0) + lint/format/type/test/deployment/build.
- `mysql`: initializes real MySQL 8 from `backend/schema-fresh-install.sql`, then runs the full suite through the local-only test runner. Never point that runner at an application database.
- `docker`: builds `backend/Dockerfile` with the repository-root context, starts the container on SQLite, waits for `/actuator/health`, and greps the server-rendered home HTML for `seo-reading`.

## Project-wide records

- `frontend/vercel.json` is a **proxy generator**, not a static frontend (`framework: null` + `scripts/build-vercel-proxy.mjs` → Build Output v3 forwarding to one origin; invalid/self-referencing origins fail the build). `npm run test:deployment` covers both adapters.
- MySQL fresh installs use `backend/schema-fresh-install.sql` (renamed from `schema.sql` on 2026-10-17 because it contains `DROP TABLE`); existing databases only run `migration-selfblog.sql`. Docker Compose mounts the renamed file. `backend/entrypoint.sh` and the unused `backend/.dockerignore` were deleted (build context is the repository root).
- Verification evidence lives in `docs/reviews/` (page-management, SEO/deployment) and `docs/decisions/` (ADRs). Known unverified limits: a real Vercel deployment and search-engine indexing have never been exercised; treat runtime metadata as metadata, not as proof either happens.
- Dead-code history and the 2026-10-17 frontend legacy cleanup (47 files across two waves) are recorded in `docs/agents/frontend.md`; backend community endpoints/tables are intentionally retained as an admin-only API surface.
