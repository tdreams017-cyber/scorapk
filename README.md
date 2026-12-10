# ORBIT CONTROL
**تحكّم بكل أجهزتك من مكان واحد**

Unified Personal Multi-Device Android Remote Management Platform built as a single Monorepo containing **ORBIT MASTER**, **ORBIT NODE**, **Shared Libraries**, **Database Schema**, and a **Unified TypeScript Backend**.

## Structure
- `apps/orbit-master/` — Controller app (`ORBIT-MASTER.apk`)
- `apps/orbit-node/` — Companion managed agent (`ORBIT-NODE.apk`)
- `shared/` — `shared-models`, `shared-security`, `shared-network`, `shared-ui`, `shared-utils`
- `backend/orbit-server/` — Unified REST + WebSocket + WebRTC signaling + SHA-256 File Relay
- `database/` — PostgreSQL 16 schema and retention migrations
- `infrastructure/` — Docker Compose (PostgreSQL, Redis, Coturn TURN, ORBIT Server)
- `release/` — Built Debug & Release APKs for ORBIT MASTER and ORBIT NODE

## Quick Start

### 1. Run Unified Backend
```bash
node --experimental-strip-types backend/orbit-server/src/index.ts
```
Or launch the full stack with PostgreSQL, Redis, and Coturn TURN:
```bash
docker compose -f infrastructure/docker-compose.yml up -d
```

### 2. Run Tests
Backend end-to-end integration tests:
```bash
node --experimental-strip-types --test backend/orbit-server/test/orbit_server.test.ts
```
Android unit & Robolectric CUJ tests:
```bash
./gradlew :shared:shared-security:testDebugUnitTest :apps:orbit-node:testDebugUnitTest :apps:orbit-master:core:testDebugUnitTest :app:testDebugUnitTest
```

### 3. Build Both Independent APKs
```bash
./gradlew buildOrbitApks
```
Outputs are placed in `release/`:
- `release/ORBIT-MASTER.apk`
- `release/ORBIT-MASTER-debug.apk`
- `release/ORBIT-NODE.apk`
- `release/ORBIT-NODE-debug.apk`
