"""Local, subscription-only Sol session. No network listener or general RPC proxy."""
from __future__ import annotations

import json
import os
import queue
import shutil
import subprocess
import tempfile
import threading
import time
from pathlib import Path

SOL = "gpt-5.6-sol"


class Unavailable(Exception):
    """Only fixed diagnostics cross the boundary."""


def require(condition, reason):
    if not condition:
        raise Unavailable(reason)


def check_allowance(limits):
    # Conservative cutoff for interactive use, not a billing guarantee.
    require(not limits.get("rateLimitReachedType") and not limits.get("spendControlReached"),
            "LIMIT_REACHED")
    require((limits.get("credits") or {}).get("hasCredits") is False, "CREDIT_POLICY_UNKNOWN")
    for name in ("primary", "secondary"):
        percent = (limits.get(name) or {}).get("usedPercent")
        require(type(percent) in (int, float) and 0 <= percent < 99, "LIMIT_OR_UNKNOWN")


class Codex:
    """A single isolated local child. Refuse requests for approvals and host tools."""

    def __init__(self):
        executable = shutil.which("codex")
        require(executable, "CODEX_MISSING")
        self.work = tempfile.TemporaryDirectory(prefix="infoset-sol-")
        env = {k: v for k, v in os.environ.items()
               if k.upper() not in {"OPENAI_API_KEY", "CODEX_API_KEY", "OPENAI_BASE_URL"}}
        disabled = ["shell_tool", "unified_exec", "apps", "plugins", "memories", "hooks", "multi_agent"]
        args = [executable, "app-server", "--listen", "stdio://",
                *[x for flag in disabled for x in ("--disable", flag)],
                "-c", 'web_search="disabled"', "-c", "mcp_servers={}"]
        self.child = subprocess.Popen(
            args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            cwd=self.work.name, env=env, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        self.inbox = queue.Queue()
        self.next_id = 0
        threading.Thread(target=self._read, daemon=True).start()
        try:
            self.call("initialize", {"clientInfo": {"name": "infoset_sol", "version": "1"}})
            self._send({"method": "initialized"})
        except BaseException:
            self.close()
            raise

    def _read(self):
        try:
            for line in self.child.stdout:
                self.inbox.put(json.loads(line))
        except (ValueError, OSError):
            pass
        finally:
            self.child.stdout.close()
            self.inbox.put(None)

    def _send(self, body):
        self.child.stdin.write(json.dumps(body).encode() + b"\n")
        self.child.stdin.flush()

    def event(self, deadline):
        try:
            event = self.inbox.get(timeout=max(0, deadline - time.monotonic()))
        except queue.Empty:
            raise Unavailable("TIMEOUT") from None
        require(event is not None, "DISCONNECTED")
        require("method" not in event or "id" not in event, "HOST_REQUEST_BLOCKED")
        require(event.get("method") != "model/rerouted", "MODEL_CHANGED")
        require(event.get("method") != "error", "PROVIDER_ERROR")
        return event

    def call(self, method, params):
        self.next_id += 1
        self._send({"method": method, "params": params, "id": self.next_id})
        deadline = time.monotonic() + 30
        early = []
        while True:
            event = self.event(deadline)
            if event.get("id") == self.next_id:
                require("error" not in event, "CODEX_REQUEST_FAILED")
                return event["result"], early
            if method == "turn/start" and event.get("method") in {"item/completed", "turn/completed"}:
                early.append(event)

    def close(self):
        if self.child.poll() is None:
            self.child.stdin.close()
            try:
                self.child.wait(4)
            except subprocess.TimeoutExpired:
                self.child.kill()
                self.child.wait()
        self.child.stdin.close()
        # The daemon reader owns stdout. On Windows a descendant can hold the pipe open.
        self.work.cleanup()


def identity(client):
    data, _ = client.call("account/read", {"refreshToken": False})
    account = data.get("account") or {}
    require(account.get("type") == "chatgpt", "SUBSCRIPTION_REQUIRED")
    principal = data.get("userId") or account.get("email")
    require(principal, "ACCOUNT_UNKNOWN")
    return principal, (account.get("workspace") or {}).get("chatgptAccountId")


def eligible(client):
    principal = identity(client)
    cursor = None
    for _ in range(10):
        page, _ = client.call("model/list", {"limit": 100, "includeHidden": True, "cursor": cursor})
        if any(row.get("model") == SOL for row in page["data"]):
            return principal
        cursor = page.get("nextCursor")
        if not cursor:
            break
    raise Unavailable("MODEL_UNAVAILABLE")


def final_text(events, thread, turn):
    answer = None
    for event in events:
        method = event.get("method")
        params = event.get("params") or {}
        if method in {"model/rerouted", "error"}:
            raise Unavailable("SESSION_CHANGED")
        if method not in {"item/completed", "turn/completed"}:
            continue
        require(params.get("threadId") == thread, "WRONG_THREAD")
        if method == "turn/completed":
            done = params["turn"]
            require(done["id"] == turn and done["status"] == "completed" and
                    not done.get("error") and answer is not None, "INCOMPLETE")
            return answer
        require(params.get("turnId") == turn, "WRONG_TURN")
        item = params["item"]
        kind = item["type"]
        if kind in {"reasoning", "userMessage", "contextCompaction"}:
            continue
        require(kind == "agentMessage", "UNEXPECTED_TOOL")
        if item.get("phase") == "commentary":
            continue
        require(item.get("phase") == "final_answer" and answer is None, "UNCERTAIN_OUTPUT")
        answer = item.get("text")
        require(isinstance(answer, str) and answer.strip(), "EMPTY_OUTPUT")
    raise Unavailable("DISCONNECTED")


class Session:
    def __init__(self, client):
        self.client = client
        self.owner = eligible(client)
        self.thread = None

    def allowance(self):
        require(identity(self.client) == self.owner, "ACCOUNT_CHANGED")
        data, _ = self.client.call("account/rateLimits/read", {})
        check_allowance(data.get("rateLimits") or {})

    def open(self):
        require(self.thread is None, "ALREADY_ACTIVE")
        self.allowance()
        result, _ = self.client.call("thread/start", {
            "model": SOL, "modelProvider": "openai", "ephemeral": True,
            "cwd": str(Path(self.client.work.name).resolve()),
            "sandbox": "read-only", "approvalPolicy": "never",
            "developerInstructions": "Reply directly to the user's message. Do not use host tools."})
        require(result["model"] == SOL and result["modelProvider"] == "openai", "MODEL_CHANGED")
        require(result["sandbox"]["type"] == "readOnly" and result["approvalPolicy"] == "never",
                "UNSAFE_HOST")
        require(result["thread"]["id"] and not result["thread"].get("turns"), "INVALID_THREAD")
        require(identity(self.client) == self.owner, "ACCOUNT_CHANGED")
        self.thread = result["thread"]["id"]

    def send(self, message):
        require(self.thread and isinstance(message, str) and message.strip(), "NOT_READY")
        self.allowance()
        response, early = self.client.call("turn/start", {
            "threadId": self.thread, "model": SOL,
            "input": [{"type": "text", "text": message}]})
        turn = response["turn"]["id"]
        deadline = time.monotonic() + 120

        def events():
            yield from early
            while time.monotonic() < deadline:
                yield self.client.event(deadline)

        answer = final_text(events(), self.thread, turn)
        require(identity(self.client) == self.owner, "ACCOUNT_CHANGED")
        return {"text": answer, "threadId": self.thread, "turnId": turn, "provider": "openai",
                "threadModel": SOL, "receivedAtMs": int(time.time() * 1000)}
