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

// Reserve an unrelated name in the isolated Redis so a payout cannot silently
// create or overwrite a second name for the seller. No currency balance is seeded.
export async function seedDeskAccountNames(player) {
  const unrelated = '00000000-0000-4000-8000-000000000123';
  const endpoint = await fixtureEndpoint();
  assert.equal(await redis(endpoint, 'HSETNX', 'e2e-rediseco:nameuuid', 'vault', unrelated), '1',
    'The disposable name must be unused before this sale');
  const expected = { player: player.bot._client.uuid, vault: unrelated };
  assert.notEqual(expected.player, expected.vault);
  assert.deepEqual(await deskAccountNames(player), expected, 'Missing seller or unrelated name before payment');
  return expected;
}

export async function deskAccountNames(player) {
  const endpoint = await fixtureEndpoint();
  const lookup = name => redis(endpoint, 'HGET', 'e2e-rediseco:nameuuid', name);
  return { player: await lookup(player.username), vault: await lookup('vault') };
}

// The RESP client accepts a single bulk reply. Encode only the array of
// field / JSON string pairs in Lua, preserving the original numeric evidence.
async function hashRecords(endpoint, key) {
  const raw = await redis(endpoint, 'EVAL_RO', "return cjson.encode(redis.call('HGETALL', KEYS[1]))", 1, key);
  const fields = Object.values(JSON.parse(raw)); // Redis Lua encodes the empty table as {}.
  assert.equal(fields.length % 2, 0, 'Incomplete Redis hash entry');
  const records = [];
  for (let i = 0; i < fields.length; i += 2) {
    records.push({ ...JSON.parse(fields[i + 1]), redisKey: fields[i] });
  }
  return records;
}

export async function readDeskLedger(player) {
  const endpoint = await fixtureEndpoint();
  const uuid = player.bot._client.uuid.toLowerCase();
  const [records, orders, score] = await Promise.all([
    hashRecords(endpoint, 'arc.contract-submissions.v1'), hashRecords(endpoint, 'arc.contracts.v1'),
    redis(endpoint, 'ZSCORE', 'e2e-rediseco:balances_vault', uuid),
  ]);
  const journals = records.filter(record => record.contractId === 'e2e_stone')
    .sort((a, b) => a.expectedContractRevision - b.expectedContractRevision)
    .map(({ itemPayloads, definitionSnapshot, ...settlement }) => settlement);
  const states = orders.filter(({ state }) => state.contractId === 'e2e_stone')
    .map(({ state, stateId, redisKey }) => ({ ...state, stateId, redisKey }));
  return { uuid, journals, states, score };
}

export function assertDeskLedger({ uuid, journals, states, score }, payouts) {
  assert.equal(journals.length, payouts.length, 'Expected one journal entry per sale');
  assert.equal(states.length, 1, 'Expected one persisted stone order');
  const [state] = states;
  assert.equal(state.stateId, `e2e_stone:${state.windowStartsAt}`);
  assert.equal(state.redisKey, state.stateId, 'The order was saved under the wrong Redis key');
  assert.equal(state.status, 'OPEN', 'Selling four of a thousand stones closed the order');
  assert.equal(state.revision, payouts.length);
  const ids = journals.map(row => row.submissionId);
  assert.equal(new Set(ids).size, payouts.length, 'Two batches share a submission ID');
  assert.deepEqual(Object.keys(state.recentReceipts).sort(), ids.sort(), 'Order receipts differ from the journal');
  let total = 0;
  for (const [index, payout] of payouts.entries()) {
    const row = journals[index];
    const receipt = state.recentReceipts[row.submissionId];
    assert.equal(row.redisKey, row.submissionId, 'The journal was saved under the wrong Redis key');
    assert.equal(row.status, 'CONTRACT_COMMITTED');
    assert.equal(row.expectedContractRevision, index);
    assert.equal(row.contractWindowStartsAt, state.windowStartsAt);
    assert.equal(row.paymentFailureCode, undefined);
    assert.equal(row.reviewReason, undefined);
    assert.equal(row.playerId, uuid);
    assert.equal(row.acceptedQuantity, 2);
    assert.equal(row.payoutMinor, payout);
    assert.equal(row.providerBalanceBeforeMinor, total);
    total += payout;
    assert.equal(row.providerBalanceAfterMinor, total);
    assert.equal(receipt.submissionId, row.submissionId);
    assert.equal(receipt.playerId, uuid);
    assert.equal(receipt.quantity, 2);
    assert.equal(receipt.payoutMinor, payout);
  }
  assert.equal(state.acceptedQuantity, 2 * payouts.length);
  assert.deepEqual(state.perPlayerQuantity, { [uuid]: state.acceptedQuantity });
  assert.equal(state.spentMinor, total);
  assert.ok(matchesMinor(score, total), 'Provider balance disagrees with settled payouts');
}
