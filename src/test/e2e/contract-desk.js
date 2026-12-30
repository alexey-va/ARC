import assert from 'node:assert/strict';
import { poll, waitUntil } from '@drownek/plugwright';

const CONTRACT_NPC_CLICK_RADIUS = 4.5;
const CONTRACT_DESK_INVENTORY_START = 54;

export const CONTRACT_DESK_SELL_SLOT = 4;
export const CONTRACT_DESK_DEPOSIT_SLOT = 5;
export const CONTRACT_DESK_FILL_SLOT = 22;
export const CONTRACT_DESK_TAKE_BACK_SLOT = 31;

export function playerInventoryItems(player) {
  const window = player.bot.currentWindow || player.bot.inventory;
  return window.items();
}

export function emptyContractTray(player) {
  const window = player.bot.currentWindow;
  return window?.inventoryStart === CONTRACT_DESK_INVENTORY_START &&
    window.slots.slice(0, window.inventoryStart).every((item, slot) => slot % 9 < 5 || item === null);
}

function buttonAt(player, slot) {
  return player.getCurrentGui()?.items.find(item => item.slot === slot);
}

export function contractDeskContents(player) {
  const gui = player.getCurrentGui();
  if (!gui) return '(no current GUI)';
  const items = gui.items.map(item =>
    `slot=${item.slot} ${item.name} x${item.count} name=${JSON.stringify(item.getDisplayName())} lore=${JSON.stringify(item.getLore())}`,
  );
  return `title=${JSON.stringify(gui.title)}\n${items.length ? items.join('\n') : '(no inventory items received)'}`;
}

export async function visibleContractDesk(player, signal, kind = 'player') {
  let desk;
  await waitUntil(() => {
    const matches = Object.values(player.bot.entities).filter(entity => kind === 'player'
      ? entity.type === 'player' && entity.username === 'E2E_Desk'
      : entity.name === 'villager' && player.bot.entity.position.distanceTo(entity.position) <= CONTRACT_NPC_CLICK_RADIUS);
    assert.ok(matches.length <= 1, `Ambiguous ${kind} desk in the contract fixture`);
    desk = matches[0];
    return !!desk;
  }, {
    signal,
    timeout: 15000,
    message: `Contract ${kind} desk did not reach the client`,
  });
  return desk;
}

export async function clickContractDesk(player, signal, target) {
  const desk = target ?? await visibleContractDesk(player, signal);
  await waitUntil(() => player.bot.entity?.onGround === true, {
    signal,
    timeout: 5000,
    message: 'Player did not settle on the Origin ground before the desk click',
  });
  const distance = player.bot.entity.position.distanceTo(desk.position);
  assert.ok(
    distance <= CONTRACT_NPC_CLICK_RADIUS,
    `Player is ${distance.toFixed(2)} blocks from the contract desk; click radius is ${CONTRACT_NPC_CLICK_RADIUS}`,
  );
  await player.bot.lookAt(desk.position.offset(0, 1, 0), true);
  player.bot.activateEntity(desk);
  // The Citizens click grants the real NPC route and opens its cloud-storage
  // chest. `player.gui()` waits only for the title; it does not wait for item
  // slots or lore, so wait for this order's live locator before reading price.
  const gui = await player.gui({ title: /Заказы\s*·\s*Сдача при закрытии/iu });
  const order = gui.locator(item => item.getDisplayName().includes('E2E stone order'));
  await poll(
    () => {
      const lore = order.loreText();
      if (lore.includes('За штуку:') && lore.includes('закройте окно') &&
        buttonAt(player, CONTRACT_DESK_FILL_SLOT) && buttonAt(player, CONTRACT_DESK_TAKE_BACK_SLOT)) return lore;
    },
    {
      signal,
      timeout: 5000,
      interval: 100,
      message: () => `Contract desk title opened, but order lore was not received. order=${JSON.stringify(order.displayName())}, lore=${JSON.stringify(order.loreText())}\n${contractDeskContents(player)}`,
    },
  );
  assert.equal(player.bot.currentWindow.inventoryStart, CONTRACT_DESK_INVENTORY_START);
  assert.equal(buttonAt(player, CONTRACT_DESK_FILL_SLOT)?.getDisplayName(), 'Положить всё подходящее');
  const takeBack = buttonAt(player, CONTRACT_DESK_TAKE_BACK_SLOT);
  assert.equal(takeBack?.getDisplayName(), 'Забрать всё');
  assert.match(takeBack.getLore().join(' '), /Вернуть товары без продажи/u);
  return gui;
}

