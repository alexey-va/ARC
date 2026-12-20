import assert from 'node:assert/strict';
import test from 'node:test';
import { matchesMinor, redis } from './redis-fixture.js';

test('RedisEconomy requires an existing account and an exact minor-unit balance', () => {
  for (const score of [null, undefined, '', '  ', 'NaN', 'Infinity', '0.001', '0.01']) {
    assert.equal(matchesMinor(score, 0), false);
  }
  assert.ok(matchesMinor('0', 0));
  assert.ok(matchesMinor('249.91999999999999', 24992));
  assert.ok(matchesMinor('499.54', 49954));
  assert.equal(matchesMinor('499.541', 49954), false);
  assert.equal(matchesMinor('499.53', 49954), false);
});

test('Redis commands reject targets outside the disposable fixture', async () => {
  for (const endpoint of [{ host: 'external.invalid', port: 6379 }, { host: 'localhost', port: 0 }]) {
    await assert.rejects(redis(endpoint, 'PING'), /disposable local Redis/);
  }
});
