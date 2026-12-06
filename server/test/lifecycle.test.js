import test from 'node:test';
import assert from 'node:assert/strict';
import { start, connect, createRoom, joinRoom, pair, resume, sleep, until } from './helpers.js';

test('seat 1 leaving frees the seat, tells the host "gone" and closes the leaver 1000', async (t) => {
  const { port, relay } = await start(t);
  const { a, b, code, tokenB } = await pair(port);
  b.ctl({ t: 'leave' });
  assert.equal(await b.closed(), 1000);
  assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'gone' });
  await a.none(); // no "lost" follows the intentional leave
  assert.equal(relay.stats().rooms, 1);

  // The old token is dead.
  const stale = await connect(port);
  stale.ctl({ t: 'resume', v: 1, code, token: tokenB });
  assert.deepEqual(await stale.nextCtl(), { t: 'error', reason: 'bad_token' });

  // A new player may take the seat with the same code.
  const c = await joinRoom(port, code, 'Cy');
  assert.equal(c.room.seat, 1);
  assert.notEqual(c.room.token, tokenB);
  assert.deepEqual(c.room.peer, { name: 'Ada', online: true });
  assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'joined', name: 'Cy' });
  a.send('hi');
  assert.equal(await c.c.next(), 'hi');
  c.c.send('yo');
  assert.equal(await a.next(), 'yo');
});

test('host leaving deletes the room and closes seat 1 with host_left / 4002', async (t) => {
  const { port, relay } = await start(t);
  const { a, b, code, tokenB } = await pair(port);
  a.ctl({ t: 'leave' });
  assert.equal(await a.closed(), 1000);
  assert.deepEqual(await b.nextCtl(), { t: 'closed', reason: 'host_left' });
  assert.equal(await b.closed(), 4002);
  assert.equal(relay.stats().rooms, 0);

  const c = await connect(port);
  c.ctl({ t: 'join', v: 1, code, name: 'Cy' });
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'no_room' });
  const d = await connect(port);
  d.ctl({ t: 'resume', v: 1, code, token: tokenB });
  assert.deepEqual(await d.nextCtl(), { t: 'error', reason: 'no_room' });
});

test('host leaving alone deletes the room', async (t) => {
  const { port, relay } = await start(t);
  const a = await createRoom(port);
  a.c.ctl({ t: 'leave' });
  assert.equal(await a.c.closed(), 1000);
  assert.equal(relay.stats().rooms, 0);
});

test('leave from an unseated socket just closes it 1000', async (t) => {
  const { port } = await start(t);
  const c = await connect(port);
  c.ctl({ t: 'leave' });
  assert.equal(await c.closed(), 1000);
});

test('unexpected close: peer gets "lost", frames are dropped, resume restores the seat', async (t) => {
  const { port } = await start(t);
  const { a, b, code, tokenB } = await pair(port);
  b.drop();
  assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'lost' });

  // Frames sent while the peer is offline are dropped, not queued.
  a.send('dropped-1');
  a.send('dropped-2');
  a.ctl({ t: 'ping', n: 1 });
  await a.nextCtl();

  const b2 = await resume(port, code, tokenB);
  assert.deepEqual(b2.reply, {
    t: 'room',
    code,
    token: tokenB,
    seat: 1,
    resumed: true,
    peer: { name: 'Ada', online: true },
  });
  assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'back', name: 'Bo' });
  await b2.c.none();

  a.send('after');
  assert.equal(await b2.c.next(), 'after');
  b2.c.send('reply');
  assert.equal(await a.next(), 'reply');
});

test('a clean client close without leave is also treated as unexpected', async (t) => {
  const { port } = await start(t);
  const { a, b, code, tokenA } = await pair(port);
  a.ws.close(1000);
  assert.deepEqual(await b.nextCtl(), { t: 'peer', state: 'lost' });
  const a2 = await resume(port, code, tokenA);
  assert.equal(a2.reply.seat, 0);
  assert.equal(a2.reply.resumed, true);
  assert.deepEqual(a2.reply.peer, { name: 'Bo', online: true });
  assert.deepEqual(await b.nextCtl(), { t: 'peer', state: 'back', name: 'Ada' });
});

