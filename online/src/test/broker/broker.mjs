// A local MQTT 3.1.1 broker over WebSocket for the online tests: aedes behind `ws`, on
// ws://127.0.0.1:$PORT/mqtt, like the public brokers' wss://host:port/mqtt.
//   node broker.mjs            env: PORT (0 = any), prints "listening <port>"
// GET /health answers "ok"; GET /drop cuts every client's connection without a goodbye (the
// way a broker shedding load does), so their Last Wills go out.
import http from 'node:http';
import { Aedes } from 'aedes';
import { WebSocketServer, createWebSocketStream } from 'ws';

const aedes = await Aedes.createBroker();
const sockets = new Set();

const server = http.createServer((req, res) => {
  if (req.url === '/health') return res.writeHead(200).end('ok');
  if (req.url === '/drop') {
    const n = sockets.size;
    for (const ws of sockets) ws.terminate();
    return res.writeHead(200).end(String(n));
  }
  res.writeHead(404).end();
});

// The public brokers want the "mqtt" subprotocol; so does this one, to catch a client without it.
const wss = new WebSocketServer({
  noServer: true,
  handleProtocols: (protocols) => (protocols.has('mqtt') ? 'mqtt' : false),
});
server.on('upgrade', (req, socket, head) => {
  const path = (req.url ?? '').split('?')[0];
  const protocols = (req.headers['sec-websocket-protocol'] ?? '').split(',').map((p) => p.trim());
  if (path !== '/mqtt' || !protocols.includes('mqtt')) {
    socket.end('HTTP/1.1 400 Bad Request\r\nConnection: close\r\nContent-Length: 0\r\n\r\n');
    return;
  }
  wss.handleUpgrade(req, socket, head, (ws) => {
    sockets.add(ws);
    ws.on('close', () => sockets.delete(ws));
    aedes.handle(createWebSocketStream(ws), req);
  });
});

server.listen(Number(process.env.PORT) || 0, '127.0.0.1', () => {
  console.log(`listening ${server.address().port}`);
});
for (const signal of ['SIGTERM', 'SIGINT']) {
  process.once(signal, () => {
    for (const ws of sockets) ws.terminate();
    aedes.close(() => server.close(() => process.exit(0)));
    setTimeout(() => process.exit(0), 500).unref();
  });
}
