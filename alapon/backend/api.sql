-- আলাপন (Alapon) private meetings: all server logic. Called only by the `alapon` edge function.
-- schema extra: alter table alapon.meetings add column hidden boolean not null default false; (CI test meeting)
create or replace function alapon._host(tok text) returns alapon.hosts
language plpgsql as $$
declare h alapon.hosts;
begin
  select ho.* into h from alapon.host_sessions s join alapon.hosts ho on ho.id = s.host_id
   where s.token = tok and ho.active;
  if h.id is null then raise exception 'auth'; end if;
  update alapon.host_sessions set last_used = now() where token = tok;
  return h;
end $$;

create or replace function alapon._part(p jsonb) returns alapon.participants
language plpgsql as $$
declare r alapon.participants;
begin
  select * into r from alapon.participants
   where id = nullif(p->>'pid','')::uuid and secret = p->>'secret';
  if r.id is null then raise exception 'auth'; end if;
  return r;
end $$;

create or replace function alapon._host_json(h alapon.hosts) returns jsonb
language sql as $$ select jsonb_build_object('id',h.id,'name',h.name,'login',h.login,'is_admin',h.is_admin,'active',h.active) $$;

create or replace function alapon._meeting_json(m alapon.meetings) returns jsonb
language sql as $$
  select jsonb_build_object('id',m.id,'code',m.code,'password',m.password,'title',m.title,'status',m.status,
    'locked',m.locked,'max_people',m.max_people,'created_at',m.created_at,
    'host_name',(select name from alapon.hosts where id = m.host_id),
    'online',(select count(*) from alapon.participants x where x.meeting_id = m.id and x.left_at is null
              and not x.kicked and x.last_seen > now() - interval '45 seconds'))
$$;

create or replace function alapon._msg_json(x alapon.messages) returns jsonb
language sql as $$
  select jsonb_build_object('id',x.id,'pid',x.participant_id,'name',x.name,'body',x.body,'file_url',x.file_url,
    'file_name',x.file_name,'file_size',x.file_size,'file_type',x.file_type,'at',x.created_at)
$$;

create or replace function alapon._active(mid uuid) returns jsonb
language sql as $$
  select coalesce(jsonb_agg(jsonb_build_object('pid',id,'name',name,'is_host',is_host) order by joined_at),'[]')
    from alapon.participants where meeting_id = mid and left_at is null and not kicked
     and last_seen > now() - interval '45 seconds'
$$;

create or replace function alapon.api(action text, p jsonb) returns jsonb
language plpgsql as $$
declare
  h alapon.hosts; m alapon.meetings; me alapon.participants; tgt alapon.participants;
  msg alapon.messages; tok text; n int; c text; ok boolean; host_ok boolean := false;
