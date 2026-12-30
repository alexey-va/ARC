import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createWriteStream } from 'node:fs';
import { readFile, mkdir } from 'node:fs/promises';
import path from 'node:path';
import { once } from 'node:events';
import { test, expect, waitUntil, ServerWrapper } from '@drownek/plugwright';
import { balance } from './redis-fixture.js';
import {
  clickContractDesk,
  CONTRACT_DESK_SELL_SLOT,
  emptyContractTray,
  offerStoneBatch,
  playerInventoryItems,
} from './contract-desk.js';

const enabled = process.env.ARC_CONTRACT_CRASH_FIXTURE === '1';
const phases = [
  ['removal_started', false, false, 'interrupted_item_removal'],
  ['removal_saved', false, false, 'interrupted_item_removal'],
  ['escrow_saved', false, false, 'interrupted_escrow'],
  ['payment_failure_saved', false, false, 'interrupted_payment_failed'],
  ['payment_succeeded', true, false, 'interrupted_payment'],
  ['paid_saved', true, true, 'none'],
  ['contract_saved', true, true, 'none'],
];
const countStone = player => playerInventoryItems(player)
  .filter(item => item.name === 'stone').reduce((total, item) => total + item.count, 0);

// Each pre-commit crash remains a durable quota reservation, so the exact
// marginal quote steps down by 30 minor units per two-item attempt. paid_saved
// is committed during recovery before the last phase is quoted.
const expectedPayoutsMinor = [24992, 24962, 24932, 24902, 24872, 24842, 24812];

async function properties(name) {
  const file = path.join(process.env.SERVER_DIR, 'plugins', 'ARCContractCrashFixture', `${name}.properties`);
  const text = await readFile(file, 'utf8');
  return Object.fromEntries(text.split(/\r?\n/).filter(line => line && !line.startsWith('#'))
    .map(line => { const split = line.indexOf('='); return [line.slice(0, split), line.slice(split + 1)]; }));
}

async function snapshot(player, name, signal) {
  await makeOpFresh(player);
  const since = player.messageBuffer.length;
  player.chat(`/contractcrashfixture snapshot ${name}`);
  await expect(player).toHaveReceivedMessage(`CONTRACT_CRASH_SNAPSHOT:${name}`, { since });
  const result = await properties(name);
  await player.deOp();
  return result;
}

async function snapshotStagedInventory(player, name, signal) {
  const deadline = Date.now() + 5000;
  let last;
  do {
    last = await snapshot(player, name, signal);
    if (Number(last.items) === 2 && Number(last.deskItems) === 2 && Number(last.cursorItems) === 0) return last;
    if (Date.now() >= deadline) break;
    await new Promise(resolve => setTimeout(resolve, 100));
  } while (Date.now() < deadline);
  throw new Error(`Paper inventory did not settle before the crash boundary; last authoritative snapshot=${JSON.stringify(last)}`);
}

async function makeOpFresh(player) {
  const since = player.messageBuffer.length;
  await player.makeOp();
  await expect(player).toHaveReceivedMessage(`Made ${player.username} a server operator`, { since });
}

async function startReplacement(player, generation, signal) {
  const serverDir = process.env.SERVER_DIR;
  assert.ok(path.isAbsolute(serverDir), 'Only the task-owned absolute Paper directory is supported');
  await mkdir(path.join(serverDir, 'crash-probe-logs'), { recursive: true });
  const log = createWriteStream(path.join(serverDir, 'crash-probe-logs', `generation-${generation}.log`));
  const args = (process.env.JVM_ARGS || '').split(' ').filter(Boolean);
  const child = spawn(process.env.JAVA_PATH || 'java', [...args, '-jar', process.env.SERVER_JAR, '--nogui'], {
    cwd: serverDir, env: process.env, stdio: ['pipe', 'pipe', 'pipe'],
  });
  let ready = false;
  let fixtureReady = false;
  let output = '';
  for (const stream of [child.stdout, child.stderr]) {
    stream.on('data', chunk => {
      log.write(chunk);
      output = (output + chunk.toString()).slice(-16384);
      ready ||= output.includes('Done (');
      fixtureReady ||= output.includes('CONTRACT_CRASH_FIXTURE_READY');
    });
  }
  child.on('close', () => log.end());
  child.on('error', error => { output += `\n${error.message}`; });
  child.stdin.on('error', error => { output += `\n${error.message}`; });
  try {
    await waitUntil(() => {
      if (child.exitCode !== null || child.signalCode !== null) {
        throw new Error(`Replacement Paper exited ${child.exitCode ?? child.signalCode}: ${output}`);
      }
      return ready && fixtureReady;
    }, { signal, timeout: 120000, message: `Replacement Paper ${generation} did not become ready` });
    player.setServerWrapper(new ServerWrapper(command => child.stdin.write(`${command}\n`)));
    await player.rejoin();
    return child;
  } catch (error) {
    child.kill('SIGKILL');
    throw error;
  }
}

