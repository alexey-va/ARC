import { test as register } from '@drownek/plugwright';
export { expect, waitUntil, ServerWrapper } from '@drownek/plugwright';

// Paper 26.3 accepts one position per client tick. Mineflayer 4.39 writes
// movement without tick_end, including immediately after each teleport.
export function finishClientTicks(bot) {
  const client = bot._client;
  let pending = false;
  function finish() {
    pending = false;
    if (client.state === 'play' && !client.ended) client.write('tick_end', {});
  }
  function tick() {
    if (pending) finish(); // Catch-up ticks can share one timer callback.
    pending = true;
    queueMicrotask(() => { if (pending) finish(); });
  }
  // Mineflayer emits move synchronously after position, look or position_look.
  // A stationary frame instead completes in the microtask above.
  bot.on('physicsTick', tick);
  bot.on('move', finish);
  bot.once('end', () => {
    pending = false;
    bot.off('physicsTick', tick);
    bot.off('move', finish);
  });
  finish(); // The initial spawn teleport happened before Plugwright handed us the bot.
}

export function test(name, run) {
  register(name, async context => {
    finishClientTicks(context.player.bot);
    return run({
      ...context,
      createPlayer: async options => {
        const player = await context.createPlayer(options);
        finishClientTicks(player.bot);
        return player;
      },
    });
  });
}
