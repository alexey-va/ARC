import assert from 'node:assert/strict';
import { test, expect, waitUntil } from '@drownek/plugwright';

test('ArcDungeons owns its services and reports native unavailability to an operator when EliteMobs is absent', async ({ player }) => {
  await player.makeOp();
  const bootstrapSince = player.getMessageBufferIndex();
  player.chat('/arc-dungeons-e2e-check');
  await expect(player).toHaveReceivedMessage(/ARC_DUNGEONS_E2E_READY/, { since: bootstrapSince });

  const reloadSince = player.getMessageBufferIndex();
  player.chat('/arc reload');
  await expect(player).toHaveReceivedMessage(/Перезагружено|reload.*(?:success|complete)/i, { since: reloadSince });
  const afterReload = player.getMessageBufferIndex();
  player.chat('/arc-dungeons-e2e-check');
  await expect(player).toHaveReceivedMessage(/ARC_DUNGEONS_E2E_READY/, { since: afterReload });

  // Keep OP: this Redis-disabled fixture cannot initialize ARC's non-OP glyph guard.
  // This verifies operator command routing, not ordinary-player chat acceptance.
  const unavailableSince = player.getMessageBufferIndex();
  player.chat('/dungeonstart');
  await expect(player).toHaveReceivedMessage(/Данжи сейчас недоступны\./, { since: unavailableSince });
});

test('lost loot stays on the ground through reload while ordinary drops can be picked up without SQL', async ({ player, server, signal }) => {
  await player.makeOp();
  const emeralds = () => player.bot.inventory.items()
    .filter(item => item.name === 'emerald').reduce((total, item) => total + item.count, 0);
  const atPlayer = command => server.execute(`minecraft:execute at ${player.username} run ${command}`);
  const control = 'minecraft:summon item ~ ~ ~ {Item:{id:"minecraft:emerald",count:1},PickupDelay:0s}';
  const marker = 'BukkitValues:{"arc:lost_loot_capture":1b}';
  const tagged = `Tags:["arc_held_loot"],Item:{id:"minecraft:emerald",count:3},${marker}`;
  const start = emeralds();

  // Set only the capture marker. Native pickup must stay enabled so the real
  // ArcCore listener, not a vanilla pickup delay, has to protect this stack.
  atPlayer(`minecraft:summon item ~ ~ ~ {${tagged},PickupDelay:0s}`);
  async function collectOrdinaryDrop(collected) {
    const since = player.getMessageBufferIndex();
    atPlayer(control);
    await waitUntil(() => emeralds() >= start + collected, {
      signal, timeout: 5000, message: 'A regular emerald could not be collected next to protected lost loot',
    });
    assert.equal(emeralds(), start + collected, 'The player picked up the protected stack');

    const ok = `protected-drop-${collected}`;
    const selector = `@e[type=item,distance=..2,nbt={${tagged}}]`;
    atPlayer(`minecraft:execute if entity ${selector} run minecraft:tellraw ${player.username} {"text":"${ok}"}`);
    await expect(player).toHaveReceivedMessage(ok, { since });
  }

  await collectOrdinaryDrop(1);
  const reloadSince = player.getMessageBufferIndex();
  player.chat('/arc reload');
  await expect(player).toHaveReceivedMessage(/Перезагружено|reload.*(?:success|complete)/i, { since: reloadSince });
  await collectOrdinaryDrop(2);

  const unavailableSince = player.getMessageBufferIndex();
  player.chat('/добыча');
  await expect(player).toHaveReceivedMessage(/Хранилище добычи временно недоступно\./, { since: unavailableSince });
  assert.equal(player.bot.currentWindow, null, 'An unavailable mailbox must not open');
});
