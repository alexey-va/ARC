import assert from 'node:assert/strict';
import { test, expect, waitUntil } from '@drownek/plugwright';
import { assertDeskLedger, balance, deskAccountNames, readDeskLedger, seedDeskAccountNames } from './redis-fixture.js';
import {
  clickContractDesk,
  contractDeskContents,
  CONTRACT_DESK_DEPOSIT_SLOT,
  CONTRACT_DESK_SELL_SLOT,
  offerStoneBatch,
  playerInventoryItems,
  visibleContractDesk,
  waitForContractDeskPayout,
} from './contract-desk.js';
import { observeNativeDialog, plain } from './native-dialog.js';

const count = (player, name) => playerInventoryItems(player)
  .filter(item => item.name === name)
  .reduce((total, item) => total + item.count, 0);

test('direct contract submission is unavailable; the board opens the real contract GUI', async ({ player, signal }) => {
  const native = observeNativeDialog(player, signal);
  try {
    await player.makeOp();
    await player.giveItem('stone', 4);
    await waitUntil(() => count(player, 'stone') === 4, { signal, message: 'Setup stone was not delivered' });
    await player.deOp();
    await balance(player, 0, signal);
    const before = player.messageBuffer.length;
    player.chat('/arc contracts submit e2e_stone 1');
    await expect(player).toHaveReceivedMessage(/\/arc contracts.*(?:status|open)/i, { since: before });
    await balance(player, 0, signal);
    assert.equal(count(player, 'stone'), 4, 'disabled command consumed contract resources');

    const board = await native.command('/board');
    assert.match(plain(board.title), /Объявления игроков/i);
    assert.equal(board.columns ?? 2, 2);
    await native.click(label => /^Заказы\s*›$/u.test(label.replace(/\p{Co}/gu, '').trim()));
    const detail = await native.click(/E2E stone order/i);
    assert.ok(plain(detail.title).includes('E2E stone order'), 'Board card did not open the selected contract');
    assert.ok(native.action(/Недоступно.*Сдать ресурсы/i), 'Board navigation must not mint an NPC submission grant');
    await player.deOp();
  } finally { native.close(); }
});

test('ordinary players can draft a private agreement and inspect its price before either signature',
  async ({ player, createPlayer, signal }) => {
    const other = await createPlayer();
    const native = observeNativeDialog(player, signal);
    try {
      await player.deOp();
      await other.deOp();
      await balance(player, 0, signal);
      await native.command('/arc board');
      assert.ok(native.action(/Мои договоры/i));
      await native.click(/Мои договоры/i);
      await waitUntil(() => Boolean(native.action(/Создать договор/i)), {
        signal, message: 'The agreement inbox did not replace its loading visit',
      });
      assert.equal(native.action(/Разбор споров/i), undefined);
      await native.click(/Создать договор/i);
      await native.click(/Выбрать по нику/i, undefined, { contractor: other.username });
      const inputs = { terms: 'Построить каменный мост', payment: '4500', penalty: '4500', days: 3 };
      await native.click(/К проверке/i, undefined, inputs);
      assert.ok(native.action(/К проверке/i), 'a penalty equal to the price must keep the draft editable');
      assert.equal(native.action(/Подписать пером/i), undefined);
      await native.click(/К проверке/i, undefined, { ...inputs, penalty: '300' });
      await waitUntil(() => Boolean(native.action(/Подписать пером/i)), {
        signal, message: 'Validated terms did not open the signing choices',
      });
      await native.click(/Подписать в меню/i);
      assert.ok(native.action(/Подписать и внести/i), 'the menu must request an explicit second click');
      await balance(player, 0, signal);
      await balance(other, 0, signal);
    } finally { native.close(); }
  });

// Two fresh server clock packets at least 20 ticks apart cover the periodic
// desk refresh as well as the immediate hand-change path.
async function waitForDeskRefresh(bot, signal) {
  const previous = bot.time.age;
  let start;
  await waitUntil(() => {
    const age = bot.time.age;
    if (age == null || age === previous) return false;
    start ??= age;
    return age - start >= 20;
  }, { signal, timeout: 8000, message: 'Did not observe a full desk refresh interval' });
}

