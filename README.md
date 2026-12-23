# SeeVia App Platform

The phone-side half of **SeeVia**, AI-assisted glasses for visually impaired people. It contains:

- a **command server** that takes an action requested by the glasses' voice server ("call Mum", "play this song", "walk me to…"), delivers it to the user's phone, and reports back what *really* happened;
- the **Android app** that executes those actions — SIM calls and texts, SMS and notification reading, Spotify, walking navigation, location, emergency contacts.

> Python 3.13 · FastAPI · PostgreSQL · Alembic · Firebase Cloud Messaging · Kotlin · Jetpack Compose

## Why it exists

The glasses talk to a voice server, but the wearer's phone is where calls, texts and music live. The platform bridges the two and makes one promise: **the wearer is never told something worked when it did not.** An HTTP `202` only means *recorded*. The server speaks success only after the phone reports it.

```mermaid
flowchart LR
  VH["Voice server<br/>(seevia-voice-server)"] -->|"POST command<br/>Bearer token, idempotent"| S
  subgraph S["Command server (server/)"]
    API[API] --> SV[Services] --> DB[(PostgreSQL)]
    W["Workers<br/>delivery · timeout · callback · emergency · wake"] --> DB
  end
  S -->|FCM data message| P["Android app (mobile/)"]
  P -->|"report the real result"| S
  S -->|callback| VH
```

| Repository | Role |
|---|---|
| [`seevia-voice-server`](https://github.com/hohoangluan/seevia-voice-server) | Speech, vision and intent; calls this platform for phone actions |
| [`seevia-app-platform`](https://github.com/hohoangluan/seevia-app-platform) | **This repo** — command server and Android app |
| [`your-eyes-esp32-firmware`](https://github.com/pngochuong/your-eyes-esp32-firmware) | Glasses firmware |

## Engineering highlights

- **Reliable delivery.** Commands are claimed by workers with leases (`FOR UPDATE SKIP LOCKED`), retried, expired by a timeout worker, and de-duplicated by idempotency key. A late report for an expired command is refused.
- **Strict layering.** `api → service → repository → PostgreSQL`, with adapters for FCM, callbacks and Spotify; workers never import routers. The rule is written down in [`claude.md`](claude.md) and enforced in review.
- **Contract first.** OpenAPI files in [`contracts/`](contracts/) are generated from the server code, and CI fails if they drift (`scripts/export_openapi.py --check`). Android DTOs follow the same contract.
- **Tested against the real database.** Locking, leases, JSONB and race conditions are tested on PostgreSQL, never SQLite. The suite has 550+ tests across unit, API and integration levels.
- **Emergency flow.** SOS calls relatives in turn, up to three rounds, and texts a location link.
- **Privacy by design.** Tokens are stored hashed; contact numbers reach the server as tails and hashes, not raw numbers; secrets are never logged.
- **Migrations, not magic.** The schema changes only through Alembic migrations, never at startup.

## What the phone app does

| Area | Actions |
|---|---|
| Calls and messages | Call or text a relative through the SIM, answer or reject an incoming call, read the latest texts aloud |
| Notifications | Forward messaging-app notices so the glasses can announce them |
| Music | Spotify playback, volume and track matching through Spotify App Remote |
| Navigation | Walking directions and a location feed while the glasses are guiding |
| Safety | Emergency contacts, SOS, location sharing |
| Glasses | Pairing, Wi-Fi provisioning over BLE, status |

## Getting started

### Server

```bash
cd server
uv sync
cp .env.example .env                      # never commit it

docker compose -f compose.test.yaml up -d # disposable PostgreSQL for tests, port 55432
uv run alembic upgrade head
uv run uvicorn app.main:app --app-dir src --port 8001
```

Quality gates (all must pass):

```bash
uv run ruff format --check . && uv run ruff check . && uv run mypy src tests
TEST_DATABASE_URL=postgresql+asyncpg://app_demo_test:app_demo_test@127.0.0.1:55432/app_demo_test uv run pytest
uv run python scripts/export_openapi.py --check
```

More: [`server/README.md`](server/README.md).

### Android app

```bash
cd mobile
# create local.properties (sdk.dir plus the youreyes.* keys in mobile/README.md) and add
# app/google-services.json from your own Firebase project — neither is committed
sh ./gradlew testDebugUnitTest assembleDebug
```

More: [`mobile/README.md`](mobile/README.md).

## Repository layout

```
server/        FastAPI app: api/, services/, repositories/, adapters/, workers/, migrations (alembic/), tests/
mobile/        Android app (package com.youreyes.app): actions/, command/, calls/, telephony/, media/, ui/
contracts/     OpenAPI generated from the server, plus the contract matrix
docs/          architecture, business contract, API guide, protocols, troubleshooting, design/
.github/       CI for server and mobile
claude.md      development rules and quality gates
```

## Documentation

| Document | About |
|---|---|
| [`docs/architecture.md`](docs/architecture.md) | Modules, request flow, states |
| [`docs/project-context.md`](docs/project-context.md) | The business contract (source of truth) |
| [`docs/external-client-api.md`](docs/external-client-api.md) | How a client such as the voice server calls the API |
| [`docs/MOBILE_APP_PROTOCOL.md`](docs/MOBILE_APP_PROTOCOL.md) | App ↔ server protocol: registration, commands, reports |
| [`docs/troubleshooting.md`](docs/troubleshooting.md) | Common problems |
| [`docs/design/specs/`](docs/design/specs/) | Design specs written before each app milestone |

Most documents are written in Vietnamese, the language of the product and the team.

Never commit `.env`, `local.properties`, `google-services.json`, Firebase service-account files or raw tokens.

## License

Original project source code and project-authored documentation are licensed under the [Apache License 2.0](LICENSE) to the extent the respective copyright holders have granted those rights and unless separately specified. Copyright and attribution notices must be preserved as required by the license; see [NOTICE](NOTICE).

Third-party dependencies, SDKs, external service integrations and media, including Firebase and Spotify, remain governed by their respective licenses and provider terms. This license does not grant rights to third-party trademarks or content.
