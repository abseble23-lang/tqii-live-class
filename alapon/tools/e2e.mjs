// End-to-end check of the আলাপন backend: two people join one meeting, see each other in the room,
// exchange a signal, chat, send a file and leave. Prints a JSON report.
const FN = "https://zbyzvzutudyxhecuytzo.supabase.co/functions/v1/alapon";
const KEY = "sb_publishable_QzqTmCc_h8aUoXh_Eb2RdA_AnqQ--0i";
const WS = `wss://zbyzvzutudyxhecuytzo.supabase.co/realtime/v1/websocket?apikey=${KEY}&vsn=1.0.0`;
const CODE = "900000001", PW = "ci-test-7731";
const report = {};
const api = async (action, data) => (await fetch(FN, { method: "POST", headers: { "content-type": "application/json", apikey: KEY }, body: JSON.stringify({ action, data }) })).json();
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function room(topic, key, name) {
  const ws = new WebSocket(WS);
  const st = { joined: false, presence: new Set(), got: [] };
  let ref = 1;
  const send = (event, payload) => ws.send(JSON.stringify({ topic: "realtime:" + topic, event, payload, ref: String(ref++), join_ref: "1" }));
  ws.onopen = () => ws.send(JSON.stringify({ topic: "realtime:" + topic, event: "phx_join", ref: "1", join_ref: "1",
    payload: { config: { broadcast: { self: false, ack: false }, presence: { key, enabled: true }, postgres_changes: [], private: false } } }));
  ws.onmessage = (e) => {
    const m = JSON.parse(e.data);
    if (m.event === "phx_reply" && m.ref === "1") { st.joined = m.payload.status; st.reply = JSON.stringify(m.payload).slice(0, 300);
      if (m.payload.status === "ok") send("presence", { type: "presence", event: "track", payload: { uid: key, name } }); }
    if (m.event === "presence_state") Object.keys(m.payload).forEach((k) => st.presence.add(k));
    if (m.event === "presence_diff") { Object.keys(m.payload.joins || {}).forEach((k) => st.presence.add(k)); Object.keys(m.payload.leaves || {}).forEach((k) => st.presence.delete(k)); }
    if (m.event === "broadcast") st.got.push(m.payload.event);
  };
  return { ws, st, broadcast: (event, payload) => send("broadcast", { type: "broadcast", event, payload }) };
}

try {
  report.wrongPassword = (await api("join", { code: CODE, password: "nope", name: "X", device_id: "ci-x" })).error;
  const a = await api("join", { code: CODE, password: PW, name: "CI A", device_id: "ci-a" });
  const b = await api("join", { code: CODE, password: PW, name: "CI B", device_id: "ci-b" });
  report.joinA = a.error || "ok"; report.joinB = b.error || "ok";
  report.turn = (a.ice || []).some((s) => s.username) ? "relay ok" : "no relay: " + JSON.stringify(a.ice).slice(0, 200);
  const ra = room(a.room, a.pid, "CI A"), rb = room(b.room, b.pid, "CI B");
  await sleep(4000);
  report.realtimeJoinA = ra.st.joined + " " + (ra.st.joined === "ok" ? "" : ra.st.reply);
  report.realtimeJoinB = rb.st.joined;
  report.presenceSeenByA = [...ra.st.presence].length;
  ra.broadcast("signal", { from: a.pid, to: b.pid, type: "offer", sdp: "x" });
  await sleep(2500);
  report.signalReceivedByB = rb.st.got.includes("signal");
  const msg = await api("send", { pid: a.pid, secret: a.secret, body: "আসসালামু আলাইকুম (CI)" });
  report.chat = msg.error || "ok";
  const got = await api("messages", { pid: b.pid, secret: b.secret, after: 0 });
  report.chatSeenByB = (got.messages || []).some((m) => m.id === msg.message?.id);
  const up = await api("upload", { pid: a.pid, secret: a.secret, file_name: "note.txt" });
  if (up.upload_url) {
    const put = await fetch(up.upload_url, { method: "PUT", headers: { "content-type": "text/plain" }, body: "hello from CI" });
    report.uploadPut = put.status;
    const get = await fetch(up.file_url);
    report.fileDownload = get.status + " " + (await get.text()).slice(0, 20);
  } else report.upload = JSON.stringify(up);
  const hb = await api("heartbeat", { pid: b.pid, secret: b.secret });
  report.heartbeatPeople = (hb.people || []).length;
  await api("leave", { pid: a.pid, secret: a.secret }); await api("leave", { pid: b.pid, secret: b.secret });
  ra.ws.close(); rb.ws.close();
  const v = await (await fetch(FN)).json();
  report.latestRelease = v.tag || v.error;
} catch (e) { report.crash = String(e); }
console.log(JSON.stringify(report, null, 2));
process.exit(0);
