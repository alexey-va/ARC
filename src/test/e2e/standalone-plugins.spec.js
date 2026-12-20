import assert from 'node:assert/strict';
import { plain, unwrap } from './native-dialog.js';
import { expect, test, waitUntil } from '@drownek/plugwright';

async function command(player, text, reply) {
  const since = player.getMessageBufferIndex();
  player.chat(text);
  await expect(player).toHaveReceivedMessage(reply, { since });
}

test('ArcAurora keeps each player’s ambience preference across reconnects', async ({ player, createPlayer }) => {
  const other = await createPlayer();
  const enabled = /Ambient effects enabled|Фоновые эффекты включены/i;
  const disabled = /Ambient effects disabled|Фоновые эффекты выключены/i;

  await command(player, '/arcaurora off', disabled);
  // A new player still starts enabled, regardless of the first player's choice.
  await command(other, '/arcaurora toggle', disabled);
  await player.rejoin();
  await command(player, '/arcaurora toggle', enabled);
  await command(other, '/arcaurora toggle', enabled);
});

test('ArcDrawers delivers the requested drawers only to the intended player', async ({ player, createPlayer, signal }) => {
  const recipient = await createPlayer();
  const barrels = account => account.bot.inventory.items().filter(item => item.name === 'barrel');
  const give = count => `/arcdrawers give ${recipient.username} drawer_1 ${count}`;

  await command(recipient, give(2), /Нет доступа к этой команде/i);
  assert.equal(barrels(recipient).length, 0);
  await player.makeOp();
  await command(player, give(0), /\/arcdrawers give .*количество/i);
  await command(player, give(2), /Выдано:.*Бочка на 1 отделение.*×2/i);
  await waitUntil(() => barrels(recipient).length > 0, {
    signal, message: 'The recipient never received the drawer stack',
  });
  const stacks = barrels(recipient);
  assert.deepEqual(stacks.map(item => item.count), [2]);
  assert.equal(plain(unwrap(stacks[0].componentMap.get('item_name')?.data)), 'Бочка на 1 отделение');
  assert.match(plain(unwrap(stacks[0].customLore)), /32 стопки в отделении/);
  assert.equal(barrels(player).length, 0, 'Issuing drawers also gave the sender a copy');
});

