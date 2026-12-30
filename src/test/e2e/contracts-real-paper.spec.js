import assert from 'node:assert/strict';
import { test, expect, waitUntil } from '@drownek/plugwright';
import { assertDeskLedger, balance, deskAccountNames, readDeskLedger, seedDeskAccountNames } from './redis-fixture.js';
import {
  clickContractDesk,
  contractDeskContents,
  CONTRACT_DESK_DEPOSIT_SLOT,
  CONTRACT_DESK_FILL_SLOT,
  CONTRACT_DESK_SELL_SLOT,
  CONTRACT_DESK_TAKE_BACK_SLOT,
  emptyContractTray,
  offerStoneBatch,
  playerInventoryItems,
  visibleContractDesk,
  waitForContractDeskEstimate,
  waitForContractDeskPayout,
} from './contract-desk.js';
import { observeNativeDialog, plain, unwrap } from './native-dialog.js';

const count = (player, name) => playerInventoryItems(player)
  .filter(item => item.name === name)
  .reduce((total, item) => total + item.count, 0);

function assertReadOnlyCard(player, native, detail) {
  assert.match(plain(detail.title), /E2E stone order/i);
  assert.match(native.bodyText(), /Сдача у конторщика на спавне/iu);
  assert.equal(player.bot.currentWindow, null, 'Browsing opened the NPC deposit chest');
  assert.equal(native.action(/Проверить сдачу|Сдать ресурсы|Сдать \d+ шт\./iu), undefined);
  assert.ok(!native.actions().some(button => /\/contracts_(?:continue|submit)$/.test(button.action?.id)),
    'Browsing registered a submission action without a Citizens click');
}

test('direct contract submission is unavailable; the board opens the real contract GUI', async ({ player, signal }) => {
  const native = observeNativeDialog(player, signal);
  try {
    await player.makeOp();
    await player.giveItem('stone', 4);
    await waitUntil(() => count(player, 'stone') === 4, { signal, message: 'Setup stone was not delivered' });
    await player.deOp();
    await balance(player, 0, signal);
    const initial = await readDeskLedger(player);
    const before = player.messageBuffer.length;
    player.chat('/arc contracts submit e2e_stone 1');
    await expect(player).toHaveReceivedMessage(/\/arc contracts.*inventory.*status/i, { since: before });
    await balance(player, 0, signal);
    assert.equal(count(player, 'stone'), 4, 'disabled command consumed contract resources');

    const inventory = await native.command('/arc contracts inventory');
    assert.match(plain(inventory.title), /Что я могу продать\?/u);
    assert.match(native.bodyText(), /E2E stone order × 4/u);
    assert.match(native.bodyText(), /(?<![\d.,])499[.,]54(?:💰|\uFFFD{6})/u, 'Inventory must quote both marginal batches');
    await native.click(/Книга заказов/u);
    assert.ok(native.action(/Что я могу продать\?/u));
    assertReadOnlyCard(player, native, await native.click(/E2E stone order/i));

    const board = await native.command('/board');
    assert.match(plain(board.title), /Объявления игроков/i);
    assert.equal(board.columns ?? 2, 2);
    await native.click(label => /^Заказы\s*›$/u.test(label.replace(/\p{Co}/gu, '').trim()));
    assertReadOnlyCard(player, native, await native.click(/E2E stone order/i));
    await balance(player, 0, signal);
    assert.equal(count(player, 'stone'), 4, 'Browsing the board consumed real items');
    assert.deepEqual(await readDeskLedger(player), initial, 'A read-only visit changed the contract or provider');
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

async function observeDeskPackets(bot, action) {
  const packets = [];
  const client = bot._client;
  const write = client.write;
  client.write = function (name, data, ...rest) {
    const result = write.call(this, name, data, ...rest);
    if (name === 'window_click') packets.push([name, data.windowId, data.slot, data.mouseButton, data.mode]);
    if (name === 'close_window') packets.push([name, data.windowId]);
    return result;
  };
  try {
    const result = await action();
    return { packets, result };
  } finally { client.write = write; }
}

// Send both packets in one turn, before Paper can send a new preview.
async function clickThenEscape(player, slot, mode) {
  const bot = player.bot;
  const window = bot.currentWindow;
  const { packets } = await observeDeskPackets(bot, () =>
    Promise.all([bot.clickWindow(slot, 0, mode), bot.closeWindow(window)]));
  assert.deepEqual(packets, [
    ['window_click', window.id, slot, 0, mode],
    ['close_window', window.id],
  ], 'The original desk must receive the click immediately followed by Escape');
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
        const before = await readDeskLedger(player);
        await clickContractDesk(player, signal, buyer);
        await offerStoneBatch(player, 1, signal);
        assert.equal(await waitForContractDeskEstimate(player, 1, signal), 12500);
        await clickThenEscape(player, CONTRACT_DESK_TAKE_BACK_SLOT, 0);
        await waitUntil(() => !player.bot.currentWindow && count(player, 'stone') === 1, {
          signal, message: 'Escape raced the villager return request and lost the stone',
        });
        // A newly opened window receives the authoritative server inventory.
        await clickContractDesk(player, signal, buyer);
        assert.ok(emptyContractTray(player), 'The villager retained an item after cancellation');
        assert.equal(count(player, 'stone'), 1, 'The same stone remained in the villager desk or was duplicated');
        await player.bot.closeWindow(player.bot.currentWindow);
        await balance(player, 0, signal);
        assert.deepEqual(await readDeskLedger(player), before, 'Cancelling at the villager started a sale');
      }
    },
  );
}

