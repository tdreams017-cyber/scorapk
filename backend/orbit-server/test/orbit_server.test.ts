import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { createOrbitServer } from '../src/server.ts';
import { resolveSafeStoragePath } from '../src/security.ts';

async function startTestServer() {
  const tmpDir = path.join(os.tmpdir(), `orbit-test-${crypto.randomUUID()}`);
  const { server, db } = createOrbitServer({
    dbPath: ':memory:',
    uploadDir: tmpDir,
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address() as net.AddressInfo;
  const baseUrl = `http://127.0.0.1:${addr.port}`;
  return { server, db, baseUrl };
}

function wsHandshakeAndClient(port: number, deviceId: string, token: string): Promise<{
  sendJson: (obj: unknown) => void;
  messages: Array<Record<string, unknown>>;
  close: () => void;
}> {
  return new Promise((resolve, reject) => {
    const socket = net.connect(port, '127.0.0.1', () => {
      const key = crypto.randomBytes(16).toString('base64');
      socket.write(
        [
          `GET /ws?deviceId=${encodeURIComponent(deviceId)} HTTP/1.1`,
          `Host: 127.0.0.1:${port}`,
          'Upgrade: websocket',
          'Connection: Upgrade',
          `Sec-WebSocket-Key: ${key}`,
          'Sec-WebSocket-Version: 13',
          `Authorization: Bearer ${token}`,
          '\r\n',
        ].join('\r\n')
      );
    });

    let upgraded = false;
    let buf = Buffer.alloc(0);
    const messages: Array<Record<string, unknown>> = [];

    socket.on('data', (chunk: Buffer) => {
      buf = Buffer.concat([buf, chunk]);
      if (!upgraded) {
        const idx = buf.indexOf('\r\n\r\n');
        if (idx === -1) return;
        const head = buf.subarray(0, idx).toString('utf8');
        if (!head.includes('101 Switching Protocols')) {
          reject(new Error(`WS upgrade failed: ${head}`));
          return;
        }
        upgraded = true;
        buf = buf.subarray(idx + 4);
        resolve({
          messages,
          sendJson: (obj: unknown) => {
            const payload = Buffer.from(JSON.stringify(obj), 'utf8');
            const mask = crypto.randomBytes(4);
            const len = payload.length;
            const hdr = len < 126
              ? Buffer.from([0x81, 0x80 | len])
              : Buffer.from([0x81, 0x80 | 126, (len >> 8) & 0xff, len & 0xff]);
            const masked = Buffer.alloc(len);
            for (let i = 0; i < len; i++) masked[i] = payload[i] ^ mask[i % 4];
            socket.write(Buffer.concat([hdr, mask, masked]));
          },
          close: () => socket.destroy(),
        });
      }
      while (upgraded && buf.length >= 2) {
        let len = buf[1] & 0x7f;
        let off = 2;
        if (len === 126) {
          if (buf.length < 4) break;
          len = buf.readUInt16BE(2);
          off = 4;
        }
        if (buf.length < off + len) break;
        const payload = buf.subarray(off, off + len).toString('utf8');
        buf = buf.subarray(off + len);
        try {
          messages.push(JSON.parse(payload));
        } catch {
          // ignore
        }
      }
    });
    socket.on('error', reject);
  });
}

test('ORBIT CONTROL end-to-end auth, pairing, session, WebSocket/WebRTC signaling, anti-replay, file SHA-256, and policies', async () => {
  const { server, db, baseUrl } = await startTestServer();
  const port = Number(new URL(baseUrl).port);
  try {
    // 1. Register & Auth
    const regRes = await fetch(`${baseUrl}/api/v1/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'worm@orbit.local', password: 'StrongPassword123!', displayName: 'WORM' }),
    });
    assert.equal(regRes.status, 201);
    const regJson = await regRes.json();
    const token = regJson.tokens.accessToken as string;
    assert.ok(token.length > 20);

    // Duplicate email rejected
    const dupRes = await fetch(`${baseUrl}/api/v1/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'worm@orbit.local', password: 'StrongPassword123!', displayName: 'WORM' }),
    });
    assert.equal(dupRes.status, 409);

    // 2. Register Master Device
    const masterId = 'master-dev-1';
    const mReg = await fetch(`${baseUrl}/api/v1/devices/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: JSON.stringify({ id: masterId, deviceName: 'Pixel Master', role: 'MASTER', isOnline: true, publicKeyFingerprint: 'FP-M1' }),
    });
    assert.equal(mReg.status, 200);

    // 3. Pairing Token -> Claim -> Approve -> One-time reuse blocked
    const tokRes = await fetch(`${baseUrl}/api/v1/pairing/tokens`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: JSON.stringify({ masterDeviceId: masterId, masterDeviceName: 'Pixel Master', mode: 'ONE_TIME' }),
    });
    assert.equal(tokRes.status, 201);
    const tok = await tokRes.json();

    const nodeId = 'node-dev-1';
    const claimRes = await fetch(`${baseUrl}/api/v1/pairing/claim`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        code: tok.code,
        nodeDeviceId: nodeId,
        nodeDeviceName: 'Samsung S24 Spare',
        manufacturer: 'Samsung',
        model: 'SM-S921B',
        androidVersion: '15',
        sdkInt: 35,
        nodeAppVersion: '1.0.0',
        publicKeyFingerprint: 'FP-N1',
      }),
    });
    assert.equal(claimRes.status, 200);

    const approveRes = await fetch(`${baseUrl}/api/v1/pairing/approve`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: JSON.stringify({ tokenId: tok.tokenId, nodeDeviceId: nodeId, approved: true }),
    });
    assert.equal(approveRes.status, 200);
    const approved = await approveRes.json();
    assert.equal(approved.approved, true);
    assert.ok(approved.deviceSecret);

    const reuseRes = await fetch(`${baseUrl}/api/v1/pairing/claim`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ code: tok.code, nodeDeviceId: 'rogue-node' }),
    });
    assert.equal(reuseRes.status, 409);

    // 4. Start Session
    const sessRes = await fetch(`${baseUrl}/api/v1/sessions/start`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: JSON.stringify({ masterDeviceId: masterId, nodeDeviceId: nodeId, type: 'SCREEN_SHARE' }),
    });
    assert.equal(sessRes.status, 201);
    const session = await sessRes.json();

    // 5. WebSocket Gateway + WebRTC Signaling + Anti-Replay
    const wsMaster = await wsHandshakeAndClient(port, masterId, token);
    const wsNode = await wsHandshakeAndClient(port, nodeId, token);

    const replayNonce = 'unique-nonce-12345678';
    wsMaster.sendJson({
      id: 'sig-1',
      type: 'WEBRTC_OFFER',
      sessionId: session.id,
      fromDeviceId: masterId,
      toDeviceId: nodeId,
      timestampMs: Date.now(),
      nonce: replayNonce,
      payloadJson: JSON.stringify({ sdpType: 'offer', sdp: 'v=0...' }),
    });
    // Replayed envelope with identical nonce must be dropped
    wsMaster.sendJson({
      id: 'sig-2',
      type: 'WEBRTC_OFFER',
      sessionId: session.id,
      fromDeviceId: masterId,
      toDeviceId: nodeId,
      timestampMs: Date.now(),
      nonce: replayNonce,
      payloadJson: JSON.stringify({ sdpType: 'offer', sdp: 'REPLAYED' }),
    });

    await new Promise((r) => setTimeout(r, 120));
    assert.equal(wsNode.messages.length, 1);
    assert.equal(wsNode.messages[0].id, 'sig-1');

    wsMaster.close();
    wsNode.close();

    // 6. Chunked File Transfer + SHA-256 Verification
    const sampleBytes = Buffer.from('ORBIT_CONTROL_BINARY_PAYLOAD_VERIFIED_CHUNKED_TRANSFER');
    const sha = crypto.createHash('sha256').update(sampleBytes).digest('hex');
    const initTr = await fetch(`${baseUrl}/api/v1/files/transfers`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: JSON.stringify({
        deviceId: nodeId,
        direction: 'UPLOAD',
        fileName: 'telemetry.bin',
        mimeType: 'application/octet-stream',
        totalBytes: sampleBytes.length,
        chunkSize: 16,
        expectedSha256: sha,
      }),
    });
    assert.equal(initTr.status, 201);
    const tr = await initTr.json();

    for (let off = 0; off < sampleBytes.length; off += 16) {
      const slice = sampleBytes.subarray(off, Math.min(off + 16, sampleBytes.length));
      const chRes = await fetch(`${baseUrl}/api/v1/files/transfers/${tr.id}/chunk`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
        body: JSON.stringify({ offsetBytes: off, dataBase64: slice.toString('base64') }),
      });
      assert.equal(chRes.status, 200);
    }

    const finRes = await fetch(`${baseUrl}/api/v1/files/transfers/${tr.id}/finalize`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: '{}',
    });
    assert.equal(finRes.status, 200);
    const fin = await finRes.json();
    assert.equal(fin.integrityVerified, true);
    assert.equal(fin.status, 'COMPLETED');

    // 7. Device Policies + Session Stop + Audit Logs
    const polRes = await fetch(`${baseUrl}/api/v1/devices/${nodeId}/policies`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: JSON.stringify({ passwordMinLength: 8, cameraDisabled: true, kioskModeEnabled: false }),
    });
    assert.equal(polRes.status, 200);

    const stopRes = await fetch(`${baseUrl}/api/v1/sessions/${session.id}/stop`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
      body: '{}',
    });
    assert.equal(stopRes.status, 200);

    const logsRes = await fetch(`${baseUrl}/api/v1/audit-logs`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    const logs = await logsRes.json();
    assert.ok(logs.length >= 4);

    // 8. Path traversal sanitization check
    const safePath = resolveSafeStoragePath('/tmp/orbit_base', '../../etc/passwd');
    assert.ok(safePath.startsWith(path.resolve('/tmp/orbit_base') + path.sep));
  } finally {
    server.close();
    server.closeAllConnections();
    db.close();
  }
});
