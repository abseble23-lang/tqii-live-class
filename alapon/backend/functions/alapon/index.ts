import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import postgres from "npm:postgres@3.4.5";
import { createClient } from "npm:@supabase/supabase-js@2";

// আলাপন (Alapon) private meetings API. All rules live in the SQL function alapon.api().
// This function adds the WebRTC relay (TURN) servers, file upload links and the app download link.
const sql = postgres(Deno.env.get("SUPABASE_DB_URL")!, { max: 3, prepare: false });
const sb = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!);
const REPO = "abseble23-lang/tqii-live-class";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
};
const json = (o: unknown, status = 200) =>
  new Response(JSON.stringify(o), { status, headers: { ...cors, "Content-Type": "application/json" } });

async function api(action: string, p: Record<string, unknown>) {
  const [row] = await sql`select alapon.api(${action}, ${sql.json(p as any)}) as r`;
  return row.r as Record<string, any>;
}

async function iceServers() {
  const servers: any[] = [];
  try {
    const cfg = await sql`select key, value from public.live_config where key in ('cf_turn_key_id','ice_servers')`;
    const sec = await sql`select value from public.live_secrets where key = 'cf_turn_api_token'`;
    const conf = Object.fromEntries(cfg.map((r: any) => [r.key, r.value]));
    const keyId = String(conf.cf_turn_key_id ?? "").replaceAll('"', "").trim();
    const token = String(sec[0]?.value ?? "").replaceAll('"', "").trim();
    if (keyId && token) {
      const r = await fetch(`https://rtc.live.cloudflare.com/v1/turn/keys/${keyId}/credentials/generate-ice-servers`, {
        method: "POST",
        headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
        body: JSON.stringify({ ttl: 86400 }),
      });
      if (r.ok) {
        const j = await r.json();
        for (const s of (Array.isArray(j.iceServers) ? j.iceServers : [j.iceServers]).filter(Boolean)) {
          const urls = (Array.isArray(s.urls) ? s.urls : [s.urls]).filter((u: string) => !u.includes(":53"));
          if (urls.length) servers.push({ ...s, urls });
        }
      }
    }
    if (Array.isArray(conf.ice_servers)) servers.push(...conf.ice_servers);
  } catch (e) {
    console.error("ice", e);
  }
  if (!servers.length) servers.push({ urls: ["stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302"] });
  return servers;
}


// ---------- Firebase push (rings phones even when the app is closed) ----------
let cachedToken: { token: string; exp: number } | null = null;
const b64url = (data: ArrayBuffer | string) => {
  const bytes = typeof data === "string" ? new TextEncoder().encode(data) : new Uint8Array(data);
  let s = ""; for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
};

async function googleToken(sa: any): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  if (cachedToken && cachedToken.exp > now + 60) return cachedToken.token;
  const header = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = b64url(JSON.stringify({
    iss: sa.client_email, scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: sa.token_uri || "https://oauth2.googleapis.com/token", iat: now, exp: now + 3600,
  }));
  const pem = sa.private_key.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey("pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(`${header}.${claim}`));
  const r = await fetch(sa.token_uri || "https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=${header}.${claim}.${b64url(sig)}`,
  });
  const j = await r.json();
  if (!j.access_token) throw new Error("google token: " + JSON.stringify(j).slice(0, 200));
  cachedToken = { token: j.access_token, exp: now + (j.expires_in || 3600) };
  return j.access_token;
}

/** Second, faster path: phones that have আলাপন running listen on their own realtime "inbox". */
async function sendInbox(topics: string[], data: Record<string, string>) {
  if (!topics.length) return;
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  try {
    const r = await fetch(`${Deno.env.get("SUPABASE_URL")}/realtime/v1/api/broadcast`, {
      method: "POST",
      headers: { apikey: key, Authorization: `Bearer ${key}`, "Content-Type": "application/json" },
      body: JSON.stringify({ messages: topics.map((topic) => ({ topic, event: data.type || "push", payload: data, private: false })) }),
    });
    if (!r.ok) console.error("inbox broadcast", r.status, (await r.text()).slice(0, 200));
  } catch (e) { console.error("inbox broadcast", e); }
}

