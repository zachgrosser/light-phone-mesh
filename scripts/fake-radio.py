#!/usr/bin/env python3
"""A pretend Meshtastic radio for trying Mesh without hardware.

Speaks just enough of the TCP client API (port 4403): sends a small mesh on connect,
acknowledges messages, answers direct messages, traceroutes and admin requests, and
posts to the primary channel now and then. In Light's emulator, use 10.0.2.2 as the address.

    python3 scripts/fake-radio.py [port]
"""
import random
import socket
import struct
import sys
import threading
import time

ME = 0xDEAD0001
BROADCAST = 0xFFFFFFFF
TEXT, POSITION, NODEINFO, ROUTING, ADMIN, TELEMETRY, TRACEROUTE = 1, 3, 4, 5, 6, 67, 70


# Protobuf, by hand.
def varint(n):
    n &= (1 << 64) - 1
    out = bytearray()
    while n > 0x7F:
        out.append((n & 0x7F) | 0x80)
        n >>= 7
    out.append(n)
    return bytes(out)


def key(field, wire):
    return varint((field << 3) | wire)


def v(field, n):
    return key(field, 0) + varint(n)


def f32(field, n):
    return key(field, 5) + struct.pack("<I", n & 0xFFFFFFFF)


def flt(field, x):
    return key(field, 5) + struct.pack("<f", x)


def b(field, data):
    if isinstance(data, str):
        data = data.encode()
    return key(field, 2) + varint(len(data)) + data


def parse(data):
    fields, i = {}, 0
    while i < len(data):
        k, i = read_varint(data, i)
        field, wire = k >> 3, k & 7
        if wire == 0:
            val, i = read_varint(data, i)
        elif wire == 2:
            n, i = read_varint(data, i)
            val, i = data[i:i + n], i + n
        elif wire == 5:
            val, i = struct.unpack("<I", data[i:i + 4])[0], i + 4
        elif wire == 1:
            val, i = struct.unpack("<Q", data[i:i + 8])[0], i + 8
        else:
            raise ValueError("wire type %d" % wire)
        fields.setdefault(field, []).append(val)
    return fields


def read_varint(data, i):
    shift = result = 0
    while True:
        byte = data[i]
        i += 1
        result |= (byte & 0x7F) << shift
        if not byte & 0x80:
            return result, i
        shift += 7


def one(fields, n, default=0):
    return fields.get(n, [default])[-1]


NODES = [
    # num, long name, short name, hardware, lat, lon, battery, hops, snr
    (ME, "Base Camp", "BASE", 43, 47.6205, -122.3493, 101, 0, 0.0),
    (0xA1B2C3D4, "Ridge Relay", "RDGE", 9, 47.6420, -122.3200, 88, 0, 6.25),
    (0x0BADF00D, "Ann's T-Echo", "ANN", 7, 47.6062, -122.3321, 64, 1, -3.5),
    (0x5EA51DE5, "Kayak", "KYK", 71, 47.5900, -122.4000, 31, 2, -9.0),
    (0x00C0FFEE, "Trailhead", "TRL", 48, None, None, None, 3, -12.75),
]
names = {n[0]: n[1] for n in NODES}
owner = {"long": "Base Camp", "short": "BASE"}
radio = {"lora": v(1, 1) + v(2, 0) + v(7, 1) + v(8, 3) + v(9, 1), "device": v(1, 0)}


def user(num):
    node = next(n for n in NODES if n[0] == num)
    long_name = owner["long"] if num == ME else node[1]
    short_name = owner["short"] if num == ME else node[2]
    return b(1, "!%08x" % num) + b(2, long_name) + b(3, short_name) + v(5, node[3]) + b(8, bytes(32))


def position(num):
    node = next(n for n in NODES if n[0] == num)
    if node[4] is None:
        return b""
    return f32(1, int(node[4] * 1e7)) + f32(2, int(node[5] * 1e7)) + v(3, 40) + f32(4, int(time.time()))


def node_info(node, now):
    num, _, _, _, lat, _, battery, hops, snr = node
    out = v(1, num) + b(2, user(num))
    if lat is not None:
        out += b(3, position(num))
    if num != ME:
        out += flt(4, snr) + f32(5, now - random.randint(30, 4000)) + v(9, hops)
    if battery is not None:
        out += b(6, v(1, battery) + flt(2, 4.1) + flt(3, 12.5) + flt(4, 1.2) + v(5, 86400 * 2 + 3600))
    if num == 0x0BADF00D:
        out += v(10, 1)
    return out


def channel(index, role, settings=b""):
    return v(1, index) + b(2, settings) + v(3, role)


def packet(frm, to, port, payload, request_id=0, channel_index=0, hop_start=3, hop_limit=3, snr=5.0):
    data = v(1, port) + b(2, payload)
    if request_id:
        data += f32(6, request_id)
    return (f32(1, frm) + f32(2, to) + v(3, channel_index) + b(4, data) + f32(6, random.getrandbits(31) or 1)
            + f32(7, int(time.time())) + flt(8, snr) + v(9, hop_limit) + v(15, hop_start))


