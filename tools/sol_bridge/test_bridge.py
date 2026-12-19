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
            return dict(model=SOL, modelProvider="openai", sandbox={"type":"readOnly"},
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
