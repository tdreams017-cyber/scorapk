-- ORBIT CONTROL Unified PostgreSQL Database Schema
-- Covers all 12 core tables + security/replay tables, indexes, constraints, and retention views.

CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE IF NOT EXISTS users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    display_name TEXT NOT NULL,
    mfa_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    role TEXT NOT NULL DEFAULT 'OWNER' CHECK (role IN ('OWNER', 'ADMIN')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_users_email ON users (email);

CREATE TABLE IF NOT EXISTS user_settings (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    server_base_url TEXT NOT NULL DEFAULT 'https://api.orbitcontrol.local',
    preferred_stream_preset TEXT NOT NULL DEFAULT 'BALANCED_540P',
    auto_reconnect_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    require_session_approval_on_node BOOLEAN NOT NULL DEFAULT TRUE,
    audit_retention_days INTEGER NOT NULL DEFAULT 90 CHECK (audit_retention_days BETWEEN 7 AND 3650),
    push_notifications_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS devices (
    id TEXT PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_name TEXT NOT NULL,
    manufacturer TEXT NOT NULL,
    model TEXT NOT NULL,
    oem_vendor TEXT NOT NULL DEFAULT 'OTHER',
    android_version TEXT NOT NULL,
    sdk_int INTEGER NOT NULL CHECK (sdk_int >= 24),
    node_app_version TEXT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('MASTER', 'NODE')),
    is_online BOOLEAN NOT NULL DEFAULT FALSE,
    connection_quality TEXT NOT NULL DEFAULT 'OFFLINE',
    latency_ms INTEGER NOT NULL DEFAULT 0 CHECK (latency_ms >= 0),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    screen_sharing_active BOOLEAN NOT NULL DEFAULT FALSE,
    active_session_id TEXT,
    public_key_base64 TEXT NOT NULL DEFAULT '',
    public_key_fingerprint TEXT NOT NULL,
    device_secret_hash TEXT NOT NULL,
    fcm_token TEXT,
    telemetry_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    paired_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_devices_owner ON devices (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_devices_online ON devices (owner_user_id, is_online);

CREATE TABLE IF NOT EXISTS pairing_tokens (
    token_id TEXT PRIMARY KEY,
    code TEXT NOT NULL UNIQUE,
    mode TEXT NOT NULL CHECK (mode IN ('ONE_TIME', 'PERMANENT_ENROLLMENT')),
    master_device_id TEXT NOT NULL,
    master_device_name TEXT NOT NULL,
    master_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    server_base_url TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used BOOLEAN NOT NULL DEFAULT FALSE,
    claimed_by_device_id TEXT,
    claimed_payload_json JSONB,
    approved BOOLEAN,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_pairing_code ON pairing_tokens (code, expires_at);

CREATE TABLE IF NOT EXISTS device_sessions (
    id TEXT PRIMARY KEY,
    master_device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    node_device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    session_type TEXT NOT NULL CHECK (session_type IN ('SCREEN_SHARE', 'REMOTE_CONTROL', 'CAMERA_AUDIO', 'FILE_SYNC', 'FULL_MANAGEMENT')),
    state TEXT NOT NULL CHECK (state IN ('REQUESTING', 'ACTIVE', 'PAUSED', 'ENDED', 'REVOKED')),
    stream_resolution TEXT NOT NULL DEFAULT '720p',
    stream_fps INTEGER NOT NULL DEFAULT 24,
    audio_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    camera_lens TEXT NOT NULL DEFAULT 'NONE',
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_sessions_user ON device_sessions (user_id, state);
CREATE INDEX IF NOT EXISTS idx_sessions_node ON device_sessions (node_device_id, state);

CREATE TABLE IF NOT EXISTS device_permissions (
    id BIGSERIAL PRIMARY KEY,
    device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    permission_key TEXT NOT NULL,
    category TEXT NOT NULL CHECK (category IN ('NORMAL', 'SPECIAL', 'ENTERPRISE')),
    title TEXT NOT NULL,
    reason TEXT NOT NULL,
    is_granted BOOLEAN NOT NULL DEFAULT FALSE,
    is_supported BOOLEAN NOT NULL DEFAULT TRUE,
    grant_method TEXT NOT NULL,
    revoke_method TEXT NOT NULL,
    dependent_features_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (device_id, permission_key)
);

CREATE INDEX IF NOT EXISTS idx_permissions_device ON device_permissions (device_id);

CREATE TABLE IF NOT EXISTS device_capabilities (
    id BIGSERIAL PRIMARY KEY,
    device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    capability_key TEXT NOT NULL,
    label TEXT NOT NULL,
    supported BOOLEAN NOT NULL DEFAULT FALSE,
    enabled_now BOOLEAN NOT NULL DEFAULT FALSE,
    reason_if_unavailable TEXT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (device_id, capability_key)
);

CREATE INDEX IF NOT EXISTS idx_capabilities_device ON device_capabilities (device_id);

CREATE TABLE IF NOT EXISTS device_events (
    id BIGSERIAL PRIMARY KEY,
    device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    session_id TEXT REFERENCES device_sessions(id) ON DELETE SET NULL,
    event_type TEXT NOT NULL,
    payload_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_device_events_lookup ON device_events (device_id, created_at DESC);

CREATE TABLE IF NOT EXISTS file_transfers (
    id TEXT PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    direction TEXT NOT NULL CHECK (direction IN ('UPLOAD', 'DOWNLOAD')),
    file_name TEXT NOT NULL,
    mime_type TEXT NOT NULL,
    total_bytes BIGINT NOT NULL CHECK (total_bytes >= 0),
    transferred_bytes BIGINT NOT NULL DEFAULT 0 CHECK (transferred_bytes >= 0),
    chunk_size INTEGER NOT NULL DEFAULT 65536 CHECK (chunk_size > 0),
    expected_sha256 TEXT NOT NULL,
    verified_sha256 TEXT,
    integrity_verified BOOLEAN NOT NULL DEFAULT FALSE,
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'IN_PROGRESS', 'PAUSED', 'COMPLETED', 'FAILED', 'CANCELLED')),
    storage_path TEXT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_transfers_device ON file_transfers (device_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS notifications (
    id TEXT PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id TEXT NOT NULL,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    severity TEXT NOT NULL CHECK (severity IN ('INFO', 'WARNING', 'CRITICAL')),
    source_app TEXT NOT NULL DEFAULT 'ORBIT',
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_notifications_user ON notifications (user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS audit_logs (
    id TEXT PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id TEXT,
    session_id TEXT,
    actor_role TEXT NOT NULL,
    action TEXT NOT NULL,
    target TEXT NOT NULL,
    outcome TEXT NOT NULL,
    ip_address TEXT NOT NULL DEFAULT '0.0.0.0',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_audit_user_time ON audit_logs (user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS device_policies (
    device_id TEXT PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    is_device_owner_active BOOLEAN NOT NULL DEFAULT FALSE,
    is_device_admin_active BOOLEAN NOT NULL DEFAULT FALSE,
    password_min_length INTEGER NOT NULL DEFAULT 6 CHECK (password_min_length BETWEEN 4 AND 32),
    camera_disabled BOOLEAN NOT NULL DEFAULT FALSE,
    screen_capture_disabled BOOLEAN NOT NULL DEFAULT FALSE,
    kiosk_mode_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    kiosk_package_name TEXT NOT NULL DEFAULT '',
    auto_update_policy TEXT NOT NULL DEFAULT 'SYSTEM_DEFAULT',
    disallowed_packages_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    wifi_lockdown_ssid TEXT NOT NULL DEFAULT '',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS replay_nonces (
    nonce TEXT PRIMARY KEY,
    device_id TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_replay_nonces_exp ON replay_nonces (expires_at);
