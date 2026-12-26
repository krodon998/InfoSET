"""Offline peer for ContractCheck.kt. No subprocess, credentials or network access."""
from stdio_bridge import main
from test_bridge import Client, item


class Fixture(Client):
    def call(self, method, params):
        response, early = super().call(method, params)
        if method != "turn/start":
            return response, early

        index = self.calls.count(method)
        turn = "turn-" + str(index)
        text = params["input"][-1]["text"]
        if index == 1:
            assert "首轮原文" in params["input"][0]["text"]
            assert text == "第一句"
            early = [{"method": "item/tool/call", "id": 7, "params": {
                "threadId": "t", "turnId": turn, "callId": "fixture-id",
                "tool": "infoset_fixture", "arguments": {"topic": "测试"}}}]
        else:
            assert index == 2 and text == "第二句"
            assert "本轮召回" in params["input"][0]["text"] and "首轮原文" not in str(params)
            early = [item(self.answer, turn=turn), self.completed(turn)]
        return {"turn": {"id": turn}}, early

    def _send(self, reply):
        assert reply["id"] == 7 and reply["result"]["success"]
        self.answer = reply["result"]["contentItems"][0]["text"]
        self.events = iter([item("hidden", "commentary", turn="turn-1"),
                            item(self.answer, turn="turn-1"), self.completed("turn-1")])

    def event(self, deadline):
        return next(self.events)

    @staticmethod
    def completed(turn):
        return {"method": "turn/completed", "params": {
            "threadId": "t", "turn": {"id": turn, "status": "completed"}}}

    def close(self):
        pass


if __name__ == "__main__":
    main(client_factory=Fixture)