async function stopReplacement(child) {
  if (!child || child.exitCode !== null || child.signalCode !== null) return;
  const closed = once(child, 'close');
  if (!child.stdin.destroyed) child.stdin.write('stop\n');
  else child.kill('SIGKILL');
  const timer = setTimeout(() => child.kill('SIGKILL'), 30000);
  try { await closed; } finally { clearTimeout(timer); }
}

function waitForCrashDisconnect(bot, signal, submit) {
  return new Promise((resolve, reject) => {
    const cleanup = () => {
      clearTimeout(timer);
      bot.off('end', ended);
      bot.off('error', failed);
      signal?.removeEventListener('abort', aborted);
    };
    const finish = error => {
      cleanup();
      if (error) reject(error);
      else resolve();
    };
    const ended = () => finish();
    // Runtime.halt may reset the socket before emitting `end`. Unlike
    // events.once(), tolerate that reset only while awaiting this deliberate
    // crash; the caller still verifies the persisted phase and terminated PID.
    const failed = error => { if (error.code !== 'ECONNRESET') finish(error); };
    const aborted = () => finish(new Error('Crash disconnect wait aborted'));
    const timer = setTimeout(() => finish(new Error('Deliberate crash did not disconnect the client')), 15000);
    bot.once('end', ended);
    bot.on('error', failed);
    signal?.addEventListener('abort', aborted, { once: true });
    if (signal?.aborted) aborted();
    else {
      try { submit(); } catch (error) { finish(error); }
    }
  });
}

