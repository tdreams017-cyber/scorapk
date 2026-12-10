import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { OrbitDatabase } from './db.ts';
import {
  generateDeviceSecret,
  hashPassword,
  hashSecret,
  RateLimiter,
  resolveSafeStoragePath,
  signJwt,
  verifyJwt,
  verifyPassword,
} from './security.ts';
import { OrbitWebSocketGateway } from './wsGateway.ts';

export interface OrbitServerOptions {
  dbPath?: string;
  uploadDir?: string;
  port?: number;
}

export function createOrbitServer(options: OrbitServerOptions = {}) {
  const db = new OrbitDatabase(options.dbPath ?? path.resolve('data/orbit.sqlite'));
  const uploadDir = path.resolve(options.uploadDir ?? 'data/transfers');
  fs.mkdirSync(uploadDir, { recursive: true });
  const wsGateway = new OrbitWebSocketGateway(db);
  const limiter = new RateLimiter(60_000, 300);

  function writeAudit(
    userId: string,
    actorRole: string,
    action: string,
    target: string,
    outcome: string,
    ip: string,
    deviceId: string | null = null,
    sessionId: string | null = null
  ) {
    db.db
      .prepare(
        `INSERT INTO audit_logs (id, user_id, device_id, session_id, actor_role, action, target, outcome, ip_address, created_at_ms)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
      )
      .run(crypto.randomUUID(), userId, deviceId, sessionId, actorRole, action, target, outcome, ip, Date.now());
  }

  function pushNotification(
    userId: string,
    deviceId: string,
    title: string,
    body: string,
    severity: 'INFO' | 'WARNING' | 'CRITICAL' = 'INFO',
    sourceApp = 'ORBIT'
  ) {
    db.db
      .prepare(
        `INSERT INTO notifications (id, user_id, device_id, title, body, severity, source_app, is_read, created_at_ms)
         VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?)`
      )
      .run(crypto.randomUUID(), userId, deviceId, title, body, severity, sourceApp, Date.now());
  }

  const server = http.createServer(async (req, res) => {
    const ip = req.socket.remoteAddress ?? '0.0.0.0';
    if (!limiter.allow(ip)) {
      return sendJson(res, 429, { error: 'Rate limit exceeded', code: 'RATE_LIMITED' });
    }

    const reqUrl = new URL(req.url ?? '/', 'http://localhost');
    const pathname = reqUrl.pathname;
    const method = req.method ?? 'GET';

    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Cache-Control', 'no-store');

    try {
      if (method === 'GET' && pathname === '/health') {
        return sendJson(res, 200, {
          status: 'ok',
          service: 'orbit-server',
          connectedDevices: wsGateway.getConnectedDeviceIds().length,
          timestampMs: Date.now(),
        });
      }

      if (method === 'GET' && pathname === '/openapi.yaml') {
        const specPath = path.resolve(import.meta.dirname, '../openapi.yaml');
        if (fs.existsSync(specPath)) {
          res.writeHead(200, { 'Content-Type': 'application/yaml; charset=utf-8' });
          res.end(fs.readFileSync(specPath, 'utf8'));
          return;
        }
      }

      if (method === 'POST' && pathname === '/api/v1/auth/register') {
        const body = await readJsonBody(req);
        const email = String(body.email ?? '').trim().toLowerCase();
        const password = String(body.password ?? '');
        const displayName = String(body.displayName ?? '').trim();

        if (!email.includes('@') || password.length < 8 || !displayName) {
          return sendJson(res, 400, { error: 'Valid email, displayName, and 8+ char password required' });
        }

        const existing = db.db.prepare('SELECT id FROM users WHERE email = ?').get(email);
        if (existing) {
          return sendJson(res, 409, { error: 'Email already registered' });
        }

        const userId = crypto.randomUUID();
        const now = Date.now();
        db.db
          .prepare('INSERT INTO users (id, email, password_hash, display_name, mfa_enabled, created_at_ms) VALUES (?, ?, ?, ?, 0, ?)')
          .run(userId, email, hashPassword(password), displayName, now);
        db.db
          .prepare('INSERT INTO user_settings (user_id, server_base_url) VALUES (?, ?)')
          .run(userId, 'https://api.orbitcontrol.local');

        const accessToken = signJwt(userId, email);
        const refreshToken = signJwt(userId, email, 86400 * 30);
        writeAudit(userId, 'OWNER', 'AUTH_REGISTER', email, 'SUCCESS', ip);

        return sendJson(res, 201, {
          user: { id: userId, email, displayName, createdAtEpochMs: now, mfaEnabled: false },
          tokens: { accessToken, refreshToken, expiresAtEpochMs: now + 86400 * 7 * 1000 },
        });
      }

      if (method === 'POST' && pathname === '/api/v1/auth/login') {
        const body = await readJsonBody(req);
        const email = String(body.email ?? '').trim().toLowerCase();
        const password = String(body.password ?? '');
        const user = db.db
          .prepare('SELECT id, email, password_hash, display_name, mfa_enabled, created_at_ms FROM users WHERE email = ?')
          .get(email) as
          | { id: string; email: string; password_hash: string; display_name: string; mfa_enabled: number; created_at_ms: number }
          | undefined;

        if (!user || !verifyPassword(password, user.password_hash)) {
          return sendJson(res, 401, { error: 'Invalid credentials' });
        }

        const now = Date.now();
        const accessToken = signJwt(user.id, user.email);
        const refreshToken = signJwt(user.id, user.email, 86400 * 30);
        writeAudit(user.id, 'OWNER', 'AUTH_LOGIN', email, 'SUCCESS', ip);

        return sendJson(res, 200, {
          user: {
            id: user.id,
            email: user.email,
            displayName: user.display_name,
            createdAtEpochMs: user.created_at_ms,
            mfaEnabled: Boolean(user.mfa_enabled),
          },
          tokens: { accessToken, refreshToken, expiresAtEpochMs: now + 86400 * 7 * 1000 },
        });
      }

      // Unauthenticated Node pairing claim using valid unexpired pairing code
      if (method === 'POST' && pathname === '/api/v1/pairing/claim') {
        const body = await readJsonBody(req);
        const code = String(body.code ?? '').trim().toUpperCase();
        const row = db.db
          .prepare('SELECT * FROM pairing_tokens WHERE code = ?')
          .get(code) as Record<string, unknown> | undefined;

        if (!row) return sendJson(res, 404, { error: 'Pairing token not found' });
        if (Number(row.expires_at_ms) < Date.now()) {
          return sendJson(res, 410, { error: 'Pairing token expired' });
        }
        if (row.mode === 'ONE_TIME' && Number(row.used) === 1) {
          return sendJson(res, 409, { error: 'One-time pairing token already used' });
        }

        db.db
          .prepare('UPDATE pairing_tokens SET claimed_payload_json = ? WHERE token_id = ?')
          .run(JSON.stringify(body), String(row.token_id));

        return sendJson(res, 200, {
          tokenId: row.token_id,
          code: row.code,
          mode: row.mode,
          masterDeviceId: row.master_device_id,
          masterDeviceName: row.master_device_name,
          masterUserId: row.master_user_id,
          serverBaseUrl: row.server_base_url,
          expiresAtEpochMs: row.expires_at_ms,
          used: Boolean(row.used),
        });
      }

      // Authenticated routes
      const auth = (req.headers['authorization'] as string | undefined) ?? '';
      const token = auth.startsWith('Bearer ') ? auth.slice(7).trim() : '';
      const claims = verifyJwt(token);
      if (!claims) {
        return sendJson(res, 401, { error: 'Authentication required' });
      }

      if (method === 'POST' && pathname === '/api/v1/pairing/tokens') {
        const body = await readJsonBody(req);
        const tokenId = crypto.randomUUID();
        const mode = body.mode === 'PERMANENT_ENROLLMENT' ? 'PERMANENT_ENROLLMENT' : 'ONE_TIME';
        const code = `ORB-${crypto.randomBytes(3).toString('hex').toUpperCase()}`;
        const ttlMs = mode === 'PERMANENT_ENROLLMENT' ? 365 * 86400_000 : 15 * 60_000;
        const expiresAt = Date.now() + ttlMs;
        const srvUrl = String(body.serverBaseUrl ?? `http://${req.headers.host ?? '10.0.2.2:8443'}`);

        db.db
          .prepare(
            `INSERT INTO pairing_tokens (token_id, code, mode, master_device_id, master_device_name, master_user_id, server_base_url, expires_at_ms, used)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)`
          )
          .run(
            tokenId,
            code,
            mode,
            String(body.masterDeviceId ?? ''),
            String(body.masterDeviceName ?? 'ORBIT MASTER'),
            claims.sub,
            srvUrl,
            expiresAt
          );

        writeAudit(claims.sub, 'MASTER', 'PAIRING_TOKEN_CREATED', code, 'SUCCESS', ip);
        return sendJson(res, 201, {
          tokenId,
          code,
          mode,
          masterDeviceId: String(body.masterDeviceId ?? ''),
          masterDeviceName: String(body.masterDeviceName ?? 'ORBIT MASTER'),
          masterUserId: claims.sub,
          serverBaseUrl: srvUrl,
          expiresAtEpochMs: expiresAt,
          used: false,
        });
      }

      if (method === 'POST' && pathname === '/api/v1/pairing/approve') {
        const body = await readJsonBody(req);
        const tokenId = String(body.tokenId ?? '');
        const approved = Boolean(body.approved);
        const row = db.db
          .prepare('SELECT * FROM pairing_tokens WHERE token_id = ? AND master_user_id = ?')
          .get(tokenId, claims.sub) as Record<string, unknown> | undefined;
        if (!row) return sendJson(res, 404, { error: 'Pairing token not found' });

        if (!approved) {
          db.db.prepare('UPDATE pairing_tokens SET approved = 0, used = 1 WHERE token_id = ?').run(tokenId);
          writeAudit(claims.sub, 'OWNER', 'PAIRING_REJECTED', String(body.nodeDeviceId ?? ''), 'DENIED', ip);
          return sendJson(res, 200, { approved: false, deviceId: String(body.nodeDeviceId ?? '') });
        }

        const claimed = row.claimed_payload_json
          ? (JSON.parse(String(row.claimed_payload_json)) as Record<string, unknown>)
          : body;
        const deviceId = String(claimed.nodeDeviceId ?? body.nodeDeviceId ?? crypto.randomUUID());
        const deviceSecret = generateDeviceSecret();
        const now = Date.now();

        const defaultTelemetry = {
          batteryPercent: 100,
          isCharging: false,
          storageUsedBytes: 0,
          storageTotalBytes: 0,
          ramUsedMb: 0,
          ramTotalMb: 0,
          networkType: 'Wi-Fi',
          wifiEnabled: true,
          bluetoothEnabled: false,
          gpsEnabled: false,
          volumeLevelPercent: 50,
          brightnessPercent: 60,
          screenWidthPx: 1080,
          screenHeightPx: 2400,
        };

        db.db
          .prepare(
            `INSERT INTO devices (
              id, owner_user_id, device_name, manufacturer, model, oem_vendor, android_version, sdk_int,
              node_app_version, role, is_online, connection_quality, latency_ms, last_seen_ms,
              screen_sharing_active, active_session_id, public_key_fingerprint, device_secret_hash, telemetry_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'NODE', 1, 'GOOD', 25, ?, 0, NULL, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
              owner_user_id = excluded.owner_user_id,
              device_name = excluded.device_name,
              device_secret_hash = excluded.device_secret_hash,
              last_seen_ms = excluded.last_seen_ms`
          )
          .run(
            deviceId,
            claims.sub,
            String(claimed.nodeDeviceName ?? 'ORBIT NODE'),
            String(claimed.manufacturer ?? 'Android'),
            String(claimed.model ?? 'Device'),
            'OTHER',
            String(claimed.androidVersion ?? '14'),
            Number(claimed.sdkInt ?? 34),
            String(claimed.nodeAppVersion ?? '1.0.0'),
            now,
            String(claimed.publicKeyFingerprint ?? 'FP-LOCAL'),
            hashSecret(deviceSecret),
            JSON.stringify(defaultTelemetry)
          );

        db.db
          .prepare('UPDATE pairing_tokens SET approved = 1, used = CASE WHEN mode = ? THEN 1 ELSE used END WHERE token_id = ?')
          .run('ONE_TIME', tokenId);

        writeAudit(claims.sub, 'OWNER', 'PAIRING_APPROVED', deviceId, 'SUCCESS', ip, deviceId);
        pushNotification(claims.sub, deviceId, 'Device Paired', `${claimed.nodeDeviceName ?? deviceId} linked to ORBIT CONTROL.`, 'INFO');

        const deviceRecord = loadDevice(db, deviceId);
        return sendJson(res, 200, { approved: true, deviceId, deviceSecret, deviceRecord });
      }

      if (method === 'POST' && pathname === '/api/v1/devices/register') {
        const body = await readJsonBody(req);
        const deviceId = String(body.id ?? '').trim();
        if (!deviceId) return sendJson(res, 400, { error: 'Device id required' });

        const now = Date.now();
        const existing = db.db.prepare('SELECT id, owner_user_id FROM devices WHERE id = ?').get(deviceId) as
          | { id: string; owner_user_id: string }
          | undefined;
        if (existing && existing.owner_user_id !== claims.sub) {
          return sendJson(res, 403, { error: 'Device owned by another account' });
        }

        const secretHash = hashSecret(generateDeviceSecret());
        db.db
          .prepare(
            `INSERT INTO devices (
              id, owner_user_id, device_name, manufacturer, model, oem_vendor, android_version, sdk_int,
              node_app_version, role, is_online, connection_quality, latency_ms, last_seen_ms,
              screen_sharing_active, active_session_id, public_key_fingerprint, device_secret_hash, telemetry_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
              device_name = excluded.device_name,
              is_online = excluded.is_online,
              connection_quality = excluded.connection_quality,
              latency_ms = excluded.latency_ms,
              last_seen_ms = excluded.last_seen_ms,
              screen_sharing_active = excluded.screen_sharing_active,
              telemetry_json = excluded.telemetry_json`
          )
          .run(
            deviceId,
            claims.sub,
            String(body.deviceName ?? 'Android Device'),
            String(body.manufacturer ?? 'Android'),
            String(body.model ?? 'Model'),
            String(body.oemVendor ?? 'OTHER'),
            String(body.androidVersion ?? '14'),
            Number(body.sdkInt ?? 34),
            String(body.nodeAppVersion ?? '1.0.0'),
            String(body.role ?? 'NODE'),
            body.isOnline ? 1 : 0,
            String(body.connectionQuality ?? 'GOOD'),
            Number(body.latencyMs ?? 18),
            now,
            body.screenSharingActive ? 1 : 0,
            body.activeSessionId ? String(body.activeSessionId) : null,
            String(body.publicKeyFingerprint ?? 'FP'),
            secretHash,
            JSON.stringify(body.telemetry ?? {})
          );

        saveCapabilitiesAndPermissions(db, deviceId, body.capabilities, body.permissions);
        writeAudit(claims.sub, String(body.role ?? 'NODE'), 'DEVICE_REGISTER', deviceId, 'SUCCESS', ip, deviceId);
        return sendJson(res, 200, loadDevice(db, deviceId));
      }

      if (method === 'GET' && pathname === '/api/v1/devices') {
        const rows = db.db
          .prepare('SELECT id FROM devices WHERE owner_user_id = ? ORDER BY last_seen_ms DESC')
          .all(claims.sub) as Array<{ id: string }>;
        return sendJson(res, 200, rows.map((r) => loadDevice(db, r.id)).filter(Boolean));
      }

      const deviceDetailMatch = pathname.match(/^\/api\/v1\/devices\/([^/]+)$/);
      if (deviceDetailMatch) {
        const deviceId = decodeURIComponent(deviceDetailMatch[1]);
        const dev = db.db
          .prepare('SELECT id, owner_user_id FROM devices WHERE id = ?')
          .get(deviceId) as { id: string; owner_user_id: string } | undefined;
        if (!dev || dev.owner_user_id !== claims.sub) {
          return sendJson(res, 404, { error: 'Device not found' });
        }

        if (method === 'GET') {
          return sendJson(res, 200, loadDevice(db, deviceId));
        }
        if (method === 'DELETE') {
          wsGateway.sendToDevice(deviceId, {
            id: crypto.randomUUID(),
            type: 'SESSION_STATE_CHANGED',
            fromDeviceId: 'orbit-server',
            toDeviceId: deviceId,
            timestampMs: Date.now(),
            nonce: crypto.randomUUID(),
            payloadJson: JSON.stringify({ action: 'UNPAIRED' }),
          });
          db.db.prepare('DELETE FROM devices WHERE id = ? AND owner_user_id = ?').run(deviceId, claims.sub);
          writeAudit(claims.sub, 'OWNER', 'DEVICE_UNPAIRED', deviceId, 'SUCCESS', ip, deviceId);
          return sendJson(res, 200, { ok: true });
        }
      }

      const snapshotMatch = pathname.match(/^\/api\/v1\/devices\/([^/]+)\/snapshot$/);
      if (method === 'POST' && snapshotMatch) {
        const deviceId = decodeURIComponent(snapshotMatch[1]);
        const dev = db.db
          .prepare('SELECT id, owner_user_id FROM devices WHERE id = ?')
          .get(deviceId) as { id: string; owner_user_id: string } | undefined;
        if (!dev || dev.owner_user_id !== claims.sub) return sendJson(res, 404, { error: 'Device not found' });

        const body = await readJsonBody(req);
        db.db
          .prepare('UPDATE devices SET telemetry_json = ?, last_seen_ms = ?, is_online = 1 WHERE id = ?')
          .run(JSON.stringify(body.telemetry ?? {}), Date.now(), deviceId);
        saveCapabilitiesAndPermissions(db, deviceId, body.capabilities, body.permissions);
        return sendJson(res, 200, loadDevice(db, deviceId));
      }

      const policyMatch = pathname.match(/^\/api\/v1\/devices\/([^/]+)\/policies$/);
      if (policyMatch) {
        const deviceId = decodeURIComponent(policyMatch[1]);
        const dev = db.db
          .prepare('SELECT id, owner_user_id FROM devices WHERE id = ?')
          .get(deviceId) as { id: string; owner_user_id: string } | undefined;
        if (!dev || dev.owner_user_id !== claims.sub) return sendJson(res, 404, { error: 'Device not found' });

        if (method === 'GET') {
          const row = db.db.prepare('SELECT policy_json FROM device_policies WHERE device_id = ?').get(deviceId) as
            | { policy_json: string }
            | undefined;
          if (!row) {
            return sendJson(res, 200, {
              deviceId,
              isDeviceOwnerActive: false,
              isDeviceAdminActive: false,
              passwordMinLength: 6,
              cameraDisabled: false,
              screenCaptureDisabled: false,
              kioskModeEnabled: false,
              kioskPackageName: '',
              autoUpdatePolicy: 'SYSTEM_DEFAULT',
              disallowedPackages: [],
              wifiLockdownSsid: '',
              updatedAtEpochMs: Date.now(),
            });
          }
          return sendJson(res, 200, JSON.parse(row.policy_json));
        }

        if (method === 'POST') {
          const body = await readJsonBody(req);
          const now = Date.now();
          const policy = { ...body, deviceId, updatedAtEpochMs: now };
          db.db
            .prepare(
              `INSERT INTO device_policies (device_id, policy_json, updated_at_ms) VALUES (?, ?, ?)
               ON CONFLICT(device_id) DO UPDATE SET policy_json = excluded.policy_json, updated_at_ms = excluded.updated_at_ms`
            )
            .run(deviceId, JSON.stringify(policy), now);
          writeAudit(claims.sub, 'MASTER', 'POLICY_UPDATED', deviceId, 'SUCCESS', ip, deviceId);
          return sendJson(res, 200, policy);
        }
      }

      if (method === 'POST' && pathname === '/api/v1/sessions/start') {
        const body = await readJsonBody(req);
        const masterDeviceId = String(body.masterDeviceId ?? '');
        const nodeDeviceId = String(body.nodeDeviceId ?? '');
        const node = db.db
          .prepare('SELECT id, owner_user_id FROM devices WHERE id = ? AND owner_user_id = ?')
          .get(nodeDeviceId, claims.sub);
        if (!node) return sendJson(res, 404, { error: 'Target node device not found' });

        const sessionId = crypto.randomUUID();
        const now = Date.now();
        const expiresAt = now + 4 * 3600_000;
        const type = String(body.type ?? 'REMOTE_CONTROL');
        const resStr = String(body.streamResolution ?? '720p');
        const fps = Number(body.streamFps ?? 24);

        db.db
          .prepare(
            `INSERT INTO device_sessions (id, master_device_id, node_device_id, user_id, type, state, started_at_ms, expires_at_ms, stream_resolution, stream_fps)
             VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?)`
          )
          .run(sessionId, masterDeviceId, nodeDeviceId, claims.sub, type, now, expiresAt, resStr, fps);

        db.db
          .prepare('UPDATE devices SET active_session_id = ?, screen_sharing_active = ? WHERE id = ?')
          .run(sessionId, type === 'SCREEN_SHARE' ? 1 : 0, nodeDeviceId);

        const sessionObj = {
          id: sessionId,
          masterDeviceId,
          nodeDeviceId,
          userId: claims.sub,
          type,
          state: 'ACTIVE',
          startedAtEpochMs: now,
          expiresAtEpochMs: expiresAt,
          endedAtEpochMs: null,
          streamResolution: resStr,
          streamFps: fps,
          audioEnabled: false,
          cameraLens: 'NONE',
        };

        wsGateway.sendToDevice(nodeDeviceId, {
          id: crypto.randomUUID(),
          type: 'SESSION_STATE_CHANGED',
          sessionId,
          fromDeviceId: masterDeviceId,
          toDeviceId: nodeDeviceId,
          timestampMs: now,
          nonce: crypto.randomUUID(),
          payloadJson: JSON.stringify(sessionObj),
        });

        writeAudit(claims.sub, 'MASTER', 'SESSION_STARTED', nodeDeviceId, 'SUCCESS', ip, nodeDeviceId, sessionId);
        pushNotification(claims.sub, nodeDeviceId, 'Remote Session Active', `Session ${type} started.`, 'INFO');
        return sendJson(res, 201, sessionObj);
      }

      const stopSessionMatch = pathname.match(/^\/api\/v1\/sessions\/([^/]+)\/stop$/);
      if (method === 'POST' && stopSessionMatch) {
        const sessionId = decodeURIComponent(stopSessionMatch[1]);
        const sess = db.db
          .prepare('SELECT * FROM device_sessions WHERE id = ? AND user_id = ?')
          .get(sessionId, claims.sub) as Record<string, unknown> | undefined;
        if (!sess) return sendJson(res, 404, { error: 'Session not found' });

        const now = Date.now();
        db.db
          .prepare("UPDATE device_sessions SET state = 'ENDED', ended_at_ms = ? WHERE id = ?")
          .run(now, sessionId);
        db.db
          .prepare('UPDATE devices SET active_session_id = NULL, screen_sharing_active = 0 WHERE id = ?')
          .run(String(sess.node_device_id));

        const updated = {
          id: sessionId,
          masterDeviceId: String(sess.master_device_id),
          nodeDeviceId: String(sess.node_device_id),
          userId: claims.sub,
          type: String(sess.type),
          state: 'ENDED',
          startedAtEpochMs: Number(sess.started_at_ms),
          expiresAtEpochMs: Number(sess.expires_at_ms),
          endedAtEpochMs: now,
          streamResolution: String(sess.stream_resolution),
          streamFps: Number(sess.stream_fps),
          audioEnabled: Boolean(sess.audio_enabled),
          cameraLens: String(sess.camera_lens),
        };

        wsGateway.broadcastToUserDevices(claims.sub, {
          id: crypto.randomUUID(),
          type: 'SESSION_STATE_CHANGED',
          sessionId,
          fromDeviceId: 'orbit-server',
          timestampMs: now,
          nonce: crypto.randomUUID(),
          payloadJson: JSON.stringify(updated),
        });

        writeAudit(claims.sub, 'OWNER', 'SESSION_STOPPED', String(sess.node_device_id), 'SUCCESS', ip, String(sess.node_device_id), sessionId);
        return sendJson(res, 200, updated);
      }

      if (method === 'GET' && pathname === '/api/v1/sessions') {
        const rows = db.db
          .prepare('SELECT * FROM device_sessions WHERE user_id = ? ORDER BY started_at_ms DESC LIMIT 50')
          .all(claims.sub) as Array<Record<string, unknown>>;
        return sendJson(
          res,
          200,
          rows.map((s) => ({
            id: s.id,
            masterDeviceId: s.master_device_id,
            nodeDeviceId: s.node_device_id,
            userId: s.user_id,
            type: s.type,
            state: s.state,
            startedAtEpochMs: s.started_at_ms,
            expiresAtEpochMs: s.expires_at_ms,
            endedAtEpochMs: s.ended_at_ms ?? null,
            streamResolution: s.stream_resolution,
            streamFps: s.stream_fps,
            audioEnabled: Boolean(s.audio_enabled),
            cameraLens: s.camera_lens,
          }))
        );
      }

      if (method === 'POST' && pathname === '/api/v1/files/transfers') {
        const body = await readJsonBody(req);
        const id = crypto.randomUUID();
        const fileName = String(body.fileName ?? 'file.bin');
        const safePath = resolveSafeStoragePath(uploadDir, fileName);
        fs.writeFileSync(safePath, Buffer.alloc(0));
        const now = Date.now();

        db.db
          .prepare(
            `INSERT INTO file_transfers (
              id, user_id, device_id, direction, file_name, mime_type, total_bytes, transferred_bytes,
              chunk_size, expected_sha256, verified_sha256, integrity_verified, status, storage_path, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?, NULL, 0, 'IN_PROGRESS', ?, ?)`
          )
          .run(
            id,
            claims.sub,
            String(body.deviceId ?? ''),
            String(body.direction ?? 'UPLOAD'),
            fileName,
            String(body.mimeType ?? 'application/octet-stream'),
            Number(body.totalBytes ?? 0),
            Number(body.chunkSize ?? 65536),
            String(body.expectedSha256 ?? ''),
            safePath,
            now
          );

        return sendJson(res, 201, loadTransfer(db, id));
      }

      const chunkMatch = pathname.match(/^\/api\/v1\/files\/transfers\/([^/]+)\/chunk$/);
      if (method === 'POST' && chunkMatch) {
        const transferId = decodeURIComponent(chunkMatch[1]);
        const row = db.db
          .prepare('SELECT * FROM file_transfers WHERE id = ? AND user_id = ?')
          .get(transferId, claims.sub) as Record<string, unknown> | undefined;
        if (!row) return sendJson(res, 404, { error: 'Transfer not found' });

        const body = await readJsonBody(req);
        const bytes = Buffer.from(String(body.dataBase64 ?? ''), 'base64');
        const offset = Number(body.offsetBytes ?? 0);
        const fd = fs.openSync(String(row.storage_path), 'r+');
        try {
          fs.writeSync(fd, bytes, 0, bytes.length, offset);
        } finally {
          fs.closeSync(fd);
        }
        const transferred = Math.max(Number(row.transferred_bytes), offset + bytes.length);
        db.db
          .prepare('UPDATE file_transfers SET transferred_bytes = ?, updated_at_ms = ? WHERE id = ?')
          .run(transferred, Date.now(), transferId);

        return sendJson(res, 200, loadTransfer(db, transferId));
      }

      const finalizeMatch = pathname.match(/^\/api\/v1\/files\/transfers\/([^/]+)\/finalize$/);
      if (method === 'POST' && finalizeMatch) {
        const transferId = decodeURIComponent(finalizeMatch[1]);
        const row = db.db
          .prepare('SELECT * FROM file_transfers WHERE id = ? AND user_id = ?')
          .get(transferId, claims.sub) as Record<string, unknown> | undefined;
        if (!row) return sendJson(res, 404, { error: 'Transfer not found' });

        const fileBytes = fs.readFileSync(String(row.storage_path));
        const actualSha = crypto.createHash('sha256').update(fileBytes).digest('hex');
        const expected = String(row.expected_sha256 ?? '');
        const verified = !expected || actualSha === expected;
        const status = verified ? 'COMPLETED' : 'FAILED';

        db.db
          .prepare(
            'UPDATE file_transfers SET verified_sha256 = ?, integrity_verified = ?, status = ?, updated_at_ms = ? WHERE id = ?'
          )
          .run(actualSha, verified ? 1 : 0, status, Date.now(), transferId);

        writeAudit(claims.sub, 'OWNER', 'FILE_TRANSFER_FINALIZED', String(row.file_name), status, ip, String(row.device_id));
        return sendJson(res, 200, loadTransfer(db, transferId));
      }

      if (method === 'GET' && pathname === '/api/v1/files/transfers') {
        const deviceId = reqUrl.searchParams.get('deviceId');
        const rows = deviceId
          ? (db.db
              .prepare('SELECT id FROM file_transfers WHERE user_id = ? AND device_id = ? ORDER BY updated_at_ms DESC')
              .all(claims.sub, deviceId) as Array<{ id: string }>)
          : (db.db
              .prepare('SELECT id FROM file_transfers WHERE user_id = ? ORDER BY updated_at_ms DESC')
              .all(claims.sub) as Array<{ id: string }>);
        return sendJson(res, 200, rows.map((r) => loadTransfer(db, r.id)));
      }

      if (method === 'GET' && pathname === '/api/v1/notifications') {
        const rows = db.db
          .prepare('SELECT * FROM notifications WHERE user_id = ? ORDER BY created_at_ms DESC LIMIT 100')
          .all(claims.sub) as Array<Record<string, unknown>>;
        return sendJson(
          res,
          200,
          rows.map((n) => ({
            id: n.id,
            userId: n.user_id,
            deviceId: n.device_id,
            title: n.title,
            body: n.body,
            severity: n.severity,
            sourceApp: n.source_app,
            isRead: Boolean(n.is_read),
            createdAtEpochMs: n.created_at_ms,
          }))
        );
      }

      if (method === 'POST' && pathname === '/api/v1/notifications') {
        const body = await readJsonBody(req);
        pushNotification(
          claims.sub,
          String(body.deviceId ?? ''),
          String(body.title ?? 'Notification'),
          String(body.body ?? ''),
          (body.severity as 'INFO' | 'WARNING' | 'CRITICAL') ?? 'INFO',
          String(body.sourceApp ?? 'ORBIT')
        );
        return sendJson(res, 201, { ok: true });
      }

      if (method === 'GET' && pathname === '/api/v1/audit-logs') {
        const rows = db.db
          .prepare('SELECT * FROM audit_logs WHERE user_id = ? ORDER BY created_at_ms DESC LIMIT 200')
          .all(claims.sub) as Array<Record<string, unknown>>;
        return sendJson(
          res,
          200,
          rows.map((a) => ({
            id: a.id,
            userId: a.user_id,
            deviceId: a.device_id ?? null,
            sessionId: a.session_id ?? null,
            actorRole: a.actor_role,
            action: a.action,
            target: a.target,
            outcome: a.outcome,
            ipAddress: a.ip_address,
            createdAtEpochMs: a.created_at_ms,
          }))
        );
      }

      if (method === 'GET' && pathname === '/api/v1/settings') {
        const row = db.db.prepare('SELECT * FROM user_settings WHERE user_id = ?').get(claims.sub) as
          | Record<string, unknown>
          | undefined;
        return sendJson(res, 200, {
          userId: claims.sub,
          serverBaseUrl: row?.server_base_url ?? 'https://api.orbitcontrol.local',
          preferredStreamPreset: row?.preferred_stream_preset ?? 'BALANCED_540P',
          autoReconnectEnabled: row ? Boolean(row.auto_reconnect_enabled) : true,
          requireSessionApprovalOnNode: row ? Boolean(row.require_session_approval_on_node) : true,
          auditRetentionDays: Number(row?.audit_retention_days ?? 90),
          pushNotificationsEnabled: row ? Boolean(row.push_notifications_enabled) : true,
        });
      }

      if (method === 'POST' && pathname === '/api/v1/settings') {
        const body = await readJsonBody(req);
        db.db
          .prepare(
            `INSERT INTO user_settings (
              user_id, server_base_url, preferred_stream_preset, auto_reconnect_enabled,
              require_session_approval_on_node, audit_retention_days, push_notifications_enabled
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(user_id) DO UPDATE SET
              server_base_url = excluded.server_base_url,
              preferred_stream_preset = excluded.preferred_stream_preset,
              auto_reconnect_enabled = excluded.auto_reconnect_enabled,
              require_session_approval_on_node = excluded.require_session_approval_on_node,
              audit_retention_days = excluded.audit_retention_days,
              push_notifications_enabled = excluded.push_notifications_enabled`
          )
          .run(
            claims.sub,
            String(body.serverBaseUrl ?? 'https://api.orbitcontrol.local'),
            String(body.preferredStreamPreset ?? 'BALANCED_540P'),
            body.autoReconnectEnabled === false ? 0 : 1,
            body.requireSessionApprovalOnNode === false ? 0 : 1,
            Number(body.auditRetentionDays ?? 90),
            body.pushNotificationsEnabled === false ? 0 : 1
          );
        writeAudit(claims.sub, 'OWNER', 'SETTINGS_UPDATED', 'user_settings', 'SUCCESS', ip);
        return sendJson(res, 200, { ...body, userId: claims.sub });
      }

      return sendJson(res, 404, { error: 'Not Found' });
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Internal server error';
      return sendJson(res, 500, { error: msg });
    }
  });

  server.on('upgrade', (req, socket) => {
    wsGateway.handleUpgrade(req, socket as import('node:net').Socket);
  });

  return { server, db, wsGateway };
}

