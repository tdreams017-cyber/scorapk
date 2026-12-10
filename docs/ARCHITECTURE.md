# ORBIT CONTROL — Architecture & Security Specification

## 1. Monorepo Layout
- `apps/orbit-master/` + `apps/orbit-master/core/`: Primary controller Android application (18 screens).
- `apps/orbit-node/`: Companion managed Android application (11 screens + Foreground Services + AccessibilityService + MediaProjection + CameraX + DevicePolicyManager + SAF).
- `app/`: Primary AI Studio emulator launcher shell bound to `:apps:orbit-master:core`.
- `shared/`: `shared-models`, `shared-utils`, `shared-security`, `shared-network`, `shared-ui`.
- `backend/orbit-server/`: Unified TypeScript REST + RFC 6455 WebSocket + WebRTC signaling + chunked file transfer + audit server.
- `database/`: PostgreSQL schema (`001_initial_schema.sql`) and retention/view migrations (`002_retention_and_indexes.sql`).

## 2. Security & Consent Model
- **Zero-secret APKs**: All JWT signing secrets and server credentials live on the backend (`ORBIT_JWT_SECRET`).
- **Keystore Device Identity**: Both apps generate hardware-backed EC identity keys and AES-GCM encrypted secret storage via `OrbitKeystoreManager`.
- **Replay Protection**: Every WebSocket command envelope carries a monotonic `timestampMs` (`±60s` window) and unique `nonce` verified by `ReplayGuard` on both `orbit-server` and `ORBIT NODE`.
- **Transparent Consent**:
  - QR Pairing requires explicit Node approval before issuing per-device secrets.
  - Screen sharing triggers Android's system `MediaProjection` consent dialog + persistent notification with Stop action.
  - Camera/Mic sharing triggers a high-priority foreground notification.
  - Emergency Kill Switch immediately halts projection, camera, microphone, and remote sessions.

## 3. OEM Compatibility (Android 11–16)
- `OemCompatibilityProfile` surfaces targeted battery & autostart instructions for Samsung One UI, Xiaomi/Redmi HyperOS/MIUI, OnePlus OxygenOS, and Google Pixel.
- All Foreground Services declare explicit `foregroundServiceType` (`dataSync`, `mediaProjection`, `camera|microphone`).
