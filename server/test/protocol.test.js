import test from 'node:test';
import assert from 'node:assert/strict';
import { start, connect, createRoom, joinRoom, pair, until } from './helpers.js';

const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

test('create replies with room, seat 0, a 32-hex token and no peer', async (t) => {
  const { port, relay } = await start(t);
  const { room } = await createRoom(port, 'Ada');
  assert.deepEqual(Object.keys(room), ['t', 'code', 'token', 'seat', 'resumed', 'peer']);
  assert.equal(room.t, 'room');
  assert.match(room.code, /^[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{5}$/);
  assert.match(room.token, /^[0-9a-f]{32}$/);
  assert.equal(room.seat, 0);
  assert.equal(room.resumed, false);
  assert.equal(room.peer, null);
  assert.deepEqual(relay.stats(), { rooms: 1, sockets: 1 });
});

test('join replies with seat 1 and peer info; host is told the peer joined', async (t) => {
  const { port } = await start(t);
  const a = await createRoom(port, 'Ada');
  const b = await joinRoom(port, a.room.code, 'Bo');
  assert.deepEqual(b.room, {
    t: 'room',
    code: a.room.code,
    token: b.room.token,
    seat: 1,
    resumed: false,
    peer: { name: 'Ada', online: true },
  });
  assert.match(b.room.token, /^[0-9a-f]{32}$/);
  assert.notEqual(b.room.token, a.room.token);
  assert.deepEqual(await a.c.nextCtl(), { t: 'peer', state: 'joined', name: 'Bo' });
});

test('join code is trimmed and case-insensitive', async (t) => {
  const { port } = await start(t);
  const a = await createRoom(port);
  const b = await joinRoom(port, `  ${a.room.code.toLowerCase()} \n`);
  assert.equal(b.room.t, 'room');
  assert.equal(b.room.code, a.room.code);
  assert.equal(b.room.seat, 1);
});

test('game frames are relayed verbatim in both directions', async (t) => {
  const { port } = await start(t);
  const { a, b } = await pair(port);
  const frames = ['hello', '{"x":1}', ' @not-control', '', 'ünïcödé ✓', 'x'.repeat(8192)];
  for (const f of frames) {
    a.send(f);
    assert.equal(await b.next(), f);
    b.send(f);
    assert.equal(await a.next(), f);
  }
});

test('game frames from a socket with no seat are ignored', async (t) => {
  const { port } = await start(t);
  const { a, b } = await pair(port);
  const stray = await connect(port);
  stray.send('stray frame');
  await a.none();
  await b.none();
  await stray.none(0);
  assert.equal(stray.isClosed(), false);
  stray.ctl({ t: 'ping', n: 1 });
  assert.deepEqual(await stray.nextCtl(), { t: 'pong', n: 1 });
});

test('ping is answered with pong carrying the same n, seated or not', async (t) => {
  const { port } = await start(t);
  const { a, b } = await pair(port);
  a.ctl({ t: 'ping', n: 123 });
  assert.deepEqual(await a.nextCtl(), { t: 'pong', n: 123 });
  await b.none();
  const c = await connect(port);
  c.ctl({ t: 'ping', n: 7 });
  assert.deepEqual(await c.nextCtl(), { t: 'pong', n: 7 });
});

async function expectError(c, reason) {
  assert.deepEqual(await c.nextCtl(), { t: 'error', reason });
  assert.equal(await c.closed(), 4000);
}

test('bad_version when v is not 1 on create, join and resume', async (t) => {
  const { port, relay } = await start(t);
  const a = await createRoom(port);
  const cases = [
    { t: 'create', v: 2, name: 'X' },
    { t: 'create', name: 'X' },
    { t: 'create', v: '1', name: 'X' },
    { t: 'join', v: 0, code: a.room.code, name: 'X' },
    { t: 'resume', v: 3, code: a.room.code, token: a.room.token },
  ];
  for (const msg of cases) {
    const c = await connect(port);
    c.ctl(msg);
    await expectError(c, 'bad_version');
  }
  assert.equal(relay.stats().rooms, 1);
});

test('no_room when joining or resuming an unknown code', async (t) => {
  const { port } = await start(t);
  const c = await connect(port);
  c.ctl({ t: 'join', v: 1, code: 'ZZZZZ', name: 'Bo' });
  await expectError(c, 'no_room');
  const d = await connect(port);
  d.ctl({ t: 'resume', v: 1, code: 'ZZZZZ', token: '0'.repeat(32) });
  await expectError(d, 'no_room');
});

test('room_full when seat 1 is taken', async (t) => {
  const { port } = await start(t);
  const { a, b, code } = await pair(port);
  const c = await connect(port);
  c.ctl({ t: 'join', v: 1, code, name: 'Cy' });
  await expectError(c, 'room_full');
  await a.none();
  await b.none(0);
});

test('bad_request for malformed JSON, non-object, unknown t and missing fields', async (t) => {
  const { port } = await start(t);
  const a = await createRoom(port);
  const raw = [
    '@',
    '@{not json',
    '@[1,2]',
    '@"str"',
    '@null',
    '@{"t":"nope"}',
    '@{"v":1}',
    '@{"t":"join","v":1,"name":"Bo"}',
    '@{"t":"join","v":1,"code":5,"name":"Bo"}',
    `@{"t":"resume","v":1,"code":"${a.room.code}"}`,
    '@{"t":"resume","v":1,"token":"abc"}',
    '@{"t":"ping"}',
    '@{"t":"ping","n":"x"}',
  ];
  for (const frame of raw) {
    const c = await connect(port);
    c.send(frame);
    assert.deepEqual(await c.nextCtl(), { t: 'error', reason: 'bad_request' }, frame);
    assert.equal(await c.closed(), 4000, frame);
  }
});

test('bad_request when an already-seated socket sends create, join or resume', async (t) => {
  const { port, relay } = await start(t);
  for (const make of [
    () => ({ t: 'create', v: 1, name: 'X' }),
    (p) => ({ t: 'join', v: 1, code: p.code, name: 'X' }),
    (p) => ({ t: 'resume', v: 1, code: p.code, token: p.tokenA }),
  ]) {
    const p = await pair(port);
    p.a.ctl(make(p));
    await expectError(p.a, 'bad_request');
    // The seat stays reserved: this is not an intentional leave.
    assert.deepEqual(await p.b.nextCtl(), { t: 'peer', state: 'lost' });
  }
  assert.equal(relay.stats().rooms, 3);
});

test('busy when the room limit is reached', async (t) => {
  const { port, relay } = await start(t, { maxRooms: 2 });
  const a = await createRoom(port);
  await createRoom(port);
  const c = await connect(port);
  c.ctl({ t: 'create', v: 1, name: 'X' });
  await expectError(c, 'busy');
  assert.equal(relay.stats().rooms, 2);
  // Freeing a room makes space again.
  a.c.ctl({ t: 'leave' });
  await a.c.closed();
  const d = await createRoom(port);
  assert.equal(d.room.t, 'room');
});

test('names are trimmed, stripped of control chars, capped at 16 and default to Player', async (t) => {
  const { port } = await start(t);
  const cases = [
    ['  Ada  ', 'Ada'],
    ['A\u0000d\u0007a\n\t\u007f\u0085', 'Ada'],
    ['x'.repeat(40), 'x'.repeat(16)],
    ['   ', 'Player'],
    ['', 'Player'],
    [undefined, 'Player'],
    [42, 'Player'],
    [null, 'Player'],
    ['\u0001\u0002', 'Player'],
    ['Zoë Ünï', 'Zoë Ünï'],
  ];
  for (const [given, expected] of cases) {
    const a = await connect(port);
    a.ctl({ t: 'create', v: 1, name: given });
    const room = await a.nextCtl();
    const b = await connect(port);
    b.ctl({ t: 'join', v: 1, code: room.code, name: given });
    const joined = await b.nextCtl();
    assert.equal(joined.peer.name, expected);
    assert.deepEqual(await a.nextCtl(), { t: 'peer', state: 'joined', name: expected });
  }
});

test('codes use the 32-char alphabet and are unique among live rooms', async (t) => {
  const { port, relay } = await start(t);
  const c = await connect(port);
  const codes = new Set();
  const tokens = new Set();
  const N = 150;
  const clients = await Promise.all(Array.from({ length: N }, () => createRoom(port)));
  for (const { room } of clients) {
    assert.equal(room.code.length, 5);
    for (const ch of room.code) assert.ok(ALPHABET.includes(ch), `bad char ${ch}`);
    codes.add(room.code);
    tokens.add(room.token);
  }
  assert.equal(codes.size, N);
  assert.equal(tokens.size, N);
  assert.equal(relay.stats().rooms, N);
  c.drop();
});

test('a colliding code is regenerated rather than reused', async (t) => {
  const sequence = ['AAAAA', 'AAAAA', 'AAAAA', 'BBBBB'];
  const { port } = await start(t, { generateCode: () => sequence.shift() });
  const a = await createRoom(port);
  const b = await createRoom(port);
  assert.equal(a.room.code, 'AAAAA');
  assert.equal(b.room.code, 'BBBBB');
  assert.equal(sequence.length, 0);
});

test('binary frames close the socket with 1003', async (t) => {
  const { port } = await start(t);
  const { a, b } = await pair(port);
  a.ws.send(Buffer.from([1, 2, 3]));
  assert.equal(await a.closed(), 1003);
  assert.deepEqual(await b.nextCtl(), { t: 'peer', state: 'lost' });
  const c = await connect(port);
  c.ws.send(Buffer.from('@{"t":"ping","n":1}'), { binary: true });
  assert.equal(await c.closed(), 1003);
});

test('frames over 8192 bytes close the socket with 1009', async (t) => {
  const { port } = await start(t);
  const { a, b } = await pair(port);
  a.send('x'.repeat(8193));
  assert.equal(await a.closed(), 1009);
  assert.deepEqual(await b.nextCtl(), { t: 'peer', state: 'lost' });
  // Bytes, not characters: 4097 two-byte chars is 8194 bytes.
  const c = await connect(port);
  c.send('é'.repeat(4097));
  assert.equal(await c.closed(), 1009);
});

test('stats counts sockets as they come and go', async (t) => {
  const { port, relay } = await start(t);
  const { a, b } = await pair(port);
  assert.deepEqual(relay.stats(), { rooms: 1, sockets: 2 });
  b.drop();
  await until(() => relay.stats().sockets === 1);
  a.drop();
  await until(() => relay.stats().sockets === 0);
  assert.equal(relay.stats().rooms, 1);
});