export async function offerStoneBatch(player, quantity, signal) {
  const window = player.bot.currentWindow;
  assert.ok(window, 'The contract desk inventory is not open');
  const inventoryStart = window.inventoryStart ?? Math.max(
    CONTRACT_DESK_INVENTORY_START,
    window.slots.length - 36,
  );
  const stoneSlot = window.slots.findIndex((item, slot) =>
    slot >= inventoryStart && item?.name === 'stone');
  assert.ok(stoneSlot >= inventoryStart, 'No real stone stack is available to offer');
  const stack = window.slots[stoneSlot];
  const initialCount = stack.count;
  assert.ok(initialCount >= quantity, `Expected at least ${quantity} stones; found ${initialCount}`);
  assert.equal(window.slots[CONTRACT_DESK_DEPOSIT_SLOT], null,
    'The contract desk deposit slot must be empty before staging a batch');

  // Pick up the original stack, place exactly the requested number into the
  // desk one at a time, then return the untouched remainder to its source slot.
  await player.bot.clickWindow(stoneSlot, 0, 0);
  for (let placed = 0; placed < quantity; placed++) {
    await player.bot.clickWindow(CONTRACT_DESK_DEPOSIT_SLOT, 1, 0);
  }
  if (window.selectedItem) await player.bot.clickWindow(stoneSlot, 0, 0);
  await waitUntil(() => {
    const current = player.bot.currentWindow;
    const offered = current?.slots[CONTRACT_DESK_DEPOSIT_SLOT];
    return offered?.name === 'stone' && offered.count === quantity &&
      current.selectedItem == null &&
      playerInventoryItems(player).filter(item => item.name === 'stone')
        .reduce((total, item) => total + item.count, 0) === initialCount - quantity;
  }, { signal, message: `The NPC desk did not receive exactly ${quantity} stones` });
}

function minorUnits(amount) {
  if (!/^\d+(?:[.,]\d{1,2})?$/.test(amount)) return null;
  const [whole, fractional = ''] = amount.replace(',', '.').split('.');
  const minor = Number(whole) * 100 + Number(fractional.padEnd(2, '0'));
  return Number.isSafeInteger(minor) ? minor : null;
}

// Unlike the optimistic inventory prediction, this quote comes back from Paper after the transfer.
export async function waitForContractDeskEstimate(player, quantity, signal) {
  return poll(() => {
    const button = buttonAt(player, CONTRACT_DESK_SELL_SLOT);
    // prismarine-nbt decodes Java's modified UTF-8 surrogate pair for 💰 as six U+FFFDs.
    const quote = button?.getDisplayName().match(/^К сдаче\s+(\d+)\s+шт\.\s*·\s*≈([\d.,]+)(?:💰|\uFFFD{6})$/u);
    if (!quote || Number(quote[1]) !== quantity) return undefined;
    const lore = button.getLore().join(' ');
    if (!lore.includes('Закройте окно, чтобы сдать товары.') || !lore.includes('Сдать сейчас')) return undefined;
    return minorUnits(quote[2]) ?? undefined;
  }, {
    signal,
    message: () => `No server quote or close-to-sell hint for ${quantity} stones.\n${contractDeskContents(player)}`,
  });
}

export function contractDeskPayoutMinor(player, expectedQuantity) {
  const button = buttonAt(player, CONTRACT_DESK_SELL_SLOT);
  if (!button) return null;
  const lore = button.getLore().join('\n');
  const matches = [...lore.matchAll(/Принято\s+(\d+)\s+шт\.\s*\+([\d.,]+)/gi)];
  const payouts = new Set();
  for (const match of matches) {
    if (Number(match[1]) !== expectedQuantity) return null;
    const minor = minorUnits(match[2]);
    if (minor === null) return null;
    payouts.add(minor);
  }
  return payouts.size === 1 ? [...payouts][0] : null;
}

export async function waitForContractDeskPayout(player, expectedQuantity, signal) {
  let payoutMinor = null;
  await waitUntil(() => {
    payoutMinor = contractDeskPayoutMinor(player, expectedQuantity);
    return payoutMinor !== null;
  }, {
    signal,
    timeout: 10000,
    message: `The desk did not show the completed payout for ${expectedQuantity} items.`,
  }).catch(error => {
    error.message += `\n${contractDeskContents(player)}`;
    throw error;
  });
  return payoutMinor;
}