function saveCapabilitiesAndPermissions(
  db: OrbitDatabase,
  deviceId: string,
  capabilities: unknown,
  permissions: unknown
) {
  const now = Date.now();
  if (Array.isArray(capabilities)) {
    const stmt = db.db.prepare(
      `INSERT INTO device_capabilities (device_id, capability_key, record_json, updated_at_ms)
       VALUES (?, ?, ?, ?)
       ON CONFLICT(device_id, capability_key) DO UPDATE SET record_json = excluded.record_json, updated_at_ms = excluded.updated_at_ms`
    );
    for (const c of capabilities) {
      const obj = c as Record<string, unknown>;
      if (obj.key) stmt.run(deviceId, String(obj.key), JSON.stringify(obj), now);
    }
  }
  if (Array.isArray(permissions)) {
    const stmt = db.db.prepare(
      `INSERT INTO device_permissions (device_id, permission_key, record_json, updated_at_ms)
       VALUES (?, ?, ?, ?)
       ON CONFLICT(device_id, permission_key) DO UPDATE SET record_json = excluded.record_json, updated_at_ms = excluded.updated_at_ms`
    );
    for (const p of permissions) {
      const obj = p as Record<string, unknown>;
      if (obj.key) stmt.run(deviceId, String(obj.key), JSON.stringify(obj), now);
    }
  }
}

