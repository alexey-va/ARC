import assert from 'node:assert/strict';
import { test, waitUntil } from '@drownek/plugwright';
import { observeNativeDialog, plain, unwrap } from './native-dialog.js';

const sections = [
  'design', 'alignment', 'tables', 'dividers', 'text', 'hover', 'items', 'inputs', 'input-options',
  'actions', 'template', 'custom', 'callbacks', 'notice', 'confirmation', 'list', 'links',
  'layout', 'scroll', 'lifecycle', 'limits',
];

function runCommand(button) {
  assert.equal(button?.action?.type, 'minecraft:run_command', plain(button?.label));
  return button.action.command;
}

// Missing captions fall back to their lookup key, including inside hovers, items and nested dialogs.
function checkCaptions(value, command) {
  if (typeof value === 'string') {
    assert.doesNotMatch(value.trim(), /^(?:[a-z][a-z0-9-]*\.[a-z0-9.-]+|intro|(?:back|close|submit|yes|no)(?:-tip)?)$/,
      `${command}: ${value}`);
  } else if (value && typeof value === 'object') {
    for (const [key, child] of Object.entries(value)) {
      if (key !== 'translate' && key !== 'keybind') checkCaptions(child, command);
    }
  }
}

test('each gallery shortcut opens a distinct screen with translated controls', async ({ player, signal }) => {
  await player.makeOp();
  const native = observeNativeDialog(player, signal);
  try {
    const root = await native.command('/arc dialogdemo');
    const shortcuts = root.actions.map(runCommand);
    for (const section of sections) assert.ok(shortcuts.includes(`/arc dialogdemo ${section}`), section);
    checkCaptions(root, '/arc dialogdemo');
    const titles = new Set([plain(root.title)]);
    for (const { label, tooltip, action } of root.actions) {
      assert.match(action.command, /^\/arc dialogdemo [a-z-]+$/);
      for (const caption of [label, tooltip]) assert.ok(plain(caption).trim(), action.command);
      const screen = await native.command(action.command);
      const title = plain(screen.title).trim();
      assert.ok(title && !titles.has(title), `${action.command} repeated or omitted its title: ${title}`);
      titles.add(title);
      checkCaptions(screen, action.command);
    }
  } finally { native.close(); }
});

test('the native form returns the submitted text, toggle, option and slider and reopens from Back', async ({ player, signal }) => {
  await player.makeOp();
  const native = observeNativeDialog(player, signal);
  try {
    const root = await native.command('/arc dialogdemo');
    const shortcut = root.actions.find(button => button.action?.command === '/arc dialogdemo inputs');
    assert.ok(shortcut, 'No route to the input gallery');
    const form = await native.command(runCommand(shortcut));
    const inputs = { name: '<green>Мята</green>', notes: 'Первая\nЕщё одна', enabled: false, choice: 'explore', amount: 70 };
    assert.deepEqual(form.inputs.map(input => input.key).sort(), Object.keys(inputs).sort());
    // A raw custom-click packet can contain values that the actual client cannot select.
    const fields = Object.fromEntries(form.inputs.map(input => [input.key, input]));
    for (const key of ['name', 'notes']) {
      assert.equal(fields[key].type, 'minecraft:text');
      if (fields[key].max_length != null) assert.ok(inputs[key].length <= fields[key].max_length, key);
    }
    assert.ok(fields.notes.multiline && inputs.notes.split('\n').length <= fields.notes.multiline.max_lines);
    assert.equal(fields.enabled.type, 'minecraft:boolean');
    assert.equal(fields.enabled.initial, 1);
    assert.equal(fields.choice.type, 'minecraft:single_option');
    assert.ok(fields.choice.options.some(option => option.id === inputs.choice && !option.initial));
    const { type, start, end, step, initial } = fields.amount;
    assert.equal(type, 'minecraft:number_range');
    assert.equal(initial, 25);
    assert.ok(start <= inputs.amount && inputs.amount <= end && step > 0 && (inputs.amount - start) % step === 0);
    assert.equal(native.action(/Показать ответ/)?.action?.type, 'minecraft:dynamic/custom');
    const response = await native.click(/Показать ответ/, 'No response to the submitted form', inputs);
    checkCaptions(response, 'form response');
    assert.match(plain(response.title), /Ответ/);
    assert.deepEqual(native.bodyText().split('\n\n').sort(), [
      'amount: 70.0', 'choice: explore', 'enabled: false', 'name: <green>Мята</green>', 'notes: Первая\nЕщё одна',
    ]);
    const back = native.action(/Назад/);
    assert.equal(runCommand(back), '/arc dialogdemo inputs');
    const reopened = await native.command(back.action.command);
    assert.equal(plain(reopened.title), plain(form.title));
    assert.deepEqual(reopened.inputs, form.inputs);
  } finally { native.close(); }
});

