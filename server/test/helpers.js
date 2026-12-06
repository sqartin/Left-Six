import { WebSocket } from 'ws';
import { createRelay } from '../src/relay.js';

export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Starts a relay on an ephemeral port and closes it when the test ends. */
export async function start(t, options = {}) {
  const relay = createRelay(options);
  const { port } = await relay.listen(0, '127.0.0.1');
  t.after(() => relay.close());
  return { relay, port };
}

/** Polls until fn() is truthy or the timeout elapses. */
export async function until(fn, timeoutMs = 2000) {
  const end = Date.now() + timeoutMs;
  while (Date.now() < end) {
    if (fn()) return;
    await sleep(5);
  }
  throw new Error('condition not met in time');
}

/** A real WebSocket client with a message queue. */
export async function connect(port, wsOptions = {}, path = '/ws') {
  const ws = new WebSocket(`ws://127.0.0.1:${port}${path}`, wsOptions);
  const queue = [];
  const waiters = [];
  let closeCode = null;
  const closeWaiters = [];
  ws.on('message', (data, isBinary) => {
    const msg = isBinary ? data : data.toString('utf8');
    if (waiters.length) waiters.shift()(msg);
    else queue.push(msg);
  });
  ws.on('close', (code) => {
    closeCode = code;
    for (const w of closeWaiters.splice(0)) w(code);
  });
  await new Promise((resolve, reject) => {
    ws.once('open', resolve);
    ws.once('error', reject);
  });
  ws.on('error', () => {});

  const client = {
    ws,
    send: (text) => ws.send(text),
    ctl: (obj) => ws.send('@' + JSON.stringify(obj)),
    /** Next raw frame. */
    next(timeoutMs = 2000) {
      if (queue.length) return Promise.resolve(queue.shift());
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          const i = waiters.indexOf(waiter);
          if (i >= 0) waiters.splice(i, 1);
          reject(new Error('timed out waiting for a frame'));
        }, timeoutMs);
        const waiter = (msg) => {
          clearTimeout(timer);
          resolve(msg);
        };
        waiters.push(waiter);
      });
    },
    /** Next frame, which must be a control frame; returns the parsed object. */
    async nextCtl(timeoutMs) {
      const msg = await client.next(timeoutMs);
      if (typeof msg !== 'string' || !msg.startsWith('@')) {
        throw new Error(`expected control frame, got: ${msg}`);
      }
      return JSON.parse(msg.slice(1));
    },
    /** Asserts nothing arrives for ms. */
    async none(ms = 60) {
      await sleep(ms);
      if (queue.length) throw new Error(`unexpected frame: ${queue[0]}`);
    },
    /** Resolves with the close code. */
    closed(timeoutMs = 2000) {
      if (closeCode !== null) return Promise.resolve(closeCode);
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('socket did not close')), timeoutMs);
        closeWaiters.push((code) => {
          clearTimeout(timer);
          resolve(code);
        });
      });
    },
    isClosed: () => closeCode !== null,
    /** Abrupt drop, like a phone losing signal. */
    drop: () => ws.terminate(),
  };
  return client;
}

/** Creates a room; returns the client and the room reply. */
export async function createRoom(port, name = 'Ada', wsOptions) {
  const c = await connect(port, wsOptions);
  c.ctl({ t: 'create', v: 1, name });
  const room = await c.nextCtl();
  return { c, room };
}

/** Joins a room; returns the client and the room reply. */
export async function joinRoom(port, code, name = 'Bo') {
  const c = await connect(port);
  c.ctl({ t: 'join', v: 1, code, name });
  const room = await c.nextCtl();
  return { c, room };
}

/** Creates a room with both seats filled; drains the host's "joined" notice. */
export async function pair(port) {
  const a = await createRoom(port, 'Ada');
  const b = await joinRoom(port, a.room.code, 'Bo');
  await a.c.nextCtl();
  return { a: a.c, b: b.c, code: a.room.code, tokenA: a.room.token, tokenB: b.room.token };
}

/** Resumes a seat on a fresh socket. */
export async function resume(port, code, token) {
  const c = await connect(port);
  c.ctl({ t: 'resume', v: 1, code, token });
  const reply = await c.nextCtl();
  return { c, reply };
}