class Client:
    def __init__(self, sock):
        self.sock = sock
        self.lock = threading.Lock()
        self.alive = True

    def send(self, from_radio):
        frame = b"\x94\xc3" + struct.pack(">H", len(from_radio)) + from_radio
        with self.lock:
            try:
                self.sock.sendall(frame)
            except OSError:
                self.alive = False

    def send_packet(self, *args, **kwargs):
        self.send(b(2, packet(*args, **kwargs)))

    def later(self, seconds, fn):
        threading.Timer(seconds, lambda: self.alive and fn()).start()

    def sync(self, nonce):
        now = int(time.time())
        self.send(b(3, v(1, ME) + v(8, 3)))
        self.send(b(13, b(1, "2.7.15.fake") + v(4, 1) + v(9, 43) + v(3, 1)))
        for node in NODES:
            self.send(b(4, node_info(node, now)))
        self.send(b(10, channel(0, 1, b(2, b"\x01"))))
        self.send(b(10, channel(1, 2, b(2, bytes(range(32))) + b(3, "Friends"))))
        for i in range(2, 8):
            self.send(b(10, channel(i, 0)))
        self.send(b(5, b(1, radio["device"])))
        self.send(b(5, b(6, radio["lora"])))
        self.send(b(5, b(4, v(1, 1) + b(3, "CampWifi"))))
        self.send(v(7, nonce))
        print("synced")

    def handle(self, to_radio):
        fields = parse(to_radio)
        if 3 in fields:
            self.sync(one(fields, 3))
        elif 1 in fields:
            self.handle_packet(parse(one(fields, 1)))

    def handle_packet(self, p):
        to, pid, ch = one(p, 2), one(p, 6), one(p, 3)
        data = parse(one(p, 4, b""))
        port, payload = one(data, 1), one(data, 2, b"")
        if port == TEXT:
            text = payload.decode(errors="replace")
            print("text to %s on %d: %s" % ("everyone" if to == BROADCAST else names.get(to, hex(to)), ch, text))
            acker = ME if to == BROADCAST else to
            if to == 0x00C0FFEE:
                self.later(2, lambda: self.send_packet(ME, ME, ROUTING, v(3, 5), request_id=pid))
            else:
                self.later(1, lambda: self.send_packet(acker, ME, ROUTING, v(3, 0), request_id=pid))
            if to != BROADCAST:
                self.later(3, lambda: self.send_packet(to, ME, TEXT, ("Got it: " + text).encode()))
        elif port == TRACEROUTE:
            route = f32(1, 0xA1B2C3D4) + b(2, varint(24)) + b(4, varint(20) + varint(16)) + f32(3, 0xA1B2C3D4)
            if to == 0x0BADF00D:
                route = b(2, varint(18)) + b(4, varint(22))
            self.later(2, lambda: self.send_packet(to, ME, TRACEROUTE, route, request_id=pid))
        elif port == POSITION and to != ME:
            self.later(2, lambda: self.send_packet(to, ME, POSITION, position(to)))
        elif port == NODEINFO and to != ME:
            self.later(2, lambda: self.send_packet(to, ME, NODEINFO, user(to)))
        elif port == ADMIN:
            admin = parse(payload)
            passkey = b(101, b"fakekey!")
            if 3 in admin:
                self.later(0.2, lambda: self.send_packet(ME, ME, ADMIN, b(4, user(ME)) + passkey, request_id=pid))
            if 32 in admin:
                u = parse(one(admin, 32))
                owner["long"] = one(u, 2, owner["long"].encode()).decode()
                owner["short"] = one(u, 3, owner["short"].encode()).decode()
                print("owner now", owner)
            if 34 in admin:
                config = parse(one(admin, 34))
                if 6 in config:
                    radio["lora"] = one(config, 6)
                if 1 in config:
                    radio["device"] = one(config, 1)
            if 34 in admin or 97 in admin or 100 in admin:
                print("restarting")
                self.later(1, self.close)

    def chatter(self):
        lines = ["Anyone out on the ridge?", "Heading back now.", "Signal is great up here.", "Coffee at base in 10."]
        while self.alive:
            time.sleep(25)
            frm = random.choice([n[0] for n in NODES[1:]])
            self.send_packet(frm, BROADCAST, TEXT, random.choice(lines).encode(), hop_limit=random.randint(0, 3))
            self.send_packet(frm, BROADCAST, TELEMETRY, b(2, v(1, random.randint(20, 100)) + flt(2, 3.9)))

    def close(self):
        self.alive = False
        try:
            self.sock.close()
        except OSError:
            pass

    def run(self):
        threading.Thread(target=self.chatter, daemon=True).start()
        buf = b""
        while self.alive:
            try:
                chunk = self.sock.recv(1024)
            except OSError:
                break
            if not chunk:
                break
            buf += chunk
            while True:
                start = buf.find(b"\x94\xc3")
                if start < 0 or len(buf) < start + 4:
                    buf = buf[start:] if start >= 0 else b""
                    break
                length = struct.unpack(">H", buf[start + 2:start + 4])[0]
                if length > 512:
                    buf = buf[start + 2:]
                    continue
                if len(buf) < start + 4 + length:
                    break
                self.handle(buf[start + 4:start + 4 + length])
                buf = buf[start + 4 + length:]
        self.alive = False
        print("disconnected")


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 4403
    server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("127.0.0.1", port))
    server.listen(1)
    print("Fake radio on port %d. In the emulator, use 10.0.2.2%s" % (port, "" if port == 4403 else ":%d" % port))
    while True:
        sock, addr = server.accept()
        print("connected from", addr[0])
        threading.Thread(target=Client(sock).run, daemon=True).start()


if __name__ == "__main__":
    main()
