import assert from 'node:assert/strict';
import { test, waitUntil } from '@drownek/plugwright';
import { fixtureEndpoint, redis } from './redis-fixture.js';
import { plain, sendNativeClick, unwrap } from './native-dialog.js';

async function seed(endpoint, playerName) {
  const entry = (id, message) => ({ id, message, displayName: id, material: 'PAPER', rank: 'Для всех' });
  const catalog = { catalogId: 'catalog', schemaVersion: 1, revision: 'join-e2e', updatedAt: Date.now(),
    joinPrefix: '<green>● ', leavePrefix: '<red>◆ ',
    join: Array.from({ length: 13 }, (_, i) => entry(`join_${i}`, `%player_name% фраза ${i}`)),
    leave: [entry('leave_0', '%player_name% ушёл')] };
  const personal = { player: playerName, joinMessages: ['%player_name% legacy welcome'], leaveMessages: [],
    customJoinMessages: ['legacy welcome'], customLeaveMessages: [], timestamp: Date.now() };
  for (const [key, id, data] of [['arc.join_message_catalog', 'catalog', catalog], ['arc.join_messages', playerName, personal]]) {
    const stored = JSON.stringify(data);
    await redis(endpoint, 'HSET', key, id, stored);
    // RedisWire frames remote broadcasts with the publishing server name.
    const update = JSON.stringify({ type: 'UPDATE', id, data: stored });
    const listeners = await redis(endpoint, 'PUBLISH', `${key}_update`, `fixture<>#<>#<>${update}`);
    assert.ok(Number(listeners) > 0, `ARC did not subscribe to ${key}_update`);
  }
}

test('native join editor replaces and removes the full prefix and persists the selection', async ({ player, signal }) => {
  await player.makeOp();
  const endpoint = await fixtureEndpoint();
  const username = player.bot.username;
  await seed(endpoint, username);
  let dialog;
  const observe = packet => { dialog = unwrap(packet.dialog?.data ?? packet.dialog ?? packet); };
  player.bot._client.on('show_dialog', observe);
  const actions = () => [...(dialog?.actions ?? []), dialog?.exit_action].filter(Boolean);
  const button = key => actions().find(action => action.action?.id?.endsWith(`/${key}`));
  const ready = key => waitUntil(() => !!button(key), { signal, timeout: 15000, message: `Native dialog missing ${key}` });
  async function click(key, destination, input) {
    const action = button(key); assert.ok(action, `No ${key} action`);
    dialog = undefined;
    sendNativeClick(player, action.action.id, input === undefined ? {} : { message: input });
    await ready(destination);
  }
  try {
    player.chat('/menu');
    await ready('settings');
    await click('settings', 'settings_social');
    await click('settings_social', 'settings_join_messages');
    assert.equal(dialog.columns ?? 2, 2);
    assert.equal(plain(button('settings_join_messages').label), 'Фразы входа ›');
    await click('settings_join_messages', 'own_0');
    assert.equal(plain(dialog.title), 'Сообщения при входе');
    // The native codec omits columns when it equals the default (two).
    assert.equal(dialog.columns ?? 2, 2);
    assert.equal(actions().filter(a => /\/(own|phrase)_/.test(a.action?.id ?? '')).length, 12);
    assert.deepEqual(actions().filter(a => !/arc_history_exit|close/.test(a.action?.id ?? '')).slice(-4).map(a => a.action.id.split('/').pop()), ['custom', 'switch', 'previous', 'next']);
    assert.match(plain(button('own_0').label), /★ ✔ ● .*legacy welcome/);
    await click('previous', 'previous');
    assert.match(plain(dialog.body[1].contents), /2\/2/);
    await click('next', 'own_0');
    assert.match(plain(dialog.body[1].contents), /1\/2/);
    await click('custom', 'custom_0');
    await click('custom_0', 'edit');
    await click('edit', 'preview');
    assert.equal(dialog.inputs[0].initial, '<green>● %player_name% legacy welcome');
    for (const template of ['<gold>◆ %player_name% <gray>updated', '<aqua>%player_name% без точки']) {
      await click('preview', 'save', template);
      const shown = plain(dialog.body[0].contents);
      assert.ok(!shown.includes('●'), 'Network dot leaked into full preview');
      if (template.includes('◆')) assert.ok(shown.startsWith('◆ '));
      else assert.equal(shown, `${username} без точки`);
      await click('save', 'custom_0');
      const stored = JSON.parse(await redis(endpoint, 'HGET', 'arc.join_messages', username));
      assert.deepEqual(stored.customJoinMessages, [template]);
      assert.deepEqual(stored.joinMessages, [`<reset>${template}`]);
      await click('custom_0', 'edit');
      await click('edit', 'preview');
      assert.equal(dialog.inputs[0].initial, template);
    }
  } finally {
    player.bot._client.off('show_dialog', observe);
    await player.deOp();
  }
});
