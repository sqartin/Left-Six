// Test launcher: the real relay with short timeouts.
//   node relay-launcher.mjs <path to server/src/relay.js>
// env: PORT, RELAY_OPTS (JSON of createRelay options)
import { pathToFileURL } from 'node:url';

const { createRelay } = await import(pathToFileURL(process.argv[2]).href);
const relay = createRelay(JSON.parse(process.env.RELAY_OPTS || '{}'));
const bound = await relay.listen(Number(process.env.PORT) || 0, '127.0.0.1');
console.log(`listening ${bound.port}`);
for (const signal of ['SIGTERM', 'SIGINT']) {
  process.once(signal, () => relay.close().finally(() => process.exit(0)));
}
