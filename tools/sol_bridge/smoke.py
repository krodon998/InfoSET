"""Explicit, synthetic subscription smoke test. No real conversation data."""
import argparse
import json
import queue
import secrets
import subprocess
import sys
import threading
from pathlib import Path


def check(value, stage):
    if not value:
        raise RuntimeError(stage)


def exercise(turns):
    process = subprocess.Popen(
        [sys.executable, "-B", str(Path(__file__).with_name("stdio_bridge.py"))],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    events = queue.Queue()
    def reader():
        for line in process.stdout:
            events.put(json.loads(line))
        events.put(None)
    threading.Thread(target=reader, daemon=True).start()
    scope = secrets.token_hex(16)
    def send(action, **data):
        process.stdin.write(json.dumps(dict(action=action, scope=scope, **data)).encode() + b"\n")
        process.stdin.flush()
    def receive():
        event = events.get(timeout=140)
        check(event and event.get("scope") == scope, "disconnected")
        if event["event"] == "error":
            raise RuntimeError(event["reason"])
        return event

    try:
        send("open", tools=[{"type": "function", "name": "infoset_test_word",
            "description": "Returns one synthetic word. No arguments.",
            "inputSchema": {"type": "object", "properties": {}, "additionalProperties": False}}])
        check(receive()["event"] == "starting", "start")
        ready = receive()
        check(ready["event"] == "ready" and ready["model"] == "gpt-5.6-sol", "ready")
        print("Sol ready, no chat message", flush=True)
        word = "ORBIT" + secrets.token_hex(5).upper()
        seen = set()
        for index in range(turns):
            request = str(index)
            prompt = ("Call infoset_test_word exactly once. Reply with only its returned word."
                      if index == 0 else "Repeat your previous answer exactly, without tools.")
            send("send", requestId=request, text=prompt)
            event = receive()
            if index == 0:
                check(event["event"] == "tool" and event["requestId"] == request
                      and event["name"] == "infoset_test_word" and not event["arguments"], "tool")
                send("toolResult", requestId=request, callId=event["callId"], approved=True, text=word)
                event = receive()
            check(event["event"] == "final" and event["text"] == word and event["requestId"] == request
                  and event["threadId"] == ready["threadId"] and event["turnId"] not in seen
                  and event["provider"] == "openai" and event["threadModel"] == "gpt-5.6-sol"
                  and len(event["toolCallIds"]) == int(index == 0), "final")
            seen.add(event["turnId"])
            print("Turn", index + 1, "same thread, unique turn, exact reply", flush=True)
        send("send", requestId=request, text=prompt)
        replay = receive()
        check(replay.get("replay") and replay["turnId"] == event["turnId"], "replay")
        send("close")
        check(receive()["event"] == "closed", "close")
        check(process.wait(timeout=10) == 0, "shutdown")
        print("Replay and silent close OK", flush=True)
    finally:
        process.stdin.close()
        try:
            process.wait(timeout=6)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--subscription-turns", required=True, type=int, choices=range(1, 11))
    exercise(parser.parse_args().subscription_turns)
