#!/usr/bin/env python3
"""Waits for the test window on an RFB unix socket, clicks it and presses Escape."""
import socket
import struct
import sys
import time
import zlib

TARGET = (0x1E, 0x7A, 0x8C)
path, png_path, timeout = sys.argv[1], sys.argv[2], float(sys.argv[3])
deadline = time.time() + timeout


def read(sock, count):
    data = bytearray()
    while len(data) < count:
        chunk = sock.recv(count - len(data))
        if not chunk:
            raise EOFError("display closed")
        data += chunk
    return bytes(data)


def connect():
    while True:
        try:
            sock = socket.socket(socket.AF_UNIX)
            sock.settimeout(60)
            sock.connect(path)
            return sock
        except OSError:
            if time.time() > deadline:
                raise
            time.sleep(0.2)


def frame(sock, width, height):
    sock.sendall(struct.pack(">BBHHHH", 3, 0, 0, 0, width, height))
    pixels = bytearray(width * height * 4)
    while True:
        kind = read(sock, 1)[0]
        if kind == 0:
            _, count = struct.unpack(">BH", read(sock, 3))
            for _ in range(count):
                x, y, w, h, encoding = struct.unpack(">HHHHi", read(sock, 12))
                assert encoding == 0, encoding
                data = read(sock, w * h * 4)
                for row in range(h):
                    start = ((y + row) * width + x) * 4
                    pixels[start:start + w * 4] = data[row * w * 4:(row + 1) * w * 4]
            return pixels
        if kind == 3:
            _, length = struct.unpack(">3sI", read(sock, 7))
            read(sock, length)
        elif kind != 2:
            raise ValueError(kind)


def save_png(pixels, width, height):
    def chunk(tag, data):
        body = tag + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body))
    rgb = bytearray()
    for y in range(height):
        rgb.append(0)
        row = pixels[y * width * 4:(y + 1) * width * 4]
        line = bytearray(width * 3)
        line[0::3], line[1::3], line[2::3] = row[2::4], row[1::4], row[0::4]
        rgb += line
    with open(png_path, "wb") as out:
        out.write(b"\x89PNG\r\n\x1a\n")
        out.write(chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)))
        out.write(chunk(b"IDAT", zlib.compress(bytes(rgb), 6)) + chunk(b"IEND", b""))


sock = connect()
read(sock, 12)
sock.sendall(b"RFB 003.008\n")
types = read(sock, read(sock, 1)[0])
assert 1 in types, types
sock.sendall(b"\x01")
assert read(sock, 4) == b"\0\0\0\0"
sock.sendall(b"\x01")
width, height = struct.unpack(">HH", read(sock, 4))
read(sock, 16)
read(sock, struct.unpack(">I", read(sock, 4))[0])
sock.sendall(struct.pack(">B3xBBBBHHHBBB3x", 0, 32, 24, 0, 1, 255, 255, 255, 16, 8, 0))
sock.sendall(struct.pack(">BxHi", 2, 1, 0))

started = time.time()
needle = bytes((TARGET[2], TARGET[1], TARGET[0]))
while True:
    pixels = frame(sock, width, height)
    matches = pixels.count(needle)
    if matches > 50000:
        break
    if time.time() > deadline:
        save_png(pixels, width, height)
        sys.exit(f"test window did not appear ({matches} matching pixels)")
    time.sleep(0.25)
print(f"window visible after {time.time() - started:.1f}s, {matches} matching pixels")
save_png(pixels, width, height)

for buttons in (0, 1, 0):
    sock.sendall(struct.pack(">BBHH", 5, buttons, 300, 200))
    time.sleep(0.2)
for down in (1, 0):
    sock.sendall(struct.pack(">BBxxI", 4, down, 0xFF1B))
    time.sleep(0.1)
