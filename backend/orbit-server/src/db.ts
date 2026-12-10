import { DatabaseSync } from 'node:sqlite';
import fs from 'node:fs';
import path from 'node:path';

export class OrbitDatabase {
  readonly db: DatabaseSync;

  constructor(dbPath: string = ':memory:') {
    if (dbPath !== ':memory:') {
      fs.mkdirSync(path.dirname(dbPath), { recursive: true });
    }
    this.db = new DatabaseSync(dbPath);
    this.db.exec('PRAGMA foreign_keys = ON;');
    this.db.exec('PRAGMA journal_mode = WAL;');
    this.initSchema();
  }

  private initSchema(): void {
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS users (
        id TEXT PRIMARY KEY,
        email TEXT NOT NULL UNIQUE,
        password_hash TEXT NOT NULL,
        display_name TEXT NOT NULL,
        mfa_enabled INTEGER NOT NULL DEFAULT 0,
        created_at_ms INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS user_settings (
        user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
        server_base_url TEXT NOT NULL,
        preferred_stream_preset TEXT NOT NULL DEFAULT 'BALANCED_540P',
        auto_reconnect_enabled INTEGER NOT NULL DEFAULT 1,
        require_session_approval_on_node INTEGER NOT NULL DEFAULT 1,
        audit_retention_days INTEGER NOT NULL DEFAULT 90,
        push_notifications_enabled INTEGER NOT NULL DEFAULT 1
      );

      CREATE TABLE IF NOT EXISTS devices (
        id TEXT PRIMARY KEY,
        owner_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        device_name TEXT NOT NULL,
        manufacturer TEXT NOT NULL,
        model TEXT NOT NULL,
        oem_vendor TEXT NOT NULL,
        android_version TEXT NOT NULL,
        sdk_int INTEGER NOT NULL,
        node_app_version TEXT NOT NULL,
        role TEXT NOT NULL,
        is_online INTEGER NOT NULL DEFAULT 0,
        connection_quality TEXT NOT NULL DEFAULT 'OFFLINE',
        latency_ms INTEGER NOT NULL DEFAULT 0,
        last_seen_ms INTEGER NOT NULL,
        screen_sharing_active INTEGER NOT NULL DEFAULT 0,
        active_session_id TEXT,
        public_key_fingerprint TEXT NOT NULL,
        device_secret_hash TEXT NOT NULL,
        telemetry_json TEXT NOT NULL
      );

      CREATE INDEX IF NOT EXISTS idx_devices_owner ON devices(owner_user_id);

      CREATE TABLE IF NOT EXISTS device_permissions (
        device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
        permission_key TEXT NOT NULL,
        record_json TEXT NOT NULL,
        updated_at_ms INTEGER NOT NULL,
        PRIMARY KEY (device_id, permission_key)
      );

      CREATE TABLE IF NOT EXISTS device_capabilities (
        device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
        capability_key TEXT NOT NULL,
        record_json TEXT NOT NULL,
        updated_at_ms INTEGER NOT NULL,
        PRIMARY KEY (device_id, capability_key)
      );

      CREATE TABLE IF NOT EXISTS pairing_tokens (
        token_id TEXT PRIMARY KEY,
        code TEXT NOT NULL UNIQUE,
        mode TEXT NOT NULL,
        master_device_id TEXT NOT NULL,
        master_device_name TEXT NOT NULL,
        master_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        server_base_url TEXT NOT NULL,
        expires_at_ms INTEGER NOT NULL,
        used INTEGER NOT NULL DEFAULT 0,
        claimed_payload_json TEXT,
        approved INTEGER
      );

      CREATE TABLE IF NOT EXISTS device_sessions (
        id TEXT PRIMARY KEY,
        master_device_id TEXT NOT NULL,
        node_device_id TEXT NOT NULL,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        type TEXT NOT NULL,
        state TEXT NOT NULL,
        started_at_ms INTEGER NOT NULL,
        expires_at_ms INTEGER NOT NULL,
        ended_at_ms INTEGER,
        stream_resolution TEXT NOT NULL DEFAULT '720p',
        stream_fps INTEGER NOT NULL DEFAULT 24,
        audio_enabled INTEGER NOT NULL DEFAULT 0,
        camera_lens TEXT NOT NULL DEFAULT 'NONE'
      );

      CREATE INDEX IF NOT EXISTS idx_sessions_user ON device_sessions(user_id, state);

      CREATE TABLE IF NOT EXISTS device_events (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        device_id TEXT NOT NULL,
        session_id TEXT,
        event_type TEXT NOT NULL,
        payload_json TEXT NOT NULL,
        created_at_ms INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS file_transfers (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        device_id TEXT NOT NULL,
        direction TEXT NOT NULL,
        file_name TEXT NOT NULL,
        mime_type TEXT NOT NULL,
        total_bytes INTEGER NOT NULL,
        transferred_bytes INTEGER NOT NULL,
        chunk_size INTEGER NOT NULL,
        expected_sha256 TEXT NOT NULL,
        verified_sha256 TEXT,
        integrity_verified INTEGER NOT NULL DEFAULT 0,
        status TEXT NOT NULL,
        storage_path TEXT NOT NULL,
        updated_at_ms INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS notifications (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        device_id TEXT NOT NULL,
        title TEXT NOT NULL,
        body TEXT NOT NULL,
        severity TEXT NOT NULL,
        source_app TEXT NOT NULL,
        is_read INTEGER NOT NULL DEFAULT 0,
        created_at_ms INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS audit_logs (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        device_id TEXT,
        session_id TEXT,
        actor_role TEXT NOT NULL,
        action TEXT NOT NULL,
        target TEXT NOT NULL,
        outcome TEXT NOT NULL,
        ip_address TEXT NOT NULL,
        created_at_ms INTEGER NOT NULL
      );

      CREATE INDEX IF NOT EXISTS idx_audit_user ON audit_logs(user_id, created_at_ms DESC);

      CREATE TABLE IF NOT EXISTS device_policies (
        device_id TEXT PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
        policy_json TEXT NOT NULL,
        updated_at_ms INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS replay_nonces (
        nonce TEXT PRIMARY KEY,
        device_id TEXT NOT NULL,
        expires_at_ms INTEGER NOT NULL
      );
    `);
  }

  recordNonceIfFresh(nonce: string, deviceId: string, timestampMs: number, maxSkewMs = 60_000): boolean {
    const now = Date.now();
    if (!nonce || nonce.length < 8 || Math.abs(now - timestampMs) > maxSkewMs) return false;
    this.db.prepare('DELETE FROM replay_nonces WHERE expires_at_ms < ?').run(now);
    try {
      this.db
        .prepare('INSERT INTO replay_nonces (nonce, device_id, expires_at_ms) VALUES (?, ?, ?)')
        .run(nonce, deviceId, now + maxSkewMs);
      return true;
    } catch {
      return false;
    }
  }

  close(): void {
    this.db.close();
  }
}
