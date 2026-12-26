"""Narrow UTF-8 JSONL protocol. One pipe serves exactly one conversation scope."""
import hashlib
import json
import queue
import sys
import threading

from bridge import Codex, SOL, Session, Unavailable, require


def fingerprint(command):
    return hashlib.sha256(json.dumps(command, sort_keys=True).encode()).digest()


class Channel:
    def __init__(self, emit, client_factory=Codex):
        self.emit = emit
        self.factory = client_factory
        self.lock = threading.RLock()
        self.state = "OFF"
        self.scope = None
        self.client = None
        self.session = None
        self.pending = None
        self.results = queue.Queue(maxsize=1)
        self.request = None
        self.replies = {}
        self.closed = False

    def _emit(self, **data):
        self.emit(dict(scope=self.scope, state=self.state, **data))

    def _tool(self, name, arguments, trace):
        with self.lock:
            require(not self.closed and self.pending is None, "CLOSED")
            self.pending = trace
            self._emit(event="tool", requestId=self.request, callId=trace, name=name, arguments=arguments)
        try:
            value = self.results.get(timeout=60)
        except queue.Empty:
            raise Unavailable("TOOL_TIMEOUT") from None
        require(not self.closed and isinstance(value, str), "TOOL_DENIED")
        return value

    def _work(self, command):
        try:
            if command["action"] == "open":
                client = self.factory()
                with self.lock:
                    if self.closed:
                        client.close()
                        return
                    self.client = client
                session = Session(client, command.get("tools", []), self._tool)
                session.open(command.get("instructions", ""))
                with self.lock:
                    if self.closed:
                        return
                    self.session = session
                    self.state = "ACTIVE"
                    self._emit(event="ready", model=SOL, threadId=session.thread)
            else:
                message = self.session.send(command["text"], command.get("context"))
                with self.lock:
                    if self.closed:
                        return
                    request = self.request
                    self.replies[request] = (fingerprint(command), message)
                    if len(self.replies) > 8:
                        older = list(self.replies)[-9]
                        self.replies[older] = (self.replies[older][0], None)
                    self.request = None
                    self._emit(event="final", requestId=request, **message)
        except Exception as exc:
            with self.lock:
                if not self.closed:
                    self.state = "ERROR"
                    self._emit(event="error", reason=str(exc) if isinstance(exc, Unavailable) else "UNAVAILABLE",
                               requestId=self.request)

    def accept(self, command):
        with self.lock:
            require(not self.closed, "CLOSED")
            scope = command["scope"]
            require(isinstance(scope, str) and 0 < len(scope) <= 128, "INVALID_SCOPE")
            action = command["action"]
            if self.scope is None:
                require(action == "open", "NOT_OPEN")
                self.scope = scope
            require(self.scope == scope, "WRONG_SCOPE")
            if action == "close":
                self.close()
                self._emit(event="closed")
                return
            if action == "open" and self.state == "OFF":
                self.state = "STARTING"
                self._emit(event="starting")
            elif action == "toolResult":
                require(self.state == "ACTIVE" and self.pending and command["callId"] == self.pending
                        and command["requestId"] == self.request, "WRONG_CALL")
                self.pending = None
                self.results.put_nowait(command.get("text") if command.get("approved") is True else None)
                return
            elif action == "send" and self.state == "ACTIVE" and not self.request:
                key = command["requestId"]
                require(isinstance(key, str) and 0 < len(key) <= 128, "INVALID_KEY")
                if key in self.replies:
                    original, response = self.replies[key]
                    require(fingerprint(command) == original and response, "REQUEST_CONFLICT")
                    self._emit(event="final", requestId=key, replay=True, **response)
                    return
                self.request = key
            else:
                raise Unavailable("NOT_READY")
            threading.Thread(target=self._work, args=(command,), daemon=True).start()

    def close(self):
        with self.lock:
            if self.closed:
                return
            self.closed = True
            self.state = "OFF"
            self.replies.clear()
            if self.pending:
                self.results.put_nowait(None)
            if self.client:
                self.client.close()


def main(client_factory=Codex):
    def emit(event):
        sys.stdout.buffer.write(json.dumps(event, ensure_ascii=False).encode() + b"\n")
        sys.stdout.buffer.flush()

    channel = Channel(emit, client_factory)
    try:
        while not channel.closed:
            line = sys.stdin.buffer.readline(524289)
            if not line:
                break
            require(len(line) <= 524288 and line.endswith(b"\n"), "INVALID_FRAME")
            channel.accept(json.loads(line))
    except (KeyError, TypeError, ValueError, Unavailable) as exc:
        emit({"event": "error", "state": "ERROR",
              "reason": str(exc) if isinstance(exc, Unavailable) else "INVALID_FRAME"})
    finally:
        channel.close()


if __name__ == "__main__":
    main()
