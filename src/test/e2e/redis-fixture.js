import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import net from 'node:net';
import { waitForStable } from '@drownek/plugwright';

export async function fixtureEndpoint() {
  const file = new URL('../../../build/plugwright-e2e-generated/redis-test.json', import.meta.url);
  return JSON.parse(await readFile(file, 'utf8'));
}

// The fixture exposes only its disposable loopback Redis, never production data.
export function redis(endpoint, ...args) {
  return new Promise((resolve, reject) => {
    const { host, port } = endpoint;
    assert.ok(['localhost', '127.0.0.1'].includes(host) && Number.isInteger(port) && port > 0 && port <= 65535,
      'Expected the disposable local Redis fixture');
    const socket = net.createConnection({ host, port });
    let response = Buffer.alloc(0);
    socket.setTimeout(5000, () => socket.destroy(new Error('Redis fixture timeout')));
    socket.on('error', reject);
    socket.once('end', () => reject(new Error('Redis fixture closed before a complete reply')));
    socket.on('connect', () => socket.write(Buffer.concat([
      Buffer.from(`*${args.length}\r\n`), ...args.map(arg => {
        const value = Buffer.from(String(arg));
        return Buffer.concat([Buffer.from(`$${value.length}\r\n`), value, Buffer.from('\r\n')]);
      }),
    ])));
    socket.on('data', chunk => {
      response = Buffer.concat([response, chunk]);
      const end = response.indexOf('\r\n');
      if (end < 0) return;
      const header = response.subarray(0, end).toString();
      let value = header.slice(1);
      if (header[0] === '$') {
        const size = Number(value);
        if (size >= 0 && response.length < end + 2 + size + 2) return;
        value = size < 0 ? null : response.subarray(end + 2, end + 2 + size).toString();
      }
      socket.destroy();
      if (header[0] === '-') reject(new Error(header)); else resolve(value);
    });
  });
}

// RedisEconomy 4.5.12 Currency.getAccountRedis reads this score for the server-assigned
// login UUID. A missing account must never satisfy the initial zero-balance check.
export function matchesMinor(score, expectedMinor) {
  if (typeof score !== 'string' || !score.trim() || !Number.isSafeInteger(expectedMinor)) return false;
  return Math.abs(Number(score) * 100 - expectedMinor) < 1e-6;
}

export async function balance(player, expectedMinor, signal) {
  const endpoint = await fixtureEndpoint();
  const uuid = player.bot._client.uuid;
  assert.match(uuid, /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i);
  let score;
  await waitForStable(async () => {
    score = await redis(endpoint, 'ZSCORE', 'e2e-rediseco:balances_vault', uuid.toLowerCase());
    return matchesMinor(score, expectedMinor);
  }, { signal, timeout: 5000, interval: 100, duration: 250,
    message: `RedisEconomy balance did not settle at ${expectedMinor} minor units` })
    .catch(error => {
      if (score !== undefined) error.message += ` (last score: ${score ?? 'missing account'})`;
      throw error;
    });
}