if (enabled) test('contract items, provider payment and journal survive real process crashes without replay', async ({ player, signal }) => {
  let replacement;
  let expectedBalance = 0;
  let expectedSpent = 0;
  let expectedHeld = 0;
  let expectedAccepted = 0;
  let expectedReserved = 0;
  let expectedManual = 0;
  let lastSnapshot;
  try {
    for (const [index, [phase, paid, committed, reviewReason]] of phases.entries()) {
      await makeOpFresh(player);
      const clearBarrier = `ARC_CONTRACT_CLEAR_${index}`;
      const clearSince = player.messageBuffer.length;
      player.chat('/clear @s');
      player.chat(`/say ${clearBarrier}`);
      await waitUntil(() => player.messageBuffer.slice(clearSince).some(message => message.includes(clearBarrier)),
        { signal, message: 'Fixture clear command did not complete' });
      await waitUntil(() => countStone(player) === 0, { signal, message: 'Fixture inventory did not clear' });
      await player.giveItem('stone', 4);
      await waitUntil(() => countStone(player) === 4, { signal, message: 'Fixture inventory did not receive four stones' });
      await player.deOp();
      await balance(player, expectedBalance, signal);
      await clickContractDesk(player, signal);
      await offerStoneBatch(player, 2, signal);
      // Capture the settled server-side state without saving it; saving here
      // would mask a missing persistence barrier before the crash boundary.
      const staged = await snapshotStagedInventory(player, `before_${phase}`, signal);
      assert.equal(Number(staged.items), 2, 'The native inventory remainder must reach the Paper server');
      assert.equal(Number(staged.deskItems), 2, 'The offered batch must be stored before sale');
      assert.equal(Number(staged.cursorItems), 0, 'The native cursor must be empty before sale');
      await makeOpFresh(player);
      const beforeArm = player.messageBuffer.length;
      player.chat(`/contractcrashfixture arm ${phase}`);
      await expect(player).toHaveReceivedMessage(`CONTRACT_CRASH_ARMED:${phase}`, { since: beforeArm });
      await player.deOp();
      const phasePayoutMinor = expectedPayoutsMinor[index];
      assert.ok(Number.isSafeInteger(phasePayoutMinor), `No exact batch payout is specified for ${phase}`);
      await waitForCrashDisconnect(player.bot, signal, () =>
        player.bot.clickWindow(CONTRACT_DESK_SELL_SLOT, 0, 0).catch(() => {}));
      const crash = await properties('crashed');
      assert.equal(crash.phase, phase, 'Paper must halt at the requested production boundary');
      const crashedPid = Number(crash.processId);
      assert.ok(Number.isSafeInteger(crashedPid) && crashedPid > 0, 'Fixture must identify its own JVM');
      await waitUntil(() => {
        try { process.kill(crashedPid, 0); return false; }
        catch (error) { if (error.code === 'ESRCH') return true; throw error; }
      }, { signal, message: 'Crashed fixture JVM has not released its process and server port' });
      if (replacement) {
        await waitUntil(() => replacement.exitCode !== null || replacement.signalCode !== null,
          { signal, message: 'Crashed replacement did not exit' });
        assert.equal(replacement.exitCode, 86, 'The deliberate JVM halt must own the exit');
      }
      replacement = await startReplacement(player, index + 1, signal);
      lastSnapshot = await snapshot(player, `after_${phase}`, signal);
      assert.equal(Number(lastSnapshot.payoutMinor), phasePayoutMinor,
        `Durable quote for ${phase} must match the independently expected two-stone amount`);
      expectedBalance += paid ? phasePayoutMinor : 0;
      expectedSpent += committed ? phasePayoutMinor : 0;
      expectedHeld += committed ? 0 : phasePayoutMinor;
      expectedAccepted += committed ? 2 : 0;
      expectedReserved += committed ? 0 : 2;
      expectedManual += committed ? 0 : 1;
      await balance(player, expectedBalance, signal);
      await waitUntil(() => countStone(player) === 2, { signal, message: 'Persisted removal did not survive the crashed JVM' });
      assert.equal(Number(lastSnapshot.records), index + 1);
      assert.equal(lastSnapshot.submissionId, crash.submissionId);
      assert.equal(lastSnapshot.status, committed ? 'contract_committed' : 'manual_review');
      assert.equal(lastSnapshot.reviewReason, reviewReason);
      assert.equal(Number(lastSnapshot.quantity), 2);
      assert.equal(Number(lastSnapshot.items), 2);
      assert.equal(Number(lastSnapshot.deskItems), phase === 'removal_started' ? 2 : 0,
        'Desk storage must retain the offered batch before removal, and be empty after durable removal');
      assert.equal(Number(lastSnapshot.acceptedQuantity), expectedAccepted);
      assert.equal(Number(lastSnapshot.spentMinor), expectedSpent);
      assert.equal(Number(lastSnapshot.reservedMinor), expectedHeld);
      assert.equal(Number(lastSnapshot.reservedQuantity), expectedReserved);
      assert.equal(Number(lastSnapshot.manualReviewCount), expectedManual);

      if (phase === 'removal_started') {
        // This phase halts after the durable intent but before desk storage is
        // changed. The new session must return old custody on open. Closing
        // this recovered tray must never turn it into another submission.
        await clickContractDesk(player, signal);
        await waitUntil(() => emptyContractTray(player) && countStone(player) === 4, {
          signal, message: 'Reopening did not return the saved batch before any client action',
        });
        await player.bot.closeWindow(player.bot.currentWindow);
        await waitUntil(() => !player.bot.currentWindow && countStone(player) === 4, {
          signal,
          message: 'Closing auto-submitted recovered desk items',
        });
        await balance(player, expectedBalance, signal);
        assert.deepEqual(await snapshot(player, 'returned_after_crash', signal),
          { ...lastSnapshot, items: '4', deskItems: '0' },
          'Recovery changed the journal or held quota while returning the batch');
      }
    }
    await stopReplacement(replacement);
    replacement = undefined;
    replacement = await startReplacement(player, phases.length + 1, signal);
    await balance(player, expectedBalance, signal);
    await waitUntil(() => countStone(player) === 2, { signal, message: 'Inventory did not synchronize after repeated recovery' });
    assert.deepEqual(await snapshot(player, 'repeat_recovery', signal), lastSnapshot,
      'A second recovery must not change items, payout, held quota or contract progress');
  } finally {
    await stopReplacement(replacement);
  }
});