test('resume reports an offline peer and a missing peer', async (t) => {
  const { port } = await start(t);
  const { a, b, code, tokenA, tokenB } = await pair(port);
  a.drop();
  await b.nextCtl();
  b.drop();
  await sleep(30);
  const b2 = await resume(port, code, `  ${tokenB}`.trim());
  assert.deepEqual(b2.reply.peer, { name: 'Ada', online: false });
  const a2 = await resume(port, code.toLowerCase(), tokenA);
  assert.deepEqual(a2.reply.peer, { name: 'Bo', online: true });
  assert.deepEqual(await b2.c.nextCtl(), { t: 'peer', state: 'back', name: 'Ada' });

  const solo = await createRoom(port);
  solo.c.drop();
  await sleep(30);
  const solo2 = await resume(port, solo.room.code, solo.room.token);
  assert.equal(solo2.reply.peer, null);
  assert.equal(solo2.reply.seat, 0);
});

test('resume with a wrong token is rejected with bad_token and changes nothing', async (t) => {
  const { port } = await start(t);
  const { a, b, code, tokenB } = await pair(port);
  b.drop();
  await a.nextCtl();
  for (const token of ['f'.repeat(32), '', tokenB.slice(0, 31), tokenB.toUpperCase() + 'x']) {
    const c = await connect(port);
    c.ctl({ t: 'resume', v: 1, code, token });
    assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'bad_token' });
    assert.equal(await c.closed(), 4000);
  }
  await a.none();
  const b2 = await resume(port, code, tokenB);
  assert.equal(b2.reply.resumed, true);
});

test('seat 1 stays reserved during grace: joins get room_full', async (t) => {
  const { port } = await start(t);
  const { a, b, code } = await pair(port);
  b.drop();
  await a.nextCtl();
  const c = await connect(port);
  c.ctl({ t: 'join', v: 1, code, name: 'Cy' });
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'room_full' });
  assert.equal(await c.closed(), 4000);
});

test('half-open: resume replaces a live socket, closing the old one 4001 without "lost"', async (t) => {
  const { port, relay } = await start(t);
  const { a, b, code, tokenA } = await pair(port);
  const a2 = await resume(port, code, tokenA);
  assert.deepEqual(a2.reply, {
    t: 'room',
    code,
    token: tokenA,
    seat: 0,
    resumed: true,
    peer: { name: 'Bo', online: true },
  });
  assert.equal(await a.closed(), 4001);
  assert.deepEqual(await b.nextCtl(), { t: 'peer', state: 'back', name: 'Ada' });
  await b.none(); // in particular no "lost" once the old socket finishes closing
  await until(() => relay.stats().sockets === 2);

  b.send('to-new');
  assert.equal(await a2.c.next(), 'to-new');
  a2.c.send('from-new');
  assert.equal(await b.next(), 'from-new');
  await b.none();
});

test('grace expiry for seat 1 acts like a leave: host gets "gone", seat is free', async (t) => {
  const { port, relay } = await start(t, { resumeGraceMs: 80 });
  const { a, b, code, tokenB } = await pair(port);
  const t0 = Date.now();
  b.drop();
  assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'lost' });
  assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'gone' });
  assert.ok(Date.now() - t0 >= 70, 'gone must not arrive before the grace period');
  assert.equal(relay.stats().rooms, 1);

  const stale = await connect(port);
  stale.ctl({ t: 'resume', v: 1, code, token: tokenB });
  assert.deepEqual(await stale.nextCtl(), { t: 'error', reason: 'bad_token' });

  const c = await joinRoom(port, code, 'Cy');
  assert.equal(c.room.seat, 1);
  assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'joined', name: 'Cy' });
});

test('grace expiry for seat 0 acts like the host leaving: room closed, seat 1 gets 4002', async (t) => {
  const { port, relay } = await start(t, { resumeGraceMs: 80 });
  const { a, b, code, tokenA } = await pair(port);
  const t0 = Date.now();
  a.drop();
  assert.deepEqual(await b.nextCtl(), { t: 'peer', state: 'lost' });
  assert.deepEqual(await b.nextCtl(), { t: 'closed', reason: 'host_left' });
  assert.ok(Date.now() - t0 >= 70);
  assert.equal(await b.closed(), 4002);
  assert.equal(relay.stats().rooms, 0);
  const c = await connect(port);
  c.ctl({ t: 'resume', v: 1, code, token: tokenA });
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'no_room' });
});

