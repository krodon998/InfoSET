import unittest
from types import SimpleNamespace

from bridge import SOL, Session, Unavailable, final_text, check_allowance


def item(text, phase="final_answer", thread="t", turn="r"):
    return {"method": "item/completed", "params": {"threadId": thread, "turnId": turn,
        "item": {"type": "agentMessage", "phase": phase, "text": text}}}


DONE = {"method": "turn/completed", "params": {"threadId": "t", "turn": {"id": "r", "status": "completed"}}}
LIMITS = {"primary": {"usedPercent": 23}, "secondary": {"usedPercent": 41}, "credits": {"hasCredits": False}}


class Client:
    def __init__(self):
        self.work = SimpleNamespace(name=".")
        self.calls = []
        self.owner = "a"

    def call(self, method, params):
        self.calls.append(method)
        if method == "account/read":
            return {"userId": self.owner, "account": {"type": "chatgpt"}}, []
        if method == "account/rateLimits/read":
            return {"rateLimits": LIMITS}, []
        if method == "model/list":
            return {"data": [{"model": SOL}]}, []
        if method == "thread/start":
            return dict(isolatedDynamicTools=True, model=SOL, modelProvider="openai", sandbox={"type":"readOnly"},
                        approvalPolicy="never", thread={"id":"t", "turns":[]}), []
        assert method == "turn/start" and params["model"] == SOL and params["threadId"] == "t"
        return {"turn": {"id": "r"}}, [item("original"), DONE]


class TestSol(unittest.TestCase):
    def test_exact_final_only(self):
        raw = "  原文\n\n**不改写**\n"
        self.assertEqual(raw, final_text([item("internal", "commentary"), item(raw), DONE], "t", "r"))

    def test_reject_mixed_or_unfinished(self):
        for events in ([item("partial")], [item("x", thread="other"), DONE],
                       [item("x", turn="other"), DONE], [item("x", None), DONE],
                       [item("x"), {"method": "model/rerouted"}, DONE],
                       [item("x"), item("y"), DONE], [item("x"), {"method": "error"}, DONE]):
            with self.assertRaises(Unavailable):
                final_text(events, "t", "r")

    def test_switch_is_silent_and_thread_is_reused(self):
        client = Client()
        session = Session(client)
        session.open()
        self.assertNotIn("turn/start", client.calls)
        for _ in range(10):
            self.assertEqual("original", session.send("q")["text"])
        self.assertEqual(client.calls.count("thread/start"), 1)
        self.assertEqual(client.calls.count("turn/start"), 10)
        client.owner = "another"
        with self.assertRaises(Unavailable):
            session.send("must not cross accounts")
        self.assertEqual(client.calls.count("turn/start"), 10)

    def test_no_unknown_limits_or_extra_credits(self):
        for bad in ({}, dict(LIMITS, primary={"usedPercent": 100}),
                    dict(LIMITS, credits={"hasCredits": True})):
            with self.assertRaises(Unavailable):
                check_allowance(bad)

    def test_isolation_required(self):
        class Old(Client):
            def call(self, method, params):
                result, early = super().call(method, params)
                if method == "thread/start":
                    result.pop("isolatedDynamicTools")
                return result, early

        with self.assertRaises(Unavailable):
            Session(Old()).open()

    def test_only_registered_tools_and_same_turn(self):
        class Tools(Client):
            def call(self, method, params):
                result, early = super().call(method, params)
                if method == "thread/start":
                    self.assert_pinned = (params["isolatedDynamicTools"] and not params["environments"]
                                          and not params["allowProviderModelFallback"])
                if method == "turn/start":
                    early.insert(0, {"id": 37, "method": "item/tool/call", "params": {
                        "threadId": "t", "turnId": "r", "callId": "c", "tool": self.tool, "arguments": {}}})
                return result, early

            def _send(self, reply):
                self.result = reply

        client = Tools()
        client.tool = "infoset_fixture"
        calls = []
        def execute(name, args, trace):
            calls.append(trace)
            return "synthetic"

        session = Session(client, [{"name": client.tool, "type": "function"}], execute)
        session.open()
        self.assertTrue(client.assert_pinned)
        self.assertEqual(session.send("test")["toolCallIds"], ["c"])
        self.assertEqual(client.result["result"]["contentItems"][0]["text"], "synthetic")
        client.tool = "shell"
        with self.assertRaises(Unavailable):
            session.send("test")
        with self.assertRaises(Unavailable):
            session.send("blocked")
        self.assertEqual(["c"], calls)

    def test_channel_turns_and_replay(self):
        from stdio_bridge import Channel
        from queue import Queue
        out = Queue()
        client = Client()
        client.close = lambda: None
        pipe = Channel(out.put, lambda: client)
        pipe.accept(dict(action="open", scope="a"))
        self.assertEqual(out.get(timeout=1)["state"], "STARTING")
        self.assertEqual(out.get(timeout=1)["state"], "ACTIVE")
        question = dict(action="send", scope="a", requestId="1", text="q")
        pipe.accept(question)
        self.assertEqual(out.get(timeout=1)["text"], "original")
        pipe.accept(question)
        self.assertTrue(out.get(timeout=1)["replay"])
        for bad in (dict(scope="b"), dict(text="changed")):
            with self.assertRaises(Unavailable):
                pipe.accept(dict(question, **bad))
        pipe.accept(dict(action="close", scope="a"))
        self.assertEqual(out.get(timeout=1)["state"], "OFF")
        self.assertEqual(client.calls.count("turn/start"), 1)
        self.assertFalse(pipe.replies)

    def test_context_does_not_replay_archive(self):
        client = Client()
        session = Session(client)
        session.open("Identity")
        session.send("one", {"recentRaw": "previous", "memorySummary": "summary"})
        session.send("two", {"retrievedMemory": "new"})
        with self.assertRaises(Unavailable):
            session.send("three", {"recentRaw": "previous"})
        self.assertEqual(client.calls.count("turn/start"), 2)