test('Survival and Creative players share a drawer without duplicating items after rejoin', async ({ player, createPlayer, server, signal }) => {
  const builder = await createPlayer();
  const point = (x, y, z) => player.bot.entity.position.clone().set(x, y, z);
  const controller = point(0, 65, 0);
  const drawer = controller.offset(1, 0, 0);
  const wait = (condition, message) => waitUntil(condition, { signal, timeout: 10000, message });
  const inventory = (client, type) => client.bot.inventory.items()
    .filter(item => item.name === type).reduce((sum, item) => sum + item.count, 0);
  const sample = window => window.slots.slice(0, window.inventoryStart).find(item => item?.name === 'diamond');

  async function hold(client, type) {
    await wait(() => inventory(client, type) === 1, `Missing ${type} for ${client.username}`);
    await client.bot.equip(client.bot.inventory.items().find(item => item.name === type), 'hand');
  }
  async function openEmptyStorage(client) {
    const bot = client.bot;
    bot.setQuickBarSlot(8);
    await wait(() => bot.blockAt(controller)?.name === 'blast_furnace', 'Controller block missing');
    await bot.activateBlock(bot.blockAt(controller), point(0, 0, 1));
    // Wait for the actual empty-state item. An open-window packet alone has no slot data.
    await wait(() => {
      const window = bot.currentWindow;
      return window?.inventoryStart === 54 && window.slots.slice(0, window.inventoryStart).some(
        item => item && plain(unwrap(item.componentMap.get('item_name')?.data)) === 'Склад пуст');
    }, 'Expected the empty storage menu instead of a furnace');
    assert.equal(sample(bot.currentWindow), undefined, 'Empty storage still has a diamond preview');
    return bot.currentWindow;
  }
  const held = window => window.slots.slice(window.inventoryStart).filter(item => item?.name === 'diamond')
    .reduce((sum, item) => sum + item.count, 0);

  await player.setGameMode('survival');
  await builder.setGameMode('creative');
  server.execute('minecraft:fill -3 64 -3 4 64 4 minecraft:stone');
  server.execute('minecraft:fill -3 65 -3 4 69 4 minecraft:air');
  await player.teleport(0.5, 65, 3.5);
  await builder.teleport(2.5, 65, 1.5);
  server.execute(`arcdrawers give ${player.username} controller 1`);
  server.execute(`arcdrawers give ${builder.username} drawer_1 1`);
  await hold(player, 'blast_furnace');
  await hold(builder, 'barrel');
  await wait(() => player.bot.blockAt(controller.offset(0, -1, 0))?.name === 'stone', 'Platform missing');
  await player.bot.activateBlock(player.bot.blockAt(controller.offset(0, -1, 0)));
  await wait(() => builder.bot.blockAt(controller)?.name === 'blast_furnace' && !inventory(player, 'blast_furnace'),
    'Survival placement must consume one controller');
  assert.equal(builder.bot.blockAt(controller).getProperties().facing, 'south');
  // Normal right click on a controller uses the plugin's native placement route.
  await builder.bot.activateBlock(builder.bot.blockAt(controller), point(1, 0, 0));
  await wait(() => player.bot.blockAt(drawer)?.name === 'barrel', 'Could not attach a drawer to the controller');
  assert.equal(inventory(builder, 'barrel'), 1, 'Creative placement consumed the drawer');
  await builder.teleport(-0.5, 65, 2.5);
  await player.giveItem('diamond', 9);
  const survival = await openEmptyStorage(player);
  const creative = await openEmptyStorage(builder);
  const stack = survival.slots.slice(survival.inventoryStart).find(item => item?.name === 'diamond');
  assert.equal(stack?.count, 9);
  await player.bot.clickWindow(stack.slot, 0, 1);
  await wait(() => held(survival) === 0 && sample(survival)?.count === 9 && sample(creative)?.count === 9,
    'The shift-deposit must update both terminals');
  assert.match(plain(unwrap(sample(creative).customLore)), /На складе/);

  await builder.bot.clickWindow(sample(creative).slot, 1, 0);
  await wait(() => creative.selectedItem?.count === 5 && sample(survival)?.count === 4,
    'Right click must pick up the larger half');
  await builder.bot.clickWindow(1, 1, 0);
  await wait(() => creative.selectedItem?.count === 4 && sample(survival)?.count === 5,
    'Returning one diamond must increase real stock');
  await builder.bot.clickWindow(creative.inventoryStart, 0, 0);
  await wait(() => !creative.selectedItem && held(creative) === 4, 'Remaining diamonds must enter the lower inventory');
  await player.bot.clickWindow(sample(survival).slot, 0, 1);
  await wait(() => held(survival) === 5 && !sample(survival) && !sample(creative), 'Last withdrawal must clear both previews');
  await builder.bot.closeWindow(creative);
  await player.bot.closeWindow(survival);
  await builder.rejoin();
  await player.rejoin();
  await wait(() => inventory(player, 'diamond') === 5 && inventory(builder, 'diamond') === 4,
    'The original nine diamonds must be split 5/4 after both reconnect');
  assert.equal(inventory(builder, 'barrel'), 1, 'Creative placement changed the saved drawer count');
  for (const client of [player, builder]) {
    for (const diamond of client.bot.inventory.items().filter(item => item.name === 'diamond')) {
      assert.doesNotMatch(plain(unwrap(diamond.customLore)), /На складе/, 'A sample leaked into player storage');
    }
  }
  const reopened = await openEmptyStorage(player);
  await player.bot.closeWindow(reopened);
});
