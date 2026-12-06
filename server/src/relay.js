// Two-seat WebSocket room relay. It forwards opaque game frames between the
// two seats of a room and handles disconnect/reconnect. It knows nothing
// about the game being played.

import http from 'node:http';
import { randomBytes, randomInt, timingSafeEqual } from 'node:crypto';
import { WebSocketServer } from 'ws';

const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const CODE_LENGTH = 5;
const MAX_NAME_LENGTH = 16;
const PROTOCOL_VERSION = 1;
const AT = 0x40; // '@'

export const CLOSE = Object.freeze({
  NORMAL: 1000,
  BINARY: 1003,
  TOO_BIG: 1009,
  ERROR: 4000,
  REPLACED: 4001,
  ROOM_CLOSED: 4002,
  SEAT_TIMEOUT: 4003,
  RATE_LIMIT: 4004,
});

export const DEFAULTS = Object.freeze({
  resumeGraceMs: 120_000,
  seatTimeoutMs: 10_000,
  pingIntervalMs: 15_000,
  maxFramesPerSecond: 240,
  idleRoomMs: 30 * 60_000,
  maxRooms: 2000,
  maxFrameBytes: 8192,
});

function randomCode() {
  let code = '';
  for (let i = 0; i < CODE_LENGTH; i++) code += CODE_ALPHABET[randomInt(CODE_ALPHABET.length)];
  return code;
}

function cleanName(raw) {
  if (typeof raw !== 'string') return 'Player';
  const stripped = raw.replace(/\p{Cc}/gu, '').trim();
  const name = Array.from(stripped).slice(0, MAX_NAME_LENGTH).join('').trim();
  return name || 'Player';
}

function tokensEqual(a, b) {
  const x = Buffer.from(a, 'utf8');
  const y = Buffer.from(b, 'utf8');
  return x.length === y.length && timingSafeEqual(x, y);
}

/**
 * @param {object} [options] Any of DEFAULTS, plus:
 *   generateCode: () => string   candidate room code source (for tests)
 *   onEvent: (name) => void      'room_created' | 'room_closed' (for logging)
 */