for (const kind of ['player', 'villager']) {
  test(`a matching item highlights the ${kind} buyer only for its holder until they switch slots`,
    async ({ player, createPlayer, server, signal }) => {
      const other = await createPlayer();
      await player.setGameMode('survival');
      if (kind === 'villager') await other.setGameMode('creative');
      const [buyer, sameBuyer] = await Promise.all([player, other].map(p => visibleContractDesk(p, signal, kind)));
      assert.equal(buyer.id, sameBuyer.id);
      // Inspect the entity flags decoded by each client, including the negative case.
      const glowing = entity => (entity.metadata[0] & 0x40) !== 0;
      for (const [holder, observer, own, bystander] of [
        [player, other, buyer, sameBuyer], [other, player, sameBuyer, buyer],
      ]) {
        holder.bot.setQuickBarSlot(0);
        assert.ok(!glowing(own) && !glowing(bystander));
        // A transient leak could disappear before the next snapshot.
        let leaked = false;
        const observe = entity => { if (entity.id === bystander.id && glowing(entity)) leaked = true; };
        observer.bot.on('entityUpdate', observe);
        try {
          server.execute(`minecraft:item replace entity ${holder.username} hotbar.0 with minecraft:stone 1`);
          await waitUntil(() => holder.bot.heldItem?.name === 'stone' && glowing(own), {
            signal, timeout: 8000, message: 'A matching stone in the main hand did not highlight the buyer',
          });
          await waitForDeskRefresh(holder.bot, signal);
          assert.equal(glowing(own), true, 'The periodic refresh lost the private outline');
          holder.bot.setQuickBarSlot(1);
          await waitUntil(() => !holder.bot.heldItem && !glowing(own), {
            signal, timeout: 8000, message: 'The buyer stayed highlighted after selecting an empty slot',
          });
          const marker = `desk-cleared-${holder.username}`;
          server.execute(`minecraft:tellraw ${observer.username} {"text":"${marker}"}`);
          await expect(observer).toHaveReceivedMessage(marker);
        } finally {
          observer.bot.off('entityUpdate', observe);
        }
        assert.equal(holder.bot.entities[own.id], own, 'The buyer despawned instead of losing the outline');
        assert.equal(observer.bot.entities[bystander.id], bystander, 'The observer lost sight of the buyer');
        assert.equal(leaked, false, 'The private buyer outline reached the other client');
        assert.equal(count(holder, 'stone'), 1, 'A hint must not consume the held item');
      }
      if (kind === 'villager') {
        // Use the exact villager that was highlighted, never the nearby player NPC.
        await balance(player, 0, signal);
        await clickContractDesk(player, signal, buyer);
        await offerStoneBatch(player, 1, signal);
        await player.bot.closeWindow(player.bot.currentWindow);
        await waitUntil(() => !player.bot.currentWindow && count(player, 'stone') === 1, {
          signal, message: 'Closing the villager order did not return the unsold stone',
        });
        // A newly opened window receives the authoritative server inventory.
        await clickContractDesk(player, signal, buyer);
        assert.equal(player.bot.currentWindow.slots[CONTRACT_DESK_DEPOSIT_SLOT], null);
        assert.equal(count(player, 'stone'), 1, 'The same stone remained in the villager desk or was duplicated');
        await player.bot.closeWindow(player.bot.currentWindow);
        await balance(player, 0, signal);
      }
    },
  );
}

test('the real NPC desk pays exact batches once and returns unsold items when closed', async ({ player, signal }) => {
  try {
    await exerciseSaleAndReturn(player, signal);
  } catch (error) {
    // Keep the original assertion even if the diagnostic read also fails.
    const ledger = await readDeskLedger(player).catch(cause => ({ readError: cause.message }));
    console.error('NPC desk settlement at failure', JSON.stringify(ledger));
    throw error;
  }
});

