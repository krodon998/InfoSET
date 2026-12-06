"""Loopback-only wire fixture for the Android cross-provider archive journey."""
import json
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class ProviderFixture(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/ready":
            self.send_json({"ready": True})
        else:
            self.send_error(404)

    def send_json(self, payload, status=200):
        data = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        model = payload.get("model")
        if self.path == "/v1/chat/completions" and model == "vivo-long-mode":
            text_parts = []
            for item in payload.get("messages", []):
                value = item.get("content", "")
                if isinstance(value, str):
                    text_parts.append(value)
                elif isinstance(value, list):
                    text_parts.extend(part.get("text", "") for part in value if isinstance(part, dict))
            expected = "VIVO-RULE-BEGIN\n" + "每一段都保留原文。\n" * 1024 + "VIVO-RULE-END"
            if not any(expected in part for part in text_parts) or "VIVO-CONTINUE" not in text_parts:
                return self.send_json({"error": "current turn or complete saved mode missing"}, 422)
            answer = {"role": "assistant", "content": "Long mode received in full."}
            print("Validated the complete saved mode and the continued conversation")
            return self.send_json({"id": "vivo_mode", "model": model,
                                   "choices": [{"index": 0, "message": answer, "finish_reason": "stop"}]})
        if self.path == "/v1/responses" and model == "gpt-fixture":
            serialized = json.dumps(payload, ensure_ascii=False)
            reasoning_items = [
                item for item in payload.get("input", [])
                if isinstance(item, dict) and item.get("type") == "reasoning"
            ]
            if ("DEVICE-PLAINTEXT-REASONING-MUST-NOT-REPLAY" in serialized
                    or any(item.get("content") for item in reasoning_items)):
                return self.send_json({"error": "historical plaintext reasoning leaked into Responses input"}, 422)
            print("Responses payload omitted historical plaintext reasoning")
            prefix = payload.get("instructions", "")
        elif self.path == "/v1/chat/completions" and model == "deepseek-fixture":
            messages = payload["messages"]
            system = [item for item in messages if item.get("role") == "system"]
            if len(system) != 1:
                return self.send_json({"error": "expected one system message"}, 422)
            prefix = system[0]["content"]
            if isinstance(prefix, list):
                prefix = "\n".join(part.get("text", "") for part in prefix)
        else:
            return self.send_json({"error": "unexpected endpoint or model"}, 404)
        # The second reply is produced from the archive excerpt on the wire.
        # Neither question nor the first reply contains the answer.
        match = re.search(r"<retrieved_archive_evidence>[^<]*source_message=[^\n]+[^<]*"
                          r"verbatim_excerpt:\nVILLASPRIG: ([^\n]+)\n</retrieved_archive_evidence>", prefix)
        if (not match or prefix.count("verbatim_excerpt:\nVILLASPRIG:") != 1
                or "the old red scarf" in prefix):
            return self.send_json({"error": "expected exactly one current, sourced archive excerpt"}, 422)
        print(f"{self.path} {model}: sourced archive excerpt present")
        if model == "gpt-fixture":
            message = {"type": "message", "role": "assistant",
                       "content": [{"type": "output_text", "text": "I found the earlier entry."}]}
            self.send_json({"id": "resp_fixture", "model": model, "status": "completed", "output": [message]})
        else:
            message = {"role": "assistant", "content": "Original: " + match.group(1)}
            self.send_json({"id": "chat_fixture", "model": model,
                            "choices": [{"index": 0, "message": message, "finish_reason": "stop"}]})


if __name__ == "__main__":
    with ThreadingHTTPServer(("127.0.0.1", 18645), ProviderFixture) as server:
        server.serve_forever()