// NBT uses Java modified UTF-8: supplementary glyphs are two encoded UTF-16
// surrogates. The pinned prismarine-nbt decoder reads ordinary UTF-8 and loses
// them, so verify the actual wire bytes instead of accepting replacement text.
function nbtGlyph(codePoint) {
  const text = String.fromCodePoint(codePoint);
  return Buffer.from([text.charCodeAt(0), text.charCodeAt(1)].flatMap(unit => [
    0xe0 | (unit >> 12), 0x80 | ((unit >> 6) & 0x3f), 0x80 | (unit & 0x3f),
  ]));
}
const spacingGlyphs = Array.from({ length: 10 }, (_, index) => nbtGlyph(0xf0f01 + index));

test('table and divider gallery sends all specimens with pack spacing and working page/back commands', async ({ player, signal }) => {
  await player.makeOp();
  let dialog;
  let wireDialog;
  const observe = packet => { dialog = unwrap(packet.dialog?.data ?? packet.dialog ?? packet); };
  const observeWire = buffer => { wireDialog = buffer; };
  player.bot._client.on('show_dialog', observe);
  player.bot._client.on('raw.show_dialog', observeWire);
  async function open(command) {
    dialog = undefined;
    wireDialog = undefined;
    player.chat(command);
    await waitUntil(() => !!dialog?.body && !!wireDialog, { signal, timeout: 15000, message: `No native dialog for ${command}` });
  }
  try {
    await open('/arc dialogdemo');
    for (const [family, pageCount, perPage, prefix] of [['tables', 6, 3, 'Т'], ['dividers', 3, 6, 'Р']]) {
      await open(runCommand(dialog.actions.find(button => button.action?.command === `/arc dialogdemo ${family}`)));
      for (let page = 0; page < pageCount; page++) {
        const contents = dialog.body.map(body => plain(body.contents)).join('\n');
        for (let specimen = page * perPage + 1; specimen <= (page + 1) * perPage; specimen++) {
          assert.ok(contents.includes(`${prefix}${String(specimen).padStart(2, '0')} ·`));
        }
        assert.ok(spacingGlyphs.some(glyph => wireDialog.includes(glyph)),
          'Native dialog packet must contain a resource-pack spacing glyph');
        assert.ok(!contents.includes('Ресурспак ещё не загружен'));
        assert.equal(dialog.actions.length, pageCount);
        checkCaptions(dialog, `${family} page ${page + 1}`);
        assert.equal(runCommand(dialog.exit_action), '/arc dialogdemo root');
        if (page + 1 < pageCount) {
          const next = dialog.actions.find(button => button.action?.command === `/arc dialogdemo ${family}-${page + 2}`);
          await open(runCommand(next));
        }
      }
      await open(dialog.exit_action.action.command);
      assert.ok(plain(dialog.title).includes('витрина'));
    }
  } finally {
    player.bot._client.off('show_dialog', observe);
    player.bot._client.off('raw.show_dialog', observeWire);
  }
});
