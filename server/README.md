# pacenote-relay

A tiny WebSocket room relay for a two-player game. One phone creates a room and
gets a 5-character code, the other joins with that code, and the server passes
game frames between the two seats. It handles disconnect/reconnect (a dropped
seat stays reserved for two minutes) and knows nothing about the game itself.

- `GET /health` -> `ok`
- WebSocket endpoint: `/ws`
- Only dependency: [`ws`](https://github.com/websockets/ws). Plain ESM JavaScript, no build step.

## Run locally

Needs Node 20 or newer.

```sh
cd server
npm ci
npm start            # listens on 0.0.0.0:8080, or $PORT
```

The client then connects to `ws://<your-ip>:8080/ws`.

## Test

```sh
npm test
```

The tests start the real server on an ephemeral port and drive it with real
WebSocket clients.

## Deploy to Render (works from a phone browser)

The repo root contains `render.yaml`, a Render Blueprint for a free web service.

1. Sign in at <https://dashboard.render.com> and connect your GitHub account.
2. **New > Blueprint**, pick this repository, then **Apply**.
3. When the deploy finishes, the relay URL is `wss://<name>.onrender.com/ws`
   (`<name>` is the service name Render shows, `pacenote-relay` unless taken).

The free plan sleeps when idle, so the first connection after a quiet period
can take about a minute while the service wakes up.

## Options

`createRelay(options)` in `src/relay.js` accepts `resumeGraceMs`,
`seatTimeoutMs`, `pingIntervalMs`, `maxFramesPerSecond`, `idleRoomMs`,
`maxRooms` and `maxFrameBytes`; the tests use these to run in milliseconds.
