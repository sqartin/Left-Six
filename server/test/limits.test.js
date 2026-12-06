import test from 'node:test';
import assert from 'node:assert/strict';
import { start, connect, createRoom, joinRoom, pair, resume, sleep, until } from './helpers.js';

test('a socket that is not seated in time is closed with 4003', async (t) => {
  const { port, relay } = await start(t, { seatTimeoutMs: 80 });
  const t0 = Date.now();
  const c = await connect(port);
  c.ctl({ t: 'ping', n: 1 }); // pings do not count as being seated
  await c.nextCtl();
  assert.equal(await c.closed(), 4003);
  assert.ok(Date.now() - t0 >= 70);
  await until(() => relay.stats().sockets === 0);
});

test('seated sockets are not hit by the seat timeout', async (t) => {
  const { port } = await start(t, { seatTimeoutMs: 80 });
  const { a, b, code, tokenB } = await pair(port);
  await sleep(160);
  assert.equal(a.isClosed(), false);
  assert.equal(b.isClosed(), false);
  b.drop();
  await a.nextCtl();
  const b2 = await resume(port, code, tokenB);
  await sleep(160);
  assert.equal(b2.c.isClosed(), false);
  a.send('ok');
  assert.equal(await b2.c.next(), 'ok');
});

test('rate limit: exceeding maxFramesPerSecond closes 4004 and counts as unexpected', async (t) => {
  const { port } = await start(t, { maxFramesPerSecond: 20 });
  const { a, b, code, tokenA } = await pair(port);
  await sleep(1050); // start a fresh one-second window (create counted as a frame)
  for (let i = 0; i < 21; i++) a.send(`f${i}`);
  assert.equal(await a.closed(), 4004);
  for (let i = 0; i < 20; i++) assert.equal(await b.next(), `f${i}`);
  assert.deepEqual(await b.nextCtl(), { t: 'peer', state: 'lost' });
  await b.none();
  // The seat is still reserved.
  const a2 = await resume(port, code, tokenA);
  assert.equal(a2.reply.resumed, true);
});

test('rate limit: exactly maxFramesPerSecond is fine and the window resets', async (t) => {
  const { port } = await start(t, { maxFramesPerSecond: 20 });
  const { a, b } = await pair(port);
  await sleep(1050);
  for (let round = 0; round < 2; round++) {
    for (let i = 0; i < 20; i++) a.send(`r${round}f${i}`);
    for (let i = 0; i < 20; i++) assert.equal(await b.next(), `r${round}f${i}`);
    await sleep(1050);
  }
  assert.equal(a.isClosed(), false);
});

test('rate limit counts control frames and applies to unseated sockets', async (t) => {
  const { port } = await start(t, { maxFramesPerSecond: 5 });
  const c = await connect(port);
  for (let i = 0; i < 6; i++) c.ctl({ t: 'ping', n: i });
  assert.equal(await c.closed(), 4004);
});

test('idle rooms are deleted and online seats told closed/idle then closed 4002', async (t) => {
  const { port, relay } = await start(t, { idleRoomMs: 120 });
  const { a, b, code } = await pair(port);
  const t0 = Date.now();
  assert.deepEqual(await a.nextCtl(), { t: 'closed', reason: 'idle' });
  assert.deepEqual(await b.nextCtl(), { t: 'closed', reason: 'idle' });
  assert.ok(Date.now() - t0 >= 100);
  assert.equal(await a.closed(), 4002);
  assert.equal(await b.closed(), 4002);
  assert.equal(relay.stats().rooms, 0);
  const c = await connect(port);
  c.ctl({ t: 'join', v: 1, code, name: 'Cy' });
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'no_room' });
});

test('frame traffic keeps a room from going idle', async (t) => {
  const { port, relay } = await start(t, { idleRoomMs: 150 });
  const { a, b } = await pair(port);
  for (let i = 0; i < 8; i++) {
    await sleep(50);
    (i % 2 ? a : b).send(`tick${i}`);
    assert.equal(await (i % 2 ? b : a).next(), `tick${i}`);
  }
  assert.equal(relay.stats().rooms, 1);
  assert.deepEqual(await a.nextCtl(), { t: 'closed', reason: 'idle' });
  assert.equal(await b.closed(), 4002);
});

test('an idle room with an offline seat is deleted too', async (t) => {
  const { port, relay } = await start(t, { idleRoomMs: 120 });
  const { a, b, code, tokenB } = await pair(port);
  b.drop();
  assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'lost' });
  assert.deepEqual(await a.nextCtl(), { t: 'closed', reason: 'idle' });
  assert.equal(await a.closed(), 4002);
  assert.equal(relay.stats().rooms, 0);
  const c = await connect(port);
  c.ctl({ t: 'resume', v: 1, code, token: tokenB });
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'no_room' });
});

test('server pings: a client that never answers is terminated and its peer sees "lost"', async (t) => {
  const { port, relay } = await start(t, { pingIntervalMs: 60 });
  const a = await createRoom(port, 'Ada', { autoPong: false });
  let pingsSeen = 0;
  a.c.ws.on('ping', () => pingsSeen++);
  const b = await joinRoom(port, a.room.code, 'Bo');
  await a.c.nextCtl();
  const t0 = Date.now();
  assert.deepEqual(await b.c.nextCtl(), { t: 'peer', state: 'lost' });
  assert.equal(await a.c.closed(), 1006); // terminated, no close handshake
  assert.ok(pingsSeen >= 1, 'server must send protocol-level pings');
  assert.ok(Date.now() - t0 < 500);
  await until(() => relay.stats().sockets === 1);
  // The seat is reserved (unexpected close), and the healthy peer survives.
  const a2 = await resume(port, a.room.code, a.room.token);
  assert.equal(a2.reply.resumed, true);
  assert.deepEqual(await b.c.nextCtl(), { t: 'peer', state: 'back', name: 'Ada' });
});

test('server pings: clients that answer stay connected', async (t) => {
  const { port } = await start(t, { pingIntervalMs: 40 });
  const { a, b } = await pair(port);
  let pings = 0;
  a.ws.on('ping', () => pings++);
  await sleep(300);
  assert.ok(pings >= 3);
  assert.equal(a.isClosed(), false);
  assert.equal(b.isClosed(), false);
  a.send('alive');
  assert.equal(await b.next(), 'alive');
});

test('close() shuts everything down and resolves', async (t) => {
  const { port, relay } = await start(t);
  const { a, b } = await pair(port);
  await relay.close();
  await a.closed();
  await b.closed();
  assert.deepEqual(relay.stats(), { rooms: 0, sockets: 0 });
  await assert.rejects(fetch(`http://127.0.0.1:${port}/health`));
  await relay.close(); // idempotent
});
