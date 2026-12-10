import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Fixture(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path != "/v1/chat/completions":
            self.send_error(404)
            return
        request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        package = json.loads(request["messages"][1]["content"])
        zero_shortage = next((alias for alias, excerpt in package["references"].items() if "缺料 0 件" in excerpt), None)
        suggestion = {"text": "打开业务记录核对当前状态", "referenceIds": ["E1"]}
        if zero_shortage:
            suggestion = {"text": "核对现有库存能否继续覆盖排产需求", "referenceIds": [zero_shortage]}
        decision = {
            "questions": [],
            "suggestions": [suggestion],
        }
        body = json.dumps({
            "choices": [{"finish_reason": "stop", "message": {"content": json.dumps(decision, ensure_ascii=False)}}],
            "usage": {"prompt_tokens": 200, "completion_tokens": 55},
        }).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_args):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8001), Fixture).serve_forever()
