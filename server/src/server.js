import { createRelay } from './relay.js';

const port = Number(process.env.PORT) || 8080;

// Only counts are logged: never names, room codes or tokens.
let created = 0;
let closed = 0;
const relay = createRelay({
  onEvent(name) {
    if (name === 'room_created') created++;
    else if (name === 'room_closed') closed++;
    else return;
    console.log(`rooms created=${created} closed=${closed} live=${created - closed}`);
  },
});

const bound = await relay.listen(port, '0.0.0.0');
console.log(`pacenote-relay listening on 0.0.0.0:${bound.port} (ws path /ws)`);

for (const signal of ['SIGTERM', 'SIGINT']) {
  process.once(signal, () => {
    relay.close().finally(() => process.exit(0));
  });
}
