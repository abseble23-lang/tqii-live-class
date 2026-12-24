import json,http.server,os
B=["tqii-qaida","hafezi-quran","ampara-nurani","kids-qaida","shobde-shobde-vol1","quranic-shobdo-bhandar","esho-arabi-guide","quran-arabic-course"]
T=["তালিমুল কোরআন কায়দা","নূরানী হাফেজী কোরআন শরীফ","তালিমুল কোরআন আমপারা","আমার মজার কায়দা (Kids)","শব্দে শব্দে আল কোরআন, খণ্ড ১","কোরআনিক শব্দভাণ্ডার","এসো আরবী শিখি — পাঠ-সহায়তা গাইড","কোরআন ও আরবি গ্রামার কোর্স PDF"]
C=["tqii-qaida","hafezi-quran","ampara","kids-qaida","shobde-shobde-vol1","quranic-shobdo-bhandar","esho-arabi-guide","quran-arabic-course"]
class H(http.server.BaseHTTPRequestHandler):
    def out(s,b,t="application/json"):
        if not isinstance(b,bytes): b=json.dumps(b).encode()
        s.send_response(200); s.send_header("Content-Type",t); s.send_header("Content-Length",str(len(b))); s.end_headers(); s.wfile.write(b)
    def log_message(s,*a): pass
    def do_GET(s):
        print("GET",s.path,flush=True); n=os.path.basename(s.path)
        if s.path.endswith(".pdf"): return s.out(open("files/"+n,"rb").read(),"application/pdf")
        if s.path.endswith(".webp"): return s.out(open("files/"+n,"rb").read(),"image/webp")
        if s.path=="/api/app/books": return s.out({"books":[{"key":k,"title":t,"cover":f"/bs/covers/{c}-720.webp","v":k.replace("-","")} for k,t,c in zip(B,T,C)]})
        s.out([])
    def do_POST(s):
        b=s.rfile.read(int(s.headers.get("Content-Length") or 0)); print("POST",s.path,b[:200],flush=True)
        if s.path=="/api/app/books": return s.out({"ok":True,"url":"http://10.0.2.2:8099/"+json.loads(b)["key"]+"-sample.pdf"})
        s.out({"ok":True,"status":"active"})
http.server.ThreadingHTTPServer(("0.0.0.0",8099),H).serve_forever()
