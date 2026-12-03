import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Fixture(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path != "/v1/chat/completions":
            self.send_error(404)
            return
        call = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        package = json.loads(call["messages"][1]["content"])
        source = package["evidence"][0]
        decision = {
            "factIds": [item["id"] for item in package["facts"]],
            "questions": [],
            "suggestions": [
                {"text": "打开业务记录核对当前状态", "references": [
                    {"sourceId": source["sourceId"], "excerpt": source["excerpt"][:20]}
                ]}
            ],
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