test('the real NPC desk pays manual and Shift-Escape batches once and honors Take all', async ({ player, signal }) => {
  try {
    await exerciseSaleAndReturn(player, signal);
  } catch (error) {
    // Keep the original assertion even if the diagnostic read also fails.
    const ledger = await readDeskLedger(player).catch(cause => ({ readError: cause.message }));
    console.error('NPC desk settlement at failure', JSON.stringify(ledger));
    throw error;
  }
});

async function rejectUnorderedStack(player, signal) {
  const dirt = playerInventoryItems(player).find(item => item.name === 'dirt');
  assert.equal(dirt?.count, 3);
  let rejected = false;
  const onActionBar = ({ text }) => { rejected ||= plain(unwrap(text)).includes('не входит в список заказов'); };
  player.bot._client.on('action_bar', onActionBar);
  try {
    await player.bot.clickWindow(dirt.slot, 0, 1);
    await waitUntil(() => rejected && emptyContractTray(player) && count(player, 'dirt') === 3, {
      signal, message: 'Paper did not reject and return an unordered Shift-clicked stack',
    });
  } finally { player.bot._client.off('action_bar', onActionBar); }
}

async function exerciseSaleAndReturn(player, signal) {
  await player.makeOp();
  await player.giveItem('stone', 4);
  await player.giveItem('dirt', 3);
  await waitUntil(() => count(player, 'stone') === 4 && count(player, 'dirt') === 3, {
    signal, message: 'Setup items were not delivered',
  });
  await player.deOp();
  await balance(player, 0, signal);

  const namesBefore = await seedDeskAccountNames(player);
  await clickContractDesk(player, signal);
  await rejectUnorderedStack(player, signal);
  await offerStoneBatch(player, 2, signal);
  assert.equal(await waitForContractDeskEstimate(player, 2, signal), 24992);

  // Submit the same desk action twice while the first sale is in flight. Only
  // the two stones staged in the desk can be sold; the other two stay with the player.
  const windowId = player.bot.currentWindow?.id;
  assert.ok(windowId !== undefined, 'The sale clicks must target the open NPC desk window');
  const { packets, result: clickResults } = await observeDeskPackets(player.bot, () => Promise.allSettled([
    player.bot.clickWindow(CONTRACT_DESK_SELL_SLOT, 0, 0),
    player.bot.clickWindow(CONTRACT_DESK_SELL_SLOT, 0, 0),
  ]));
  const saleClick = ['window_click', windowId, CONTRACT_DESK_SELL_SLOT, 0, 0];
  assert.deepEqual(packets, [saleClick, saleClick], 'Both protocol clicks must target the same desk sell slot');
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

  // Quick fill must leave the rejected dirt alone. Explicitly reclaim the staged stones
  // and observe their return in the same window before closing it.
  const returnWindow = player.bot.currentWindow;
  await player.bot.clickWindow(CONTRACT_DESK_FILL_SLOT, 0, 0);
  assert.equal(await waitForContractDeskEstimate(player, 2, signal), 24962);
  await waitUntil(() => {
    const offered = returnWindow.slots[CONTRACT_DESK_DEPOSIT_SLOT];
    return player.bot.currentWindow === returnWindow && offered?.name === 'stone' && offered.count === 2 &&
      count(player, 'stone') === 0 && count(player, 'dirt') === 3;
  }, { signal, message: 'Quick fill must move only the two remaining stones' });
  await player.bot.clickWindow(CONTRACT_DESK_TAKE_BACK_SLOT, 0, 0);
  await waitUntil(() => player.bot.currentWindow === returnWindow && emptyContractTray(player) &&
    count(player, 'stone') === 2 && count(player, 'dirt') === 3, {
    signal, message: 'Take all did not return the exact batch while the desk was still open',
  });
  await player.bot.closeWindow(returnWindow);
  await waitUntil(() => player.bot.currentWindow === null && count(player, 'stone') === 2 && count(player, 'dirt') === 3, {
    signal,
    message: 'Closing the NPC desk did not return the unsold two stones',
  });
  await balance(player, 24992, signal);
  assert.deepEqual(await deskAccountNames(player), namesBefore, 'Returning the batch changed the account index');
  assert.deepEqual(await readDeskLedger(player), firstSale, 'Closing without selling changed a settled order');

  await clickContractDesk(player, signal);
  assert.ok(emptyContractTray(player), 'An explicitly returned batch remained in storage');
  assert.equal(count(player, 'stone'), 2);
  assert.equal(count(player, 'dirt'), 3);
  await offerStoneBatch(player, 2, signal);
  assert.equal(await waitForContractDeskEstimate(player, 2, signal), 24962);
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
  await player.bot.closeWindow(player.bot.currentWindow);

  // Keep the manual sales above as a baseline. A fresh stack must be paid even when the
  // player closes before a single tick of preview rendering and never presses Sell.
  await player.giveItem('stone', 2);
  await waitUntil(() => count(player, 'stone') === 2, { signal, message: 'No fresh stack for Shift-Escape' });
  await clickContractDesk(player, signal);
  const stones = playerInventoryItems(player).find(item => item.name === 'stone');
  assert.equal(stones?.count, 2);
  const since = player.messageBuffer.length;
  await clickThenEscape(player, stones.slot, 1);
  await expect(player).toHaveReceivedMessage(/Принято 2 шт\. \+249[.,]32(?:💰|\uFFFD{6})/u, { since });
  await balance(player, 74886, signal);
  const settled = await readDeskLedger(player);
  assertDeskLedger(settled, [24992, 24962, 24932]);
  assert.deepEqual(settled.journals.slice(0, 2), bothSales.journals, 'Auto-sale rewrote a manual journal');
  for (const [id, receipt] of Object.entries(bothSales.states[0].recentReceipts)) {
    assert.deepEqual(settled.states[0].recentReceipts[id], receipt, 'Auto-sale rewrote a manual receipt');
  }
  assert.deepEqual(await deskAccountNames(player), namesBefore, 'Auto-sale changed the account index');
  // A new server window, not the Shift-click prediction, owns the final inventory evidence.
  await clickContractDesk(player, signal);
  assert.ok(emptyContractTray(player), 'Reopening recovered an already paid batch');
  assert.equal(count(player, 'stone'), 0, 'Shift-Escape left paid stone in the player inventory');
  assert.equal(count(player, 'dirt'), 3, 'A sale consumed or duplicated the rejected stack');
  await player.bot.closeWindow(player.bot.currentWindow);
  await balance(player, 74886, signal);
  assert.deepEqual(await readDeskLedger(player), settled, 'Closing the empty desk replayed a sale');
  assert.equal(player.messageBuffer.slice(since).filter(line => /Принято \d+ шт\./u.test(line)).length, 1);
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
    const before = await readDeskLedger(player);
    await native.command('/arc contracts open spawn');
    assertReadOnlyCard(player, native, await native.click('E2E stone order'));
    await native.click(/^‹/u, 'Back did not restore the read-only order book');
    assertReadOnlyCard(player, native, await native.click('E2E stone order'));
    await balance(player, 0, signal);
    assert.equal(count(player, 'stone'), 1, 'read-only contract GUI consumed resources outside Origin');
    assert.deepEqual(await readDeskLedger(player), before, 'A visit outside Origin changed the ledger');
  } finally { native.close(); }
});
