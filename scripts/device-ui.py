#!/usr/bin/env python3
"""Drive the app's UI from this computer over device-link (see AGENTS.md).

  scripts/device-ui.py tree [--json]           what is on screen: one line per node
  scripts/device-ui.py act <nodeId> <action> [value] [--wait MS]
  scripts/device-ui.py screen <action>         a screen action: back, nav:<tab>
  scripts/device-ui.py text <nodeId>           one node's whole text

Needs: the phone on adb, device-link listening (Settings › Connections › ADB ›
start listening), and `adb forward tcp:18766 tcp:18766` (done here).
Frames: 4-byte big-endian length + UTF-8 JSON (agent-specs device-link).
"""
import json
import socket
import struct
import subprocess
import sys

PORT = 18766


def call(sock, fn, params, cid):
    body = json.dumps({"fn": fn, "params": params, "callId": cid}).encode()
    sock.sendall(struct.pack(">I", len(body)) + body)
    while True:
        head = recv(sock, 4)
        msg = json.loads(recv(sock, struct.unpack(">I", head)[0]))
        if msg.get("callId") == cid:
            return msg


def recv(sock, n):
    data = b""
    while len(data) < n:
        chunk = sock.recv(n - len(data))
        if not chunk:
            sys.exit("device-link closed the connection: is it listening? "
                     "(Settings › Connections › ADB › start listening)")
        data += chunk
    return data


def lines(node, depth=0, out=None):
    """The tree as one line per node: id, type, [actions], flags, text."""
    out = [] if out is None else out
    if node.get("id") and node.get("id") != "root":
        bits = [node["id"]]
        if node.get("type"):
            bits.append("(" + node["type"] + ")")
        if node.get("actions"):
            bits.append("[" + ",".join(node["actions"]) + "]")
        for flag in ("protected", "covered", "offscreen", "secret"):
            if node.get(flag):
                bits.append(flag)
        if node.get("state"):
            bits.append(json.dumps(node["state"], ensure_ascii=False))
        text = node.get("text") or node.get("desc") or ""
        if text:
            bits.append("· " + (text if len(text) <= 120 else text[:117] + "…"))
        out.append("  " * depth + " ".join(bits))
        depth += 1
    for child in node.get("children", []):
        lines(child, depth, out)
    return out


def show(result, as_json):
    if "error" in result:
        sys.exit("error: " + result["error"])
    r = result.get("result", result)
    if as_json:
        print(json.dumps(r, ensure_ascii=False, indent=1))
        return
    screen = r.get("screen", {})
    print("screen:", json.dumps({k: v for k, v in screen.items() if k != "actions"}, ensure_ascii=False))
    print("screen actions:", ", ".join(screen.get("actions", [])))
    if "settled" in r:
        print("settled:", r["settled"])
    print("\n".join(lines(r.get("ui", {}))))


def main():
    args = sys.argv[1:]
    as_json = "--json" in args
    args = [a for a in args if a != "--json"]
    wait = None
    if "--wait" in args:
        i = args.index("--wait")
        wait = int(args[i + 1])
        del args[i:i + 2]
    if not args:
        sys.exit(__doc__)
    subprocess.run(["adb", "forward", f"tcp:{PORT}", f"tcp:{PORT}"], check=True, stdout=subprocess.DEVNULL)
    sock = socket.create_connection(("127.0.0.1", PORT), timeout=70)
    call(sock, "hello", {"protocolVersion": "1", "capabilities": []}, "hello")
    cmd = args[0]
    if cmd == "tree":
        show(call(sock, "device.ui.tree", {}, "1"), as_json)
    elif cmd in ("act", "screen"):
        if cmd == "screen":
            params = {"nodeId": "screen", "action": args[1]}
        else:
            params = {"nodeId": args[1], "action": args[2]}
            if len(args) > 3:
                params["value"] = args[3]
        if wait is not None:
            params["waitMs"] = wait
        show(call(sock, "device.ui.act", params, "1"), as_json)
    elif cmd == "text":
        r = call(sock, "device.ui.text", {"nodeId": args[1]}, "1")
        if "error" in r:
            sys.exit("error: " + r["error"])
        print(r.get("result", r).get("text", ""))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