async function sendPush(push: any) {
  const tokens: string[] = Array.isArray(push?.tokens) ? push.tokens : [];
  const data: Record<string, string> = {};
  for (const [k, v] of Object.entries(push?.data ?? {})) data[k] = String(v ?? "");
  const inbox = sendInbox(Array.isArray(push?.inboxes) ? push.inboxes : [], data);
  if (!tokens.length) { await inbox; return { sent: 0 }; }
  const [sec] = await sql`select value from public.live_secrets where key = 'fcm_service_account'`;
  const sa = typeof sec.value === "string" ? JSON.parse(sec.value) : sec.value;
  const access = await googleToken(sa);
  const ttl = data.type === "call" ? "45s" : "3600s";
  let sent = 0; const errors: string[] = [];
  await Promise.all(tokens.map(async (token) => {
    const r = await fetch(`https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`, {
      method: "POST", headers: { Authorization: `Bearer ${access}`, "Content-Type": "application/json" },
      body: JSON.stringify({ message: { token, data, android: { priority: "HIGH", ttl } } }),
    });
    if (r.ok) { sent++; return; }
    const t = await r.text();
    errors.push(r.status + " " + t.slice(0, 120));
    if (r.status === 404 || /UNREGISTERED/.test(t)) await sql`delete from alapon.push_tokens where token = ${token}`;
  }));
  await inbox;
  if (errors.length) console.error("push errors", errors);
  return { sent, errors };
}

/** Sends any `_push` the SQL answer asked for, then removes it from the answer. */
async function withPush(r: Record<string, any>) {
  if (r && r._push) {
    const push = r._push;
    delete r._push;
    try { r.push_sent = (await sendPush(push)).sent; } catch (e) { console.error("push", e); r.push_sent = 0; }
  } else if (r && "_push" in r) delete r._push;
  return r;
}

/** Newest আলাপন release on GitHub: { version, url } */
async function latestRelease() {
  const r = await fetch(`https://api.github.com/repos/${REPO}/releases?per_page=40`, {
    headers: { "User-Agent": "alapon", Accept: "application/vnd.github+json" },
  });
  const list = r.ok ? await r.json() : [];
  const rel = list.find((x: any) => String(x.tag_name).startsWith("alapon-v") && !x.draft);
  if (!rel) return null;
  const asset = rel.assets?.find((a: any) => a.name === "Alapon.apk");
  const version = Number(String(rel.tag_name).split(".").pop());
  return { version, tag: rel.tag_name, url: asset?.browser_download_url ?? rel.html_url, notes: rel.body ?? "" };
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  const url = new URL(req.url);
  try {
    // public download link: .../functions/v1/alapon?download
    if (req.method === "GET") {
      const rel = await latestRelease();
      if (url.searchParams.has("download") && rel) return Response.redirect(rel.url, 302);
      return json(rel ?? { error: "no_release" });
    }
    const body = await req.json().catch(() => ({}));
    const action = String(body.action ?? "");
    const p = (body.data ?? {}) as Record<string, unknown>;

    if (action === "version") return json((await latestRelease()) ?? { error: "no_release" });

    if (action === "join") {
      const [r, ice] = await Promise.all([api("join", p), iceServers()]);
      if (!r.error) r.ice = ice;
      return json(r);
    }

    if (action === "ice") {
      const r = await api("heartbeat", p);
      if (r.error) return json(r);
      await withPush(r);
      return json({ ice: await iceServers() });
    }

    if (action === "upload") {
      const r = await api("can_upload", p);
      if (r.error) return json(r);
      const raw = String(p.file_name ?? "file").replace(/[^\p{L}\p{N}._-]+/gu, "_").slice(-80) || "file";
      const path = `${r.folder}/${crypto.randomUUID()}-${raw}`;
      const { data, error } = await sb.storage.from("alapon-files").createSignedUploadUrl(path);
      if (error) return json({ error: "upload_failed", detail: error.message });
      const pub = sb.storage.from("alapon-files").getPublicUrl(path).data.publicUrl;
      return json({ upload_url: data.signedUrl, file_url: pub });
    }

    return json(await withPush(await api(action, p)));
  } catch (e) {
    console.error(action_of(req), e);
    return json({ error: "server", detail: String(e).slice(0, 200) }, 500);
  }
});

function action_of(req: Request) {
  return req.method + " " + new URL(req.url).pathname;
}
