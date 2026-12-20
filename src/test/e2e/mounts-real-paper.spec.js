import assert from 'node:assert/strict';
import { expect, test, waitUntil } from '@drownek/plugwright';
import { plain, unwrap } from './native-dialog.js';

const named = (gui, label) => gui.locator(item => item.getDisplayName() === label);

test('a player can keep a favorite mount, summon it with a whistle and dismiss it', async ({ player, createPlayer, server, signal }) => {
  const uuid = player.bot._client.uuid;
  // Seed an existing collection entry through LuckPerms on the disposable server.
  const ansi = String.raw`(?:\x1b\[[0-9;]*m)*`;
  for (const permission of ['arc.mounts.use', 'arc.mounts.pig.1']) {
    server.execute(`lp user ${uuid} permission set ${permission} true`);
    // Plugwright's server matcher reads the raw, possibly colored Paper console.
    const granted = ['Set ', permission.replaceAll('.', '\\.'), ' to ', 'true', ' for ', player.username].join(ansi);
    await expect(server).toHaveReceivedMessage(new RegExp(granted, 'i'));
  }

  const openPig = () => {
    player.chat('/mount view pig');
    return player.gui({ title: /Скорен/ });
  };
  let gui = await openPig();
  const favoriteSince = player.getMessageBufferIndex();
  await named(gui, 'Выбрать любимым').click();
  await expect(player).toHaveReceivedMessage('Любимый маунт выбран: Скорен.', { since: favoriteSince });
  await named(gui, 'Получить свисток').click();

  const equipWhistle = async () => {
    await waitUntil(() => named(gui, 'Свисток уже получен').displayName(), {
      signal, message: 'The mount page did not show the whistle in the player inventory',
    });
    await player.bot.closeWindow(player.bot.currentWindow);
    await expect(player).toContainItem('goat_horn', { count: 1 });
    await player.bot.equip(player.bot.inventory.items().find(item => item.name === 'goat_horn'), 'hand');
  };
  await equipWhistle();

  const observer = (await createPlayer()).bot;
  const mounts = new Map();
  const gone = new Set();
  const onPassengers = ({ entityId, passengers }) => {
    if (observer.entities[entityId]?.name === 'pig' && (mounts.has(entityId) || passengers.includes(player.bot.entity?.id))) {
      mounts.set(entityId, passengers);
    }
  };
  const onGone = entity => gone.add(entity.id);
  observer._client.on('set_passengers', onPassengers);
  observer.on('entityGone', onGone);

  const rider = player.bot;
  let dismountHint = false;
  const onActionBar = ({ text }) => { dismountHint ||= plain(unwrap(text)).includes('Ещё раз Shift — спешиться'); };
  rider._client.on('action_bar', onActionBar);
  try {
    rider.activateItem();
    await waitUntil(() => mounts.size === 1, { signal, message: 'The whistle did not put the player on a native pig' });
    const [firstMount] = mounts.keys();
    // The bundled configuration keeps a two-second cooldown between summons.
    const nextSummonAt = performance.now() + 2000;
    rider.deactivateItem();
    const alreadyRidingSince = player.getMessageBufferIndex();
    rider.activateItem();
    await expect(player).toHaveReceivedMessage('Вы уже используете маунта.', { since: alreadyRidingSince });
    rider.deactivateItem();
    assert.deepEqual([...mounts], [[firstMount, [rider.entity.id]]], 'A second use changed the active ride');

    rider.setControlState('sneak', true);
    await waitUntil(() => dismountHint, { signal, interval: 10, message: 'A single Shift did not show the dismount hint' });
    assert.ok(observer.entities[firstMount], 'A single Shift removed the pig');
    rider.setControlState('sneak', false);
    rider.setControlState('sneak', true);
    rider.setControlState('sneak', false);
    await waitUntil(() => gone.has(firstMount), { signal, message: 'Double Shift did not dismiss the ridden pig' });

    await player.rejoin();
    assert.equal(player.bot._client.uuid, uuid);
    gui = await openPig();
    await waitUntil(() => named(gui, 'Любимый маунт').displayName(), {
      signal, message: 'The selected favorite did not survive rejoining',
    });
    await equipWhistle();
    await waitUntil(() => performance.now() >= nextSummonAt, { signal });
    player.bot.activateItem();
    await waitUntil(() => [...mounts].some(([id, passengers]) => id !== firstMount && passengers.includes(player.bot.entity.id)), {
      signal, message: 'The retained whistle did not summon and mount a fresh pig after rejoining',
    });
    player.bot.deactivateItem();
  } finally {
    rider._client.off('action_bar', onActionBar);
    observer._client.off('set_passengers', onPassengers);
    observer.off('entityGone', onGone);
  }
});
