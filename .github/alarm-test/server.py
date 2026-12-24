import json,http.server
S={"contacts":[],"calls":[],"holidays":[],"started":0}
class H(http.server.BaseHTTPRequestHandler):
    def out(s,c,o):
        b=json.dumps(o).encode(); s.send_response(c); s.send_header("Content-Type","application/json"); s.send_header("Content-Length",str(len(b))); s.end_headers(); s.wfile.write(b)
    def log_message(s,*a): pass
    def do_GET(s):
        if s.path=="/state": return s.out(200,S)
        if "institute_holidays" in s.path: return s.out(200,[{"day":d} for d in S["holidays"]])
        s.out(404,{})
    def do_POST(s):
        b=s.rfile.read(int(s.headers.get("Content-Length") or 0)); f=s.path.split("/")[-1]
        if s.path=="/set": S.update(json.loads(b)); return s.out(200,S)
        if f=="live_me": return s.out(200,{"profile_id":"u1","name":"সালমান","role":"teacher","active":True,"teacher_id":"t1"})
        if f=="live_contacts": return s.out(200,S["contacts"])
        if f=="live_recent_calls": return s.out(200,S["calls"])
        if f=="live_start_call": S["started"]+=1; return s.out(200,"c1")
        if f=="live_heartbeat": return s.out(200,{"ok":True,"status":"ringing"})
        s.out(404,{})
http.server.ThreadingHTTPServer(("0.0.0.0",8099),H).serve_forever()