begin
  -- ---------------- host accounts ----------------
  if action = 'login' then
    select * into h from alapon.hosts where login = lower(trim(p->>'login')) and active;
    if h.id is null or h.pass_hash <> extensions.crypt(coalesce(p->>'password',''), h.pass_hash) then
      return jsonb_build_object('error','bad_login');
    end if;
    tok := encode(extensions.gen_random_bytes(24),'hex');
    insert into alapon.host_sessions(token, host_id) values (tok, h.id);
    delete from alapon.host_sessions where last_used < now() - interval '120 days';
    return jsonb_build_object('token',tok,'host',alapon._host_json(h));

  elsif action = 'me' then
    h := alapon._host(p->>'token');
    return jsonb_build_object('host',alapon._host_json(h));

  elsif action = 'logout' then
    delete from alapon.host_sessions where token = p->>'token';
    return '{"ok":true}';

  elsif action = 'change_password' then
    h := alapon._host(p->>'token');
    if h.pass_hash <> extensions.crypt(coalesce(p->>'old',''), h.pass_hash) then return '{"error":"bad_password"}'; end if;
    if length(coalesce(p->>'new','')) < 6 then return '{"error":"short_password"}'; end if;
    update alapon.hosts set pass_hash = extensions.crypt(p->>'new', extensions.gen_salt('bf')) where id = h.id;
    return '{"ok":true}';

  elsif action = 'hosts_list' then
    h := alapon._host(p->>'token');
    if not h.is_admin then return '{"error":"forbidden"}'; end if;
    return jsonb_build_object('hosts', coalesce((select jsonb_agg(alapon._host_json(x) order by x.created_at) from alapon.hosts x),'[]'));

  elsif action = 'host_save' then
    h := alapon._host(p->>'token');
    if not h.is_admin then return '{"error":"forbidden"}'; end if;
    if coalesce(trim(p->>'name'),'') = '' or coalesce(trim(p->>'login'),'') = '' then return '{"error":"missing"}'; end if;
    if nullif(p->>'id','') is null then
      if length(coalesce(p->>'password','')) < 6 then return '{"error":"short_password"}'; end if;
      if exists(select 1 from alapon.hosts where login = lower(trim(p->>'login'))) then return '{"error":"login_taken"}'; end if;
      insert into alapon.hosts(name, login, pass_hash, is_admin)
        values (trim(p->>'name'), lower(trim(p->>'login')), extensions.crypt(p->>'password', extensions.gen_salt('bf')),
                coalesce((p->>'is_admin')::boolean,false));
    else
      if exists(select 1 from alapon.hosts where login = lower(trim(p->>'login')) and id <> (p->>'id')::uuid) then
        return '{"error":"login_taken"}'; end if;
      if (p->>'id')::uuid = h.id and coalesce((p->>'active')::boolean,true) = false then return '{"error":"self"}'; end if;
      update alapon.hosts set name = trim(p->>'name'), login = lower(trim(p->>'login')),
        active = coalesce((p->>'active')::boolean, active),
        is_admin = case when id = h.id then true else coalesce((p->>'is_admin')::boolean, is_admin) end,
        pass_hash = case when length(coalesce(p->>'password','')) >= 6
                         then extensions.crypt(p->>'password', extensions.gen_salt('bf')) else pass_hash end
       where id = (p->>'id')::uuid;
      if not coalesce((p->>'active')::boolean,true) then
        delete from alapon.host_sessions where host_id = (p->>'id')::uuid; end if;
    end if;
    return '{"ok":true}';

  elsif action = 'host_delete' then
    h := alapon._host(p->>'token');
    if not h.is_admin or (p->>'id')::uuid = h.id then return '{"error":"forbidden"}'; end if;
    delete from alapon.hosts where id = (p->>'id')::uuid;
    return '{"ok":true}';

  -- ---------------- meetings (host) ----------------
  elsif action = 'meetings_list' then
    h := alapon._host(p->>'token');
    return jsonb_build_object('meetings', coalesce((select jsonb_agg(alapon._meeting_json(x) order by x.created_at desc)
      from alapon.meetings x where (x.host_id = h.id or h.is_admin) and not x.hidden),'[]'));

  elsif action = 'meeting_create' then
    h := alapon._host(p->>'token');
    loop
      c := (100000000 + floor(random()*900000000))::bigint::text;
      exit when not exists(select 1 from alapon.meetings where code = c);
    end loop;
    insert into alapon.meetings(code, password, title, host_id)
      values (c, coalesce(nullif(trim(p->>'password'),''), lpad(floor(random()*1000000)::int::text,6,'0')),
              coalesce(trim(p->>'title'),''), h.id)
      returning * into m;
    return jsonb_build_object('meeting', alapon._meeting_json(m));

  elsif action = 'meeting_update' then
    h := alapon._host(p->>'token');
    select * into m from alapon.meetings where id = (p->>'id')::uuid and (host_id = h.id or h.is_admin);
    if m.id is null then return '{"error":"not_found"}'; end if;
    update alapon.meetings set
      title = coalesce(trim(p->>'title'), title),
      password = coalesce(nullif(trim(p->>'password'),''), password),
      locked = coalesce((p->>'locked')::boolean, locked),
      status = coalesce(p->>'status', status),
      ended_at = case when p->>'status' = 'ended' then now() when p->>'status' = 'open' then null else ended_at end
     where id = m.id returning * into m;
    return jsonb_build_object('meeting', alapon._meeting_json(m));

  elsif action = 'meeting_delete' then
    h := alapon._host(p->>'token');
    delete from alapon.meetings where id = (p->>'id')::uuid and (host_id = h.id or h.is_admin);
    return '{"ok":true}';

  -- ---------------- joining a meeting ----------------
  elsif action = 'join' then
    if coalesce(trim(p->>'name'),'') = '' then return '{"error":"name"}'; end if;
    if coalesce(p->>'device_id','') = '' then return '{"error":"device"}'; end if;
    select count(*) into n from alapon.attempts where device_id = p->>'device_id' and not alapon.attempts.ok and at > now() - interval '15 minutes';
    if n >= 8 then return '{"error":"too_many"}'; end if;
    select * into m from alapon.meetings where code = regexp_replace(coalesce(p->>'code',''),'\D','','g');
    if nullif(p->>'host_token','') is not null then
      begin h := alapon._host(p->>'host_token'); host_ok := m.id is not null and (m.host_id = h.id or h.is_admin);
      exception when others then host_ok := false; end;
    end if;
    ok := m.id is not null and (host_ok or m.password = trim(coalesce(p->>'password','')));
    insert into alapon.attempts(device_id, code, ok) values (p->>'device_id', coalesce(p->>'code',''), ok);
    delete from alapon.attempts where at < now() - interval '1 day';
    if not ok then return '{"error":"bad_code"}'; end if;
    if m.status <> 'open' then
      if host_ok then update alapon.meetings set status = 'open', ended_at = null where id = m.id returning * into m;
      else return '{"error":"ended"}'; end if;
    end if;
    if m.locked and not host_ok then return '{"error":"locked"}'; end if;
    -- the same phone rejoining replaces its old seat
    update alapon.participants set left_at = now() where meeting_id = m.id and device_id = p->>'device_id' and left_at is null;
    if exists(select 1 from alapon.participants where meeting_id = m.id and device_id = p->>'device_id' and kicked
              and joined_at > now() - interval '6 hours') and not host_ok then
      return '{"error":"kicked"}'; end if;
    select count(*) into n from alapon.participants where meeting_id = m.id and left_at is null and not kicked
       and last_seen > now() - interval '45 seconds';
    if n >= m.max_people then return jsonb_build_object('error','full','max',m.max_people); end if;
    insert into alapon.participants(meeting_id, name, device_id, secret, is_host)
      values (m.id, left(trim(p->>'name'),40), p->>'device_id', encode(extensions.gen_random_bytes(24),'hex'), host_ok)
      returning * into me;
    return jsonb_build_object('pid',me.id,'secret',me.secret,'is_host',me.is_host,'name',me.name,
      'room','alapon:'||m.room_key,
      'meeting', jsonb_build_object('id',m.id,'code',m.code,'password',m.password,'title',m.title,'locked',m.locked,
                 'max_people',m.max_people,'host_name',(select name from alapon.hosts where id = m.host_id)),
      'messages', coalesce((select jsonb_agg(alapon._msg_json(x) order by x.id)
                   from (select * from alapon.messages where meeting_id = m.id order by id desc limit 200) x),'[]'),
      'people', alapon._active(m.id));

  elsif action = 'heartbeat' then
    me := alapon._part(p);
    select * into m from alapon.meetings where id = me.meeting_id;
    if not me.kicked and me.left_at is null then
      update alapon.participants set last_seen = now() where id = me.id; end if;
    return jsonb_build_object('status', case when m.id is null then 'ended' else m.status end,
      'kicked', me.kicked, 'left', me.left_at is not null, 'locked', coalesce(m.locked,false),
      'last_msg', (select max(id) from alapon.messages where meeting_id = me.meeting_id),
      'people', alapon._active(me.meeting_id));

  elsif action = 'leave' then
    me := alapon._part(p);
    update alapon.participants set left_at = now() where id = me.id and left_at is null;
    return '{"ok":true}';

  elsif action = 'messages' then
    me := alapon._part(p);
    return jsonb_build_object('messages', coalesce((select jsonb_agg(alapon._msg_json(x) order by x.id)
      from alapon.messages x where x.meeting_id = me.meeting_id and x.id > coalesce((p->>'after')::bigint,0)),'[]'));

  elsif action = 'send' then
    me := alapon._part(p);
    if me.kicked or me.left_at is not null then return '{"error":"auth"}'; end if;
    if coalesce(trim(p->>'body'),'') = '' and coalesce(p->>'file_url','') = '' then return '{"error":"empty"}'; end if;
    insert into alapon.messages(meeting_id, participant_id, name, body, file_url, file_name, file_size, file_type)
      values (me.meeting_id, me.id, me.name, left(coalesce(p->>'body',''),4000), nullif(p->>'file_url',''),
              nullif(p->>'file_name',''), nullif(p->>'file_size','')::bigint, nullif(p->>'file_type',''))
      returning * into msg;
    return jsonb_build_object('message', alapon._msg_json(msg));

  elsif action = 'can_upload' then
    me := alapon._part(p);
    if me.kicked or me.left_at is not null then return '{"error":"auth"}'; end if;
    return jsonb_build_object('ok',true,'folder',(select room_key from alapon.meetings where id = me.meeting_id));

  -- ---------------- host controls inside a meeting ----------------
  elsif action in ('kick','lock','end') then
    me := alapon._part(p);
    if not me.is_host then return '{"error":"forbidden"}'; end if;
    if action = 'kick' then
      update alapon.participants set kicked = true, left_at = now()
       where id = (p->>'target')::uuid and meeting_id = me.meeting_id and not is_host;
    elsif action = 'lock' then
      update alapon.meetings set locked = coalesce((p->>'locked')::boolean, true) where id = me.meeting_id;
    else
      update alapon.meetings set status = 'ended', ended_at = now(), locked = false where id = me.meeting_id;
      update alapon.participants set left_at = now() where meeting_id = me.meeting_id and left_at is null;
    end if;
    return '{"ok":true}';
  end if;
  return '{"error":"unknown_action"}';
exception when raise_exception then
  if sqlerrm = 'auth' then return '{"error":"auth"}'; end if;
  raise;
end $$;

revoke all on all functions in schema alapon from public, anon, authenticated;

-- The first administrator (login "admin") was created once by hand; change its password from the app (Settings).
