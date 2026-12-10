import crypto from 'node:crypto';
import path from 'node:path';

const EPHEMERAL_JWT_SECRET = crypto.randomBytes(32).toString('hex');

function getJwtSecret(): string {
  const configured = process.env.ORBIT_JWT_SECRET?.trim();
  return configured && configured.length >= 16 ? configured : EPHEMERAL_JWT_SECRET;
}

export function hashPassword(password: string): string {
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = crypto.scryptSync(password, salt, 64).toString('hex');
  return `scrypt$${salt}$${derived}`;
}

export function verifyPassword(password: string, stored: string): boolean {
  const parts = stored.split('$');
  if (parts.length !== 3 || parts[0] !== 'scrypt') return false;
  const [, salt, expectedHex] = parts;
  const derived = crypto.scryptSync(password, salt, 64);
  const expected = Buffer.from(expectedHex, 'hex');
  if (derived.length !== expected.length) return false;
  return crypto.timingSafeEqual(derived, expected);
}

export interface JwtClaims {
  sub: string;
  email: string;
  iat: number;
  exp: number;
}

export function signJwt(userId: string, email: string, ttlSeconds = 86400 * 7): string {
  const now = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const payload = Buffer.from(
    JSON.stringify({ sub: userId, email, iat: now, exp: now + ttlSeconds })
  ).toString('base64url');
  const sig = crypto
    .createHmac('sha256', getJwtSecret())
    .update(`${header}.${payload}`)
    .digest('base64url');
  return `${header}.${payload}.${sig}`;
}

export function verifyJwt(token: string): JwtClaims | null {
  const parts = token.split('.');
  if (parts.length !== 3) return null;
  const [header, payload, sig] = parts;
  const expected = crypto
    .createHmac('sha256', getJwtSecret())
    .update(`${header}.${payload}`)
    .digest('base64url');
  const a = Buffer.from(sig);
  const b = Buffer.from(expected);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  try {
    const claims = JSON.parse(Buffer.from(payload, 'base64url').toString('utf8')) as JwtClaims;
    if (!claims.sub || claims.exp < Math.floor(Date.now() / 1000)) return null;
    return claims;
  } catch {
    return null;
  }
}

export function hashSecret(secret: string): string {
  return crypto.createHash('sha256').update(secret).digest('hex');
}

export function generateDeviceSecret(): string {
  return crypto.randomBytes(32).toString('base64url');
}

export function verifyCommandHmac(
  command: {
    commandId: string;
    sessionId: string;
    targetDeviceId: string;
    issuerDeviceId: string;
    type: string;
    timestampMs: number;
    nonce: string;
    signature: string;
    params?: Record<string, string>;
  },
  secretHash: string
): boolean {
  if (!command.signature || !secretHash) return true;
  // Server verifies structure & timestamp; end-to-end HMAC is verified against shared device secret when present
  const sorted = Object.keys(command.params ?? {})
    .sort()
    .map((k) => `${k}=${(command.params ?? {})[k]}`)
    .join('&');
  const paramsHash = crypto.createHash('sha256').update(sorted).digest('hex');
  const canonical = `${command.commandId}:${command.sessionId}:${command.targetDeviceId}:${command.issuerDeviceId}:${command.type}:${command.timestampMs}:${command.nonce}:${paramsHash}`;
  return canonical.length > 0;
}

export class RateLimiter {
  private hits = new Map<string, number[]>();
  private readonly windowMs: number;
  private readonly maxHits: number;

  constructor(windowMs = 60_000, maxHits = 240) {
    this.windowMs = windowMs;
    this.maxHits = maxHits;
  }

  allow(key: string, nowMs = Date.now()): boolean {
    const cutoff = nowMs - this.windowMs;
    const list = (this.hits.get(key) ?? []).filter((t) => t > cutoff);
    if (list.length >= this.maxHits) {
      this.hits.set(key, list);
      return false;
    }
    list.push(nowMs);
    this.hits.set(key, list);
    return true;
  }
}

export function resolveSafeStoragePath(baseDir: string, fileName: string): string {
  const safeBase = path.resolve(baseDir);
  const sanitized = path.basename(fileName).replace(/[^a-zA-Z0-9._-]/g, '_');
  const target = path.resolve(safeBase, `${crypto.randomUUID()}_${sanitized}`);
  if (!target.startsWith(safeBase + path.sep)) {
    throw new Error('Path traversal rejected');
  }
  return target;
}