function loadDevice(db: OrbitDatabase, deviceId: string) {
  const d = db.db.prepare('SELECT * FROM devices WHERE id = ?').get(deviceId) as Record<string, unknown> | undefined;
  if (!d) return null;
  const caps = db.db
    .prepare('SELECT record_json FROM device_capabilities WHERE device_id = ?')
    .all(deviceId) as Array<{ record_json: string }>;
  const perms = db.db
    .prepare('SELECT record_json FROM device_permissions WHERE device_id = ?')
    .all(deviceId) as Array<{ record_json: string }>;
  return {
    id: d.id,
    ownerUserId: d.owner_user_id,
    deviceName: d.device_name,
    manufacturer: d.manufacturer,
    model: d.model,
    oemVendor: d.oem_vendor,
    androidVersion: d.android_version,
    sdkInt: d.sdk_int,
    nodeAppVersion: d.node_app_version,
    role: d.role,
    isOnline: Boolean(d.is_online),
    connectionQuality: d.connection_quality,
    latencyMs: d.latency_ms,
    lastSeenEpochMs: d.last_seen_ms,
    screenSharingActive: Boolean(d.screen_sharing_active),
    activeSessionId: d.active_session_id ?? null,
    publicKeyFingerprint: d.public_key_fingerprint,
    telemetry: JSON.parse(String(d.telemetry_json || '{}')),
    capabilities: caps.map((c) => JSON.parse(c.record_json)),
    permissions: perms.map((p) => JSON.parse(p.record_json)),
  };
}

