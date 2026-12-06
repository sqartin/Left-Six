import test from 'node:test';
import assert from 'node:assert/strict';
import { WebSocket } from 'ws';
import { start } from './helpers.js';

test('GET /health returns 200 ok as text/plain', async (t) => {
  const { port } = await start(t);
  const res = await fetch(`http://127.0.0.1:${port}/health`);
  assert.equal(res.status, 200);
  assert.match(res.headers.get('content-type'), /^text\/plain/);
  assert.equal(await res.text(), 'ok');
});

test('GET / returns 200 plain text naming the service', async (t) => {
  const { port } = await start(t);
  const res = await fetch(`http://127.0.0.1:${port}/`);
  assert.equal(res.status, 200);
  assert.match(res.headers.get('content-type'), /^text\/plain/);
  assert.match(await res.text(), /relay/i);
});

test('other HTTP paths return 404', async (t) => {
  const { port } = await start(t);
  const res = await fetch(`http://127.0.0.1:${port}/nope`);
  assert.equal(res.status, 404);
});

test('WebSocket upgrade is refused on any path other than /ws', async (t) => {
  const { port, relay } = await start(t);
  for (const path of ['/', '/health', '/ws/extra', '/other']) {
    const ws = new WebSocket(`ws://127.0.0.1:${port}${path}`);
    const outcome = await new Promise((resolve) => {
      ws.once('open', () => resolve('open'));
      ws.once('error', (e) => resolve(e.message));
    });
    assert.match(outcome, /404/, `path ${path}`);
  }
  assert.equal(relay.stats().sockets, 0);
});

test('listen resolves with the bound port and stats start at zero', async (t) => {
  const { port, relay } = await start(t);
  assert.ok(Number.isInteger(port) && port > 0);
  assert.deepEqual(relay.stats(), { rooms: 0, sockets: 0 });
});