test('resuming within grace cancels the expiry', async (t) => {
  const { port, relay } = await start(t, { resumeGraceMs: 100 });
  const { a, b, code, tokenA, tokenB } = await pair(port);
  b.drop();
  await a.nextCtl();
  const b2 = await resume(port, code, tokenB);
  await a.nextCtl(); // back
  a.drop();
  await b2.c.nextCtl(); // lost
  const a2 = await resume(port, code, tokenA);
  await b2.c.nextCtl(); // back
  await sleep(180);
  await a2.c.none(0);
  await b2.c.none(0);
  assert.equal(relay.stats().rooms, 1);
  a2.c.send('still here');
  assert.equal(await b2.c.next(), 'still here');
});

test('a lone host whose grace expires takes the room with it', async (t) => {
  const { port, relay } = await start(t, { resumeGraceMs: 60 });
  const a = await createRoom(port);
  a.c.drop();
  await sleep(20);
  assert.equal(relay.stats().rooms, 1);
  await until(() => relay.stats().rooms === 0);
});

test('both offline, host first: room survives until the later grace expires', async (t) => {
  const { port, relay } = await start(t, { resumeGraceMs: 300 });
  const { a, b } = await pair(port);
  a.drop();
  await b.nextCtl();
  await sleep(150);
  b.drop();
  await sleep(225); // host grace (300) has expired, seat 1 grace (450) has not
  assert.equal(relay.stats().rooms, 1);
  await sleep(200);
  assert.equal(relay.stats().rooms, 0);
});

test('both offline, seat 1 first: room survives until the later grace expires', async (t) => {
  const { port, relay } = await start(t, { resumeGraceMs: 300 });
  const { a, b } = await pair(port);
  b.drop();
  await a.nextCtl();
  await sleep(150);
  a.drop();
  await sleep(225);
  assert.equal(relay.stats().rooms, 1);
  await sleep(200);
  assert.equal(relay.stats().rooms, 0);
});

test('both offline: the host can still resume until the later grace expires', async (t) => {
  const { port, relay } = await start(t, { resumeGraceMs: 300 });
  const { a, b, code, tokenA, tokenB } = await pair(port);
  a.drop();
  await b.nextCtl();
  await sleep(150);
  b.drop();
  await sleep(225);
  const a2 = await resume(port, code, tokenA);
  assert.equal(a2.reply.resumed, true);
  assert.deepEqual(a2.reply.peer, { name: 'Bo', online: false });
  // Seat 1's own grace then expires normally.
  assert.deepEqual(await a2.c.nextCtl(), { t: 'peer', state: 'gone' });
  assert.equal(relay.stats().rooms, 1);
  const c = await connect(port);
  c.ctl({ t: 'resume', v: 1, code, token: tokenB });
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'bad_token' });
});

test('both offline: seat 1 resuming after the host grace expired finds no room', async (t) => {
  const { port, relay } = await start(t, { resumeGraceMs: 300 });
  const { a, b, code, tokenB } = await pair(port);
  a.drop();
  await b.nextCtl();
  await sleep(150);
  b.drop();
  await sleep(225);
  const c = await connect(port);
  c.ctl({ t: 'resume', v: 1, code, token: tokenB });
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'no_room' });
  assert.equal(await c.closed(), 4000);
  assert.equal(relay.stats().rooms, 0);
});

test('host leaving while seat 1 is offline deletes the room', async (t) => {
  const { port, relay } = await start(t);
  const { a, b, code, tokenB } = await pair(port);
  b.drop();
  await a.nextCtl();
  a.ctl({ t: 'leave' });
  assert.equal(await a.closed(), 1000);
  assert.equal(relay.stats().rooms, 0);
  const c = await connect(port);
  c.ctl({ t: 'resume', v: 1, code, token: tokenB });
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'no_room' });
});

test('joining while the host is offline reports the host as offline', async (t) => {
  const { port } = await start(t);
  const a = await createRoom(port, 'Ada');
  a.c.drop();
  await sleep(30);
  const b = await joinRoom(port, a.room.code, 'Bo');
  assert.deepEqual(b.room.peer, { name: 'Ada', online: false });
  b.c.send('into the void');
  const a2 = await resume(port, a.room.code, a.room.token);
  assert.deepEqual(a2.reply.peer, { name: 'Bo', online: true });
  await a2.c.none();
});
