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
