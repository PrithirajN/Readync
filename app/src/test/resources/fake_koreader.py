#!/usr/bin/env python3
"""A stand-in for KOReader's calibre.koplugin/wireless.lua (the parts Readync uses), for tests:
finds "Calibre" by its UDP hello, connects, and answers as KOReader does, serving files from the
inbox folder with KOReader's own path check. Usage: fake_koreader.py INBOX PASSWORD UDP_HOST"""
import hashlib, json, socket, sys, os

inbox, password, udp_host = sys.argv[1], sys.argv[2], sys.argv[3]
BROADCAST_PORTS = [54982, 48123, 39001, 44044, 59678]

def find_calibre():
    u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    u.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    u.bind(("", 0))  # KOReader binds 8134; any port works the same
    u.settimeout(3)
    for p in BROADCAST_PORTS:
        u.sendto(b"hello", (udp_host, p))
        try:
            data, (host, _) = u.recvfrom(512)
        except socket.timeout:
            continue
        txt = data.decode()
        # dgram:match("calibre wireless device client %(on (.-)%);(%d+),(%d+)$")
        import re
        m = re.search(r"calibre wireless device client \(on (.*?)\);(\d+),(\d+)$", txt)
        if m:
            return host, int(m.group(3)), m.group(1)
    return None

def is_safe(lpath):
    if not isinstance(lpath, str) or lpath == "" or "\0" in lpath: return False
    if lpath.startswith("/") or "\\" in lpath or (len(lpath) > 1 and lpath[1] == ":" and lpath[0].isalpha()): return False
    parts = [c for c in lpath.split("/") if c]
    if ".." in parts or not parts: return False
    return True

found = find_calibre()
if not found:
    print("NO_CALIBRE"); sys.exit(2)
host, port, name = found
s = socket.create_connection((host, port), timeout=10)
buf = b""

def send(opname_code, data):
    j = json.dumps([opname_code, data], separators=(",", ":")).encode()
    s.sendall(str(len(j)).encode() + j)

def messages():
    global buf
    while True:
        while True:
            i = buf.find(b"[")
            if i > 0 and buf[:i].isdigit():
                n = int(buf[:i])
                if len(buf) >= i + n:
                    j = buf[i:i + n]; buf = buf[i + n:]
                    yield json.loads(j)
                    continue
            break
        d = s.recv(65536)
        if not d: return
        buf += d

books = []  # nothing came through Calibre in this test reader
for op, arg in messages():
    if op == 9:  # GET_INITIALIZATION_INFO
        ch = arg.get("passwordChallenge")
        h = hashlib.sha1((password + ch).encode()).hexdigest() if (password and ch) else ""
        send(0, {"appName": "KOReader", "passwordHash": h, "ccVersionNumber": "v2025.10", "versionOK": True, "canStreamBooks": True, "maxBookContentPacketLen": 4096})
    elif op == 3:  # GET_DEVICE_INFORMATION
        send(0, {"device_info": {"device_store_uuid": "x", "device_name": "KOReader (Kobo Clara)"}, "version": "v2025.10"})
    elif op == 6:  # GET_BOOK_COUNT
        send(0, {"willStream": True, "willScan": True, "count": len(books)})
        for k, b in enumerate(books): send(0, {"priKey": k + 1, "uuid": "u", "lpath": b, "last_modified": ""})
    elif op == 14:  # GET_BOOK_FILE_SEGMENT -> sendToCalibre
        lp = arg.get("lpath")
        path = os.path.join(inbox, lp) if is_safe(lp) else None
        if not path or not os.path.isfile(path):
            send(12, {}); continue
        data = open(path, "rb").read()
        send(0, {"fileLength": len(data)})
        s.sendall(data)
    elif op == 17:  # DISPLAY_MESSAGE
        if arg.get("messageKind") == 1:
            print("INVALID_PASSWORD"); s.close(); sys.exit(3)
    elif op == 12:  # NOOP
        if arg.get("ejecting"):
            print("EJECTED " + name); s.close(); sys.exit(0)
print("CLOSED")