async function exerciseSaleAndReturn(player, signal) {
  await player.makeOp();
  await player.giveItem('stone', 4);
  await waitUntil(() => count(player, 'stone') === 4, { signal, message: 'Setup stone was not delivered' });
  await player.deOp();
  await balance(player, 0, signal);

  const namesBefore = await seedDeskAccountNames(player);
  await clickContractDesk(player, signal);
  await offerStoneBatch(player, 2, signal);

  // Submit the same desk action twice while the first sale is in flight. Only
  // the two stones staged in the desk can be sold; the other two stay with the player.
  const client = player.bot._client;
  const originalWrite = client.write;
  const salePackets = [];
  const windowId = player.bot.currentWindow?.id;
  assert.ok(windowId !== undefined, 'The sale clicks must target the open NPC desk window');
  client.write = function (name, data, ...args) {
    const isSaleClick = name === 'window_click' && data?.slot === CONTRACT_DESK_SELL_SLOT;
    const result = originalWrite.call(this, name, data, ...args);
    if (isSaleClick) salePackets.push(data);
    return result;
  };
  let clickResults;
  try {
    clickResults = await Promise.allSettled([
      player.bot.clickWindow(CONTRACT_DESK_SELL_SLOT, 0, 0),
      player.bot.clickWindow(CONTRACT_DESK_SELL_SLOT, 0, 0),
    ]);
  } finally {
    client.write = originalWrite;
  }
  assert.equal(salePackets.length, 2, 'Both sell clicks must be sent as protocol window-click attempts');
  assert.ok(salePackets.every(packet => packet.windowId === windowId && packet.slot === CONTRACT_DESK_SELL_SLOT),
    'Both protocol clicks must target the same desk sell slot');
  assert.ok(clickResults.some(result => result.status === 'fulfilled'),
    `At least one sell click must be acknowledged; outcomes: ${clickResults.map(result => result.status).join(', ')}`);
  const firstPayoutMinor = await waitForContractDeskPayout(player, 2, signal);
  assert.equal(firstPayoutMinor, 24992,
    `The actual NPC desk must show the completed two-stone payout; received GUI:\n${contractDeskContents(player)}`);
  await waitUntil(() => player.bot.currentWindow?.id === windowId &&
    player.bot.currentWindow?.slots[CONTRACT_DESK_DEPOSIT_SLOT] == null && count(player, 'stone') === 2, {
    signal,
    message: 'The NPC desk did not consume exactly the offered batch while preserving the untouched two stones',
  });
  await balance(player, 24992, signal);
  const firstSale = await readDeskLedger(player);
  assertDeskLedger(firstSale, [24992]);
  assert.deepEqual(await deskAccountNames(player), namesBefore, 'The first payout changed the account index');

  // Stage the untouched batch, then close without selling it. The real chest
  // must return those items and must not make another payment.
  await offerStoneBatch(player, 2, signal);
  const returnWindow = player.bot.currentWindow;
  assert.ok(returnWindow, 'The NPC desk must remain open while staging the return batch');
  await player.bot.closeWindow(returnWindow);
  await waitUntil(() => player.bot.currentWindow === null && count(player, 'stone') === 2, {
    signal,
    message: 'Closing the NPC desk did not return the unsold two stones',
  });
  await balance(player, 24992, signal);
  assert.deepEqual(await deskAccountNames(player), namesBefore, 'Returning the batch changed the account index');
  assert.deepEqual(await readDeskLedger(player), firstSale, 'Closing without selling changed a settled order');

  await clickContractDesk(player, signal);
  await offerStoneBatch(player, 2, signal);
  await player.bot.clickWindow(CONTRACT_DESK_SELL_SLOT, 0, 0);
  const secondPayoutMinor = await waitForContractDeskPayout(player, 2, signal);
  assert.equal(secondPayoutMinor, 24962,
    `The next staged batch must show its actual completed payout; received GUI:\n${contractDeskContents(player)}`);
  await waitUntil(() => count(player, 'stone') === 0 &&
    player.bot.currentWindow?.slots[CONTRACT_DESK_DEPOSIT_SLOT] == null, {
    signal,
    message: 'The reopened NPC desk did not sell the returned two-stone batch',
  });
  await balance(player, 49954, signal);
  const bothSales = await readDeskLedger(player);
  assertDeskLedger(bothSales, [24992, 24962]);
  assert.deepEqual(await deskAccountNames(player), namesBefore, 'The second payout changed the account index');
  const firstId = firstSale.journals[0].submissionId;
  assert.deepEqual(bothSales.states[0].recentReceipts[firstId], firstSale.states[0].recentReceipts[firstId],
    'The second sale rewrote the first receipt');
  assert.deepEqual(bothSales.journals[0], firstSale.journals[0], 'The second sale rewrote the first journal entry');
}

test('leaving Origin leaves the contract GUI read-only', async ({ player, signal }) => {
  const native = observeNativeDialog(player, signal);
  try {
    await player.makeOp();
    await player.giveItem('stone', 1);
    await waitUntil(() => count(player, 'stone') === 1, { signal, message: 'Setup stone was not delivered' });
    player.chat('/execute in minecraft:the_nether run tp @s 0 80 0');
    await waitUntil(() => player.bot.game.dimension === 'the_nether', { signal, message: 'Player did not leave Origin' });
    await player.deOp();
    await native.command('/arc contracts open spawn');
    await native.click('E2E stone order');
    assert.match(native.bodyText(), /Сдача у конторщика на спавне/i);
    await native.click(/Недоступно.*Сдать ресурсы/i, 'The disabled action did not return to the read-only contract');
    assert.match(native.bodyText(), /Сдача у конторщика на спавне/i);
    assert.ok(native.action(/Недоступно.*Сдать ресурсы/i), 'Read-only action unexpectedly enabled submission');
    await balance(player, 0, signal);
    assert.equal(count(player, 'stone'), 1, 'read-only contract GUI consumed resources outside Origin');
  } finally { native.close(); }
});