export function createRelay(options = {}) {
  const cfg = { ...DEFAULTS, ...options };
  const generateCode = options.generateCode ?? randomCode;
  const onEvent = options.onEvent ?? (() => {});

  /** code -> { code, seats: [seat, seat|null], lastActivity, idleTimer } */
  const rooms = new Map();
  /** Every open socket's connection record. */
  const conns = new Set();
  let pingTimer = null;
  let closed = false;

  // ---- HTTP ---------------------------------------------------------------

  const server = http.createServer((req, res) => {
    const path = pathOf(req);
    const plain = { 'content-type': 'text/plain; charset=utf-8' };
    if (req.method === 'GET' && path === '/health') {
      res.writeHead(200, plain).end('ok');
    } else if (req.method === 'GET' && path === '/') {
      res.writeHead(200, plain).end('pacenote-relay: WebSocket room relay. Connect on /ws.\n');
    } else {
      res.writeHead(404, plain).end('not found');
    }
  });

  const wss = new WebSocketServer({ noServer: true, maxPayload: cfg.maxFrameBytes });

  server.on('upgrade', (req, socket, head) => {
    if (pathOf(req) !== '/ws') {
      socket.end('HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 0\r\n\r\n');
      return;
    }
    wss.handleUpgrade(req, socket, head, (ws) => accept(ws));
  });

  function pathOf(req) {
    const url = req.url ?? '';
    const q = url.indexOf('?');
    return q < 0 ? url : url.slice(0, q);
  }

  // ---- Sockets ------------------------------------------------------------

  function accept(ws) {
    const conn = {
      ws,
      room: null, // set while this socket holds a seat
      seat: -1,
      alive: true, // answered the last protocol ping
      done: false, // server has decided to close it; ignore further input
      windowStart: 0,
      windowCount: 0,
      seatTimer: null,
    };
    conns.add(conn);
    conn.seatTimer = setTimeout(() => {
      if (!conn.room) shut(conn, CLOSE.SEAT_TIMEOUT);
    }, cfg.seatTimeoutMs);

    ws.on('pong', () => {
      conn.alive = true;
    });
    // Protocol errors (oversize frame -> 1009, bad UTF-8 -> 1007) are closed
    // by ws itself; the 'close' event that follows does the cleanup.
    ws.on('error', () => {});
    ws.on('message', (data, isBinary) => onFrame(conn, data, isBinary));
    ws.on('close', () => {
      clearTimeout(conn.seatTimer);
      conns.delete(conn);
      seatLost(conn);
    });
  }

  function sendCtl(conn, obj) {
    if (conn && conn.ws.readyState === conn.ws.OPEN) conn.ws.send('@' + JSON.stringify(obj));
  }

  /**
   * Server-side close. If the socket still holds a seat this is an
   * *unexpected* close for that seat (reserved for the grace period); callers
   * that mean otherwise unseat the socket first.
   */
  function shut(conn, code) {
    if (conn.done) return;
    conn.done = true;
    clearTimeout(conn.seatTimer);
    seatLost(conn);
    conn.ws.close(code);
  }

  function fail(conn, reason) {
    sendCtl(conn, { t: 'error', reason });
    shut(conn, CLOSE.ERROR);
  }

  /** Detaches a socket from its seat without any notification. */
  function unseat(conn) {
    const room = conn.room;
    if (!room) return null;
    const seat = room.seats[conn.seat];
    if (seat && seat.conn === conn) seat.conn = null;
    conn.room = null;
    return room;
  }

  // ---- Frames -------------------------------------------------------------

  function onFrame(conn, data, isBinary) {
    if (conn.done) return;
    if (isBinary) return shut(conn, CLOSE.BINARY);

    const now = Date.now();
    if (now - conn.windowStart >= 1000) {
      conn.windowStart = now;
      conn.windowCount = 0;
    }
    if (++conn.windowCount > cfg.maxFramesPerSecond) return shut(conn, CLOSE.RATE_LIMIT);

    if (conn.room) conn.room.lastActivity = now;

    if (data.length > 0 && data[0] === AT) return onControl(conn, data);

    // Game frame: relay verbatim to the other seat if it is connected.
    if (!conn.room) return;
    const other = conn.room.seats[1 - conn.seat];
    if (other?.conn && other.conn.ws.readyState === other.conn.ws.OPEN) {
      other.conn.ws.send(data, { binary: false });
    }
  }

  function onControl(conn, data) {
    let msg;
    try {
      msg = JSON.parse(data.toString('utf8').slice(1));
    } catch {
      return fail(conn, 'bad_request');
    }
    if (msg === null || typeof msg !== 'object' || Array.isArray(msg)) return fail(conn, 'bad_request');

    switch (msg.t) {
      case 'ping':
        if (typeof msg.n !== 'number') return fail(conn, 'bad_request');
        return sendCtl(conn, { t: 'pong', n: msg.n });
      case 'leave':
        return onLeave(conn);
      case 'create':
      case 'join':
      case 'resume':
        if (conn.room) return fail(conn, 'bad_request');
        if (msg.v !== PROTOCOL_VERSION) return fail(conn, 'bad_version');
        if (msg.t === 'create') return onCreate(conn, msg);
        if (msg.t === 'join') return onJoin(conn, msg);
        return onResume(conn, msg);
      default:
        return fail(conn, 'bad_request');
    }
  }

  function newSeat(name, conn) {
    return {
      name: cleanName(name),
      token: randomBytes(16).toString('hex'),
      conn,
      graceTimer: null,
      expired: false, // host grace ran out while seat 1 was still in its own grace
    };
  }

  function take(conn, room, index) {
    conn.room = room;
    conn.seat = index;
    clearTimeout(conn.seatTimer);
    room.seats[index].conn = conn;
    room.lastActivity = Date.now();
  }

  function roomReply(room, index, resumed) {
    const me = room.seats[index];
    const other = room.seats[1 - index];
    return {
      t: 'room',
      code: room.code,
      token: me.token,
      seat: index,
      resumed,
      peer: other ? { name: other.name, online: other.conn !== null } : null,
    };
  }

  function onCreate(conn, msg) {
    if (rooms.size >= cfg.maxRooms) return fail(conn, 'busy');
    let code;
    do {
      code = generateCode();
    } while (rooms.has(code));
    const room = { code, seats: [newSeat(msg.name, null), null], lastActivity: Date.now(), idleTimer: null };
    rooms.set(code, room);
    armIdle(room, cfg.idleRoomMs);
    take(conn, room, 0);
    onEvent('room_created');
    sendCtl(conn, roomReply(room, 0, false));
  }

  function onJoin(conn, msg) {
    if (typeof msg.code !== 'string') return fail(conn, 'bad_request');
    const room = rooms.get(msg.code.trim().toUpperCase());
    if (!room) return fail(conn, 'no_room');
    if (room.seats[1]) return fail(conn, 'room_full');
    room.seats[1] = newSeat(msg.name, null);
    take(conn, room, 1);
    sendCtl(conn, roomReply(room, 1, false));
    sendCtl(room.seats[0].conn, { t: 'peer', state: 'joined', name: room.seats[1].name });
  }

  function onResume(conn, msg) {
    if (typeof msg.code !== 'string' || typeof msg.token !== 'string') return fail(conn, 'bad_request');
    const room = rooms.get(msg.code.trim().toUpperCase());
    if (!room) return fail(conn, 'no_room');
    const index = room.seats.findIndex((s) => s && tokensEqual(s.token, msg.token));
    if (index < 0) return fail(conn, 'bad_token');
    const seat = room.seats[index];

    // The host's grace already ran out and the room was only being kept until
    // seat 1's grace ended: for seat 1 the room is gone.
    if (index === 1 && room.seats[0].expired) {
      deleteRoom(room);
      return fail(conn, 'no_room');
    }

    clearTimeout(seat.graceTimer);
    seat.graceTimer = null;
    seat.expired = false;
    if (seat.conn) {
      // Half-open connection: replace the old socket, no "lost".
      const old = seat.conn;
      unseat(old);
      shut(old, CLOSE.REPLACED);
    }
    take(conn, room, index);
    sendCtl(conn, roomReply(room, index, true));
    sendCtl(room.seats[1 - index]?.conn, { t: 'peer', state: 'back', name: seat.name });
  }

  function onLeave(conn) {
    const room = conn.room;
    const index = conn.seat;
    unseat(conn);
    if (room) seatLeft(room, index);
    shut(conn, CLOSE.NORMAL);
  }

  // ---- Seat / room lifecycle ----------------------------------------------

  /** The socket went away without a leave: reserve its seat for the grace period. */
  function seatLost(conn) {
    const index = conn.seat;
    const room = unseat(conn);
    if (!room) return;
    const seat = room.seats[index];
    seat.graceTimer = setTimeout(() => {
      seat.graceTimer = null;
      graceExpired(room, index);
    }, cfg.resumeGraceMs);
    sendCtl(room.seats[1 - index]?.conn, { t: 'peer', state: 'lost' });
  }

  function graceExpired(room, index) {
    const other = room.seats[1 - index];
    if (index === 0 && other && !other.conn) {
      // Both seats offline: the room lives until the later grace expires.
      room.seats[0].expired = true;
      return;
    }
    seatLeft(room, index);
    if (index === 1 && room.seats[0].expired) deleteRoom(room);
  }

  /** The seat is given up for good (intentional leave or grace expiry). */
  function seatLeft(room, index) {
    if (index === 0) {
      const guest = room.seats[1]?.conn;
      deleteRoom(room);
      if (guest) {
        sendCtl(guest, { t: 'closed', reason: 'host_left' });
        shut(guest, CLOSE.ROOM_CLOSED);
      }
    } else {
      clearTimeout(room.seats[1].graceTimer);
      room.seats[1] = null;
      sendCtl(room.seats[0].conn, { t: 'peer', state: 'gone' });
    }
  }

  /** Removes the room and detaches any seated sockets (without closing them). */
  function deleteRoom(room) {
    if (rooms.get(room.code) !== room) return;
    rooms.delete(room.code);
    clearTimeout(room.idleTimer);
    for (const seat of room.seats) {
      if (!seat) continue;
      clearTimeout(seat.graceTimer);
      if (seat.conn) unseat(seat.conn);
    }
    onEvent('room_closed');
  }

  function armIdle(room, delay) {
    room.idleTimer = setTimeout(() => {
      const quietFor = Date.now() - room.lastActivity;
      if (quietFor < cfg.idleRoomMs) return armIdle(room, cfg.idleRoomMs - quietFor);
      const online = room.seats.map((s) => s?.conn).filter(Boolean);
      deleteRoom(room);
      for (const conn of online) {
        sendCtl(conn, { t: 'closed', reason: 'idle' });
        shut(conn, CLOSE.ROOM_CLOSED);
      }
    }, delay);
  }

  // ---- Liveness -----------------------------------------------------------

  function pingAll() {
    for (const conn of conns) {
      if (!conn.alive) {
        // Missed a pong for a full interval: an unexpected close.
        conn.done = true;
        seatLost(conn);
        conn.ws.terminate();
        continue;
      }
      conn.alive = false;
      if (conn.ws.readyState === conn.ws.OPEN) conn.ws.ping();
    }
  }

  // ---- Public API ---------------------------------------------------------

  return {
    listen(port = 0, host) {
      return new Promise((resolve, reject) => {
        server.once('error', reject);
        server.listen(port, host, () => {
          server.off('error', reject);
          pingTimer = setInterval(pingAll, cfg.pingIntervalMs);
          resolve({ port: server.address().port });
        });
      });
    },

    close() {
      if (closed) return Promise.resolve();
      closed = true;
      clearInterval(pingTimer);
      for (const room of [...rooms.values()]) deleteRoom(room);
      for (const conn of conns) {
        conn.done = true;
        clearTimeout(conn.seatTimer);
        conn.ws.terminate();
      }
      conns.clear();
      wss.close();
      return new Promise((resolve) => {
        if (!server.listening) return resolve();
        server.close(() => resolve());
        server.closeAllConnections?.();
      });
    },

    stats() {
      return { rooms: rooms.size, sockets: conns.size };
    },
  };
}
