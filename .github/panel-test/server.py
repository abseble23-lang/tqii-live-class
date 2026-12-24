import json,http.server
class H(http.server.BaseHTTPRequestHandler):
    def out(s,c,o):
        b=json.dumps(o).encode(); s.send_response(c); s.send_header("Content-Type","application/json"); s.send_header("Content-Length",str(len(b))); s.end_headers(); s.wfile.write(b)
    def log_message(s,*a): pass
    def do_GET(s):
        p=s.path; print(p,flush=True)
        if "/office_calls" in p: return s.out(200,[{"peer_profile":"p1","caller_id":"u1","status":"ringing"}] if "in.(ringing" in p and "000000000001" in p else [])
        if "/live_calls" in p: return s.out(200,[{"teacher_id":"t1","student_id":"s1","caller_id":"u9","status":"active"}])
        if "/meet_sessions" in p and "guest_name&" in p: return s.out(200,[{"guest_name":"ইয়াসিন"}])
        s.out(200,[])
    def do_POST(s):
        s.rfile.read(int(s.headers.get("Content-Length") or 0)); f=s.path.split("/")[-1]; print("POST",f,flush=True)
        if f=="live_me": return s.out(200,{"profile_id":"u1","name":"প্রধান","role":"super_admin","active":True,"can_join_any":True})
        if f=="live_contacts": return s.out(200,[{"teacher_id":"t1","teacher_name":"সালমান","student_id":"s1","student_name":"আব্দুল্লাহ","class_days":["sat"],"class_time":"20:00:00","student_status":"active"}])
        if f=="app_inbox": return s.out(200,{"people":[{"id":"p1","name":"মাহমুদ","kind":"teacher","unread":0}],"groups":[],"alerts":0,"call":None})
        if f in("live_heartbeat","office_heartbeat"): return s.out(200,{"ok":True,"status":"ringing"})
        if f in("live_recent_calls",): return s.out(200,[])
        s.out(200,[])
http.server.ThreadingHTTPServer(("0.0.0.0",8099),H).serve_forever()
