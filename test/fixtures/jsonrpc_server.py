#!/usr/bin/env python3
"""Tiny JSON-RPC server for the native jsonrpc tests.

argv[1] is the framing: "line" or "length". Methods:
  echo      -> result = params
  slow      -> sleeps params.ms, then result "slow"
  notify    -> sends a server notification, then result "sent"
  ask       -> sends a server request "ping", result = its reply
  stderr    -> writes a line to stderr, result "ok"
  die       -> exits without answering
  shutdown  -> result null; "exit" notification ends the process
  subscriptions/listen -> sends an acknowledgment frame, then answers only
            after a notifications/cancelled arrives
  progress  -> sends notifications/progress, then result "done"
  pingback  -> sends a server ping request, result = its reply
"""
import json, sys, time

framing = sys.argv[1]
inp = sys.stdin.buffer
out = sys.stdout.buffer


def send(msg):
    body = json.dumps(msg, ensure_ascii=False).encode("utf-8")
    if framing == "line":
        out.write(body + b"\n")
    else:
        out.write(b"Content-Length: %d\r\n\r\n" % len(body) + body)
    out.flush()


def read():
    if framing == "line":
        line = inp.readline()
        return json.loads(line) if line else None
    length = None
    while True:
        line = inp.readline()
        if not line:
            return None
        line = line.strip()
        if not line:
            break
        if line.lower().startswith(b"content-length:"):
            length = int(line.split(b":")[1])
    return json.loads(inp.read(length).decode("utf-8"))


while True:
    msg = read()
    if msg is None:
        break
    method = msg.get("method")
    if "id" not in msg:
        if method == "exit":
            break
        continue
    rid = msg["id"]
    params = msg.get("params") or {}
    if method == "echo":
        send({"jsonrpc": "2.0", "id": rid, "result": params})
    elif method == "slow":
        time.sleep(params["ms"] / 1000.0)
        send({"jsonrpc": "2.0", "id": rid, "result": "slow"})
    elif method == "notify":
        send({"jsonrpc": "2.0", "method": "note", "params": {"n": 1}})
        send({"jsonrpc": "2.0", "id": rid, "result": "sent"})
    elif method == "ask":
        send({"jsonrpc": "2.0", "id": 9000, "method": "ping", "params": {}})
        reply = read()
        send({"jsonrpc": "2.0", "id": rid, "result": reply})
    elif method == "stderr":
        sys.stderr.write("diagnostic é line\n")
        sys.stderr.flush()
        send({"jsonrpc": "2.0", "id": rid, "result": "ok"})
    elif method == "subscriptions/listen":
        send({"jsonrpc": "2.0", "method": "notifications/subscriptions/acknowledged",
              "params": {"_meta": {"io.modelcontextprotocol/subscriptionId": "sub-1"}}})
        while True:
            nxt = read()
            if nxt is None or nxt.get("method") == "notifications/cancelled":
                break
        send({"jsonrpc": "2.0", "id": rid, "result": {}})
    elif method == "progress":
        send({"jsonrpc": "2.0", "method": "notifications/progress",
              "params": {"progress": 1}})
        send({"jsonrpc": "2.0", "id": rid, "result": "done"})
    elif method == "die":
        sys.exit(3)
    elif method == "shutdown":
        send({"jsonrpc": "2.0", "id": rid, "result": None})
    else:
        send({"jsonrpc": "2.0", "id": rid,
              "error": {"code": -32601, "message": "Method not found"}})
