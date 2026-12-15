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

    return json(await api(action, p));
  } catch (e) {
    console.error(action_of(req), e);
    return json({ error: "server", detail: String(e).slice(0, 200) }, 500);
  }
});

function action_of(req: Request) {
  return req.method + " " + new URL(req.url).pathname;
}