function loadTransfer(db: OrbitDatabase, id: string) {
  const t = db.db.prepare('SELECT * FROM file_transfers WHERE id = ?').get(id) as Record<string, unknown> | undefined;
  if (!t) return null;
  return {
    id: t.id,
    deviceId: t.device_id,
    direction: t.direction,
    fileName: t.file_name,
    mimeType: t.mime_type,
    totalBytes: t.total_bytes,
    transferredBytes: t.transferred_bytes,
    chunkSize: t.chunk_size,
    expectedSha256: t.expected_sha256,
    verifiedSha256: t.verified_sha256 ?? null,
    integrityVerified: Boolean(t.integrity_verified),
    status: t.status,
    updatedAtEpochMs: t.updated_at_ms,
  };
}

function sendJson(res: http.ServerResponse, status: number, payload: unknown) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(payload));
}

function readJsonBody(req: http.IncomingMessage): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    let raw = '';
    req.on('data', (chunk: Buffer) => {
      raw += chunk.toString('utf8');
      if (raw.length > 4 * 1024 * 1024) {
        reject(new Error('Payload too large'));
      }
    });
    req.on('end', () => {
      try {
        resolve(raw.trim() ? (JSON.parse(raw) as Record<string, unknown>) : {});
      } catch {
        reject(new Error('Invalid JSON body'));
      }
    });
    req.on('error', reject);
  });
}
