import crypto from 'node:crypto';
import type http from 'node:http';
import type net from 'node:net';
import type { OrbitDatabase } from './db.ts';
import { verifyJwt } from './security.ts';

interface ConnectedPeer {
  deviceId: string;
  userId: string;
  socket: net.Socket;
}

export class OrbitWebSocketGateway {
  private peers = new Map<string, ConnectedPeer>();
  private readonly db: OrbitDatabase;

  constructor(db: OrbitDatabase) {
    this.db = db;
  }

  getConnectedDeviceIds(): string[] {
    return Array.from(this.peers.keys());
  }

  sendToDevice(deviceId: string, envelope: unknown): boolean {
    const peer = this.peers.get(deviceId);
    if (!peer || peer.socket.destroyed) return false;
    const payload = Buffer.from(JSON.stringify(envelope), 'utf8');
    peer.socket.write(encodeWebSocketTextFrame(payload));
    return true;
  }

  broadcastToUserDevices(userId: string, envelope: unknown, excludeDeviceId?: string): void {
    for (const peer of this.peers.values()) {
      if (peer.userId === userId && peer.deviceId !== excludeDeviceId) {
        this.sendToDevice(peer.deviceId, envelope);
      }
    }
  }

  handleUpgrade(req: http.IncomingMessage, socket: net.Socket): void {
    const reqUrl = new URL(req.url ?? '/ws', 'http://localhost');
    const deviceId = reqUrl.searchParams.get('deviceId') || (req.headers['x-orbit-device-id'] as string | undefined) || '';
    const authHeader = (req.headers['authorization'] as string | undefined) ?? '';
    const bearer = authHeader.startsWith('Bearer ') ? authHeader.slice(7).trim() : (reqUrl.searchParams.get('token') ?? '');
    const claims = verifyJwt(bearer);

    if (!claims || !deviceId) {
      socket.write('HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n');
      socket.destroy();
      return;
    }

    const deviceRow = this.db.db
      .prepare('SELECT id, owner_user_id FROM devices WHERE id = ? AND owner_user_id = ?')
      .get(deviceId, claims.sub) as { id: string; owner_user_id: string } | undefined;

    if (!deviceRow) {
      socket.write('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n');
      socket.destroy();
      return;
    }

    const key = req.headers['sec-websocket-key'];
    if (typeof key !== 'string' || !key) {
      socket.write('HTTP/1.1 400 Bad Request\r\n\r\n');
      socket.destroy();
      return;
    }

    const accept = crypto
      .createHash('sha1')
      .update(key + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11')
      .digest('base64');

    socket.write(
      [
        'HTTP/1.1 101 Switching Protocols',
        'Upgrade: websocket',
        'Connection: Upgrade',
        `Sec-WebSocket-Accept: ${accept}`,
        '\r\n',
      ].join('\r\n')
    );

    const existing = this.peers.get(deviceId);
    if (existing && existing.socket !== socket) {
      existing.socket.destroy();
    }

    this.peers.set(deviceId, { deviceId, userId: claims.sub, socket });
    this.db.db
      .prepare("UPDATE devices SET is_online = 1, connection_quality = 'GOOD', last_seen_ms = ? WHERE id = ?")
      .run(Date.now(), deviceId);

    let buffer = Buffer.alloc(0);
    socket.on('data', (chunk: Buffer) => {
      buffer = Buffer.concat([buffer, chunk]);
      while (true) {
        const parsed = decodeWebSocketFrame(buffer);
        if (!parsed) break;
        buffer = buffer.subarray(parsed.bytesConsumed);
        if (parsed.opcode === 0x8) {
          socket.end();
          return;
        }
        if (parsed.opcode === 0x9) {
          socket.write(encodeWebSocketControlFrame(0xA, parsed.payload));
          continue;
        }
        if (parsed.opcode === 0x1 || parsed.opcode === 0x2) {
          this.onMessage(deviceId, claims.sub, parsed.payload.toString('utf8'));
        }
      }
    });

    const cleanup = () => {
      const current = this.peers.get(deviceId);
      if (current && current.socket === socket) {
        this.peers.delete(deviceId);
        this.db.db
          .prepare("UPDATE devices SET is_online = 0, connection_quality = 'OFFLINE', last_seen_ms = ? WHERE id = ?")
          .run(Date.now(), deviceId);
      }
    };
    socket.on('close', cleanup);
    socket.on('error', cleanup);
  }

  private onMessage(senderDeviceId: string, userId: string, rawText: string): void {
    let envelope: Record<string, unknown>;
    try {
      envelope = JSON.parse(rawText) as Record<string, unknown>;
    } catch {
      return;
    }

    const type = String(envelope.type ?? '');
    const nonce = String(envelope.nonce ?? '');
    const ts = Number(envelope.timestampMs ?? Date.now());

    if (type === 'HEARTBEAT_PING') {
      this.db.db.prepare('UPDATE devices SET last_seen_ms = ? WHERE id = ?').run(Date.now(), senderDeviceId);
      this.sendToDevice(senderDeviceId, {
        id: crypto.randomUUID(),
        type: 'HEARTBEAT_PONG',
        fromDeviceId: 'orbit-server',
        toDeviceId: senderDeviceId,
        timestampMs: Date.now(),
        nonce: crypto.randomUUID(),
        payloadJson: String(envelope.payloadJson ?? '{}'),
      });
      return;
    }

    if (nonce && !this.db.recordNonceIfFresh(nonce, senderDeviceId, ts)) {
      return;
    }

    const toDeviceId = typeof envelope.toDeviceId === 'string' ? envelope.toDeviceId : null;
    if (toDeviceId) {
      const target = this.db.db
        .prepare('SELECT id, owner_user_id FROM devices WHERE id = ?')
        .get(toDeviceId) as { id: string; owner_user_id: string } | undefined;
      if (!target || target.owner_user_id !== userId) return;

      if (type === 'COMMAND' && typeof envelope.sessionId === 'string') {
        const sess = this.db.db
          .prepare("SELECT id, state, expires_at_ms FROM device_sessions WHERE id = ? AND user_id = ?")
          .get(envelope.sessionId, userId) as { id: string; state: string; expires_at_ms: number } | undefined;
        if (!sess || sess.state !== 'ACTIVE' || sess.expires_at_ms < Date.now()) {
          return;
        }
      }

      this.sendToDevice(toDeviceId, { ...envelope, fromDeviceId: senderDeviceId });
    } else {
      this.broadcastToUserDevices(userId, { ...envelope, fromDeviceId: senderDeviceId }, senderDeviceId);
    }
  }
}

function encodeWebSocketTextFrame(payload: Buffer): Buffer {
  const len = payload.length;
  if (len < 126) {
    return Buffer.concat([Buffer.from([0x81, len]), payload]);
  }
  if (len < 65536) {
    const hdr = Buffer.alloc(4);
    hdr[0] = 0x81;
    hdr[1] = 126;
    hdr.writeUInt16BE(len, 2);
    return Buffer.concat([hdr, payload]);
  }
  const hdr = Buffer.alloc(10);
  hdr[0] = 0x81;
  hdr[1] = 127;
  hdr.writeBigUInt64BE(BigInt(len), 2);
  return Buffer.concat([hdr, payload]);
}

function encodeWebSocketControlFrame(opcode: number, payload: Buffer): Buffer {
  const clipped = payload.subarray(0, 125);
  return Buffer.concat([Buffer.from([0x80 | (opcode & 0x0f), clipped.length]), clipped]);
}

function decodeWebSocketFrame(
  buf: Buffer
): { opcode: number; payload: Buffer; bytesConsumed: number } | null {
  if (buf.length < 2) return null;
  const first = buf[0];
  const second = buf[1];
  const opcode = first & 0x0f;
  const masked = (second & 0x80) !== 0;
  let len = second & 0x7f;
  let offset = 2;

  if (len === 126) {
    if (buf.length < 4) return null;
    len = buf.readUInt16BE(2);
    offset = 4;
  } else if (len === 127) {
    if (buf.length < 10) return null;
    len = Number(buf.readBigUInt64BE(2));
    offset = 10;
  }

  const maskBytes = masked ? 4 : 0;
  if (buf.length < offset + maskBytes + len) return null;

  let payload = buf.subarray(offset + maskBytes, offset + maskBytes + len);
  if (masked) {
    const mask = buf.subarray(offset, offset + 4);
    const unmasked = Buffer.alloc(len);
    for (let i = 0; i < len; i++) {
      unmasked[i] = payload[i] ^ mask[i % 4];
    }
    payload = unmasked;
  }

  return { opcode, payload, bytesConsumed: offset + maskBytes + len };
}
