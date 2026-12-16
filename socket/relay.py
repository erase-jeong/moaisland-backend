"""WebSocket invalidations only. No room subscriptions or message bodies."""
import asyncio
import hashlib
import os
from collections import defaultdict
from http.cookies import SimpleCookie

import psycopg
from websockets.asyncio.server import serve, broadcast

clients = defaultdict(set)
origin = os.environ['WEB_ORIGIN']

async def connect():
    return await psycopg.AsyncConnection.connect(host='db', dbname='moa', user='moa_signal',
        password=os.environ['SIGNAL_PASSWORD'], autocommit=True, connect_timeout=5)

async def main():
    # Restart on database disconnect so clients immediately switch to HTTP fallback.
    async with await connect() as bus, await connect() as auth:
        await bus.execute('LISTEN moa_talk')

        async def handle(ws):
            cookie = SimpleCookie(ws.request.headers.get('Cookie','')).get('moa_device')
            if not cookie or ws.request.path != '/api/family/ws-chat':
                return await ws.close(1008)
            key = hashlib.sha256(cookie.value.encode()).hexdigest()
            cur = await auth.execute('SELECT 1 FROM moa_signal_devices WHERE key=%s', (key,))
            if not await cur.fetchone():
                return await ws.close(1008)
            clients[key].add(ws)
            try:
                await ws.send('ready')
                async for _ in ws:
                    await ws.close(1008)
            finally:
                clients[key].discard(ws)
                if not clients[key]:
                    del clients[key]

        async with serve(handle,'0.0.0.0',8182,origins=[origin],max_size=128,
                         compression=None,ping_interval=20,ping_timeout=10):
            print('Listening on 8182')
            async for event in bus.notifies():
                kind, _, key = event.payload.partition(':')
                if kind in ('family','friends') and key in clients:
                    broadcast(clients[key],kind)

asyncio.run(main())
