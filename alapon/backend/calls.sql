-- আলাপন: direct calls between members (WhatsApp-style ringing). Uses the same meeting engine:
-- every call is a hidden meeting (is_call) whose number + password only the server hands out.
-- Any answer may carry `_push` ({tokens, data}); the edge function sends it with Firebase and removes it.

-- every member also has a private realtime inbox (alter table alapon.hosts add column inbox uuid not null default gen_random_uuid())
create or replace function alapon._push(ids uuid[], data jsonb) returns jsonb
language sql as $$
  select case when ids is null or cardinality(ids) = 0 then null else jsonb_build_object(
    'tokens', coalesce((select jsonb_agg(token) from alapon.push_tokens where host_id = any(ids)), '[]'::jsonb),
    'inboxes', coalesce((select jsonb_agg('alapon-inbox:' || inbox) from alapon.hosts where id = any(ids)), '[]'::jsonb),
    'data', data) end
$$;

create or replace function alapon._call_state(mid uuid) returns jsonb
language sql as $$
  select jsonb_build_object(
    'call_id', c.id, 'status', c.status, 'video', c.video,
    'ringing', (select count(*) from alapon.call_members where call_id = c.id and status = 'ringing'),
    'answered', (select count(*) from alapon.call_members where call_id = c.id and status = 'answered'),
    'declined', (select count(*) from alapon.call_members where call_id = c.id and status = 'declined'),
    'ringing_names', (select coalesce(jsonb_agg(h.name), '[]') from alapon.call_members cm join alapon.hosts h on h.id = cm.host_id
                      where cm.call_id = c.id and cm.status = 'ringing'))
  from alapon.calls c where c.meeting_id = mid order by c.created_at desc limit 1
$$;

-- people who did not pick up within 50 s count as missed; returns a push for their "missed call" notice
create or replace function alapon._expire_rings(mid uuid) returns jsonb
language plpgsql as $$
declare ids uuid[]; cid uuid; who text;
begin
  with x as (
    update alapon.call_members set status = 'missed'
     where status = 'ringing' and at < now() - interval '60 seconds'
       and call_id in (select id from alapon.calls where meeting_id = mid)
    returning host_id, call_id)
  select array_agg(host_id), max(call_id::text)::uuid into ids, cid from x;
  update alapon.calls c set status = 'missed', ended_at = now()
   where c.meeting_id = mid and c.status = 'ringing'
     and not exists(select 1 from alapon.call_members where call_id = c.id and status in ('ringing','answered'));
  if ids is null then return null; end if;
  select h.name into who from alapon.calls c join alapon.hosts h on h.id = c.caller_id where c.id = cid;
  return alapon._push(ids, jsonb_build_object('type','call_end','call_id',cid,'missed','1','caller_name',coalesce(who,'')));
end $$;

-- after somebody leaves: a call with nobody left in it is over
create or replace function alapon._after_leave(mid uuid) returns jsonb
language plpgsql as $$
declare ids uuid[]; cid uuid; who text;
begin
  if not exists(select 1 from alapon.meetings where id = mid and is_call) then return null; end if;
  if exists(select 1 from alapon.participants where meeting_id = mid and left_at is null and not kicked
            and last_seen > now() - interval '45 seconds') then return null; end if;
  update alapon.meetings set status = 'ended', ended_at = now() where id = mid and status = 'open';
  with x as (
    update alapon.call_members set status = 'missed'
     where status = 'ringing' and call_id in (select id from alapon.calls where meeting_id = mid)
    returning host_id, call_id)
  select array_agg(host_id), max(call_id::text)::uuid into ids, cid from x;
  update alapon.calls set status = case when status = 'ringing' then 'missed' when status = 'answered' then 'ended' else status end,
         ended_at = coalesce(ended_at, now()) where meeting_id = mid;
  if ids is null then return null; end if;
  select h.name into who from alapon.calls c join alapon.hosts h on h.id = c.caller_id where c.id = cid;
  return alapon._push(ids, jsonb_build_object('type','call_end','call_id',cid,'missed','1','caller_name',coalesce(who,'')));
end $$;

create or replace function alapon.calls_api(action text, p jsonb) returns jsonb
language plpgsql as $$
declare
  h alapon.hosts; c alapon.calls; m alapon.meetings; me alapon.participants; cm alapon.call_members;
  ids uuid[]; newcode text; n int; ringing_ids uuid[];
begin
  if action = 'members' then
    h := alapon._host(p->>'token');
    return jsonb_build_object('members', coalesce((select jsonb_agg(jsonb_build_object('id',x.id,'name',x.name,'login',x.login,'is_admin',x.is_admin)
      order by x.name) from alapon.hosts x where x.active and x.id <> h.id), '[]'));

  elsif action = 'push_token' then
    h := alapon._host(p->>'token');
    if coalesce(p->>'push','') = '' then return '{"error":"missing"}'; end if;
    insert into alapon.push_tokens(token, host_id) values (p->>'push', h.id)
      on conflict (token) do update set host_id = excluded.host_id, updated_at = now();
    return '{"ok":true}';

  elsif action = 'push_remove' then
    delete from alapon.push_tokens where token = p->>'push';
    return '{"ok":true}';

  -- ring one or more members
  elsif action = 'call_start' then
    h := alapon._host(p->>'token');
    select array_agg(x.id) into ids from alapon.hosts x
     where x.active and x.id <> h.id and x.id::text in (select jsonb_array_elements_text(coalesce(p->'to','[]')));
    if ids is null then return '{"error":"missing"}'; end if;
    if cardinality(ids) > 5 then return '{"error":"full"}'; end if;
    loop
      newcode := (100000000 + floor(random()*900000000))::bigint::text;
      exit when not exists(select 1 from alapon.meetings where meetings.code = newcode);
    end loop;
    insert into alapon.meetings(code, password, title, host_id, hidden, is_call)
      values (newcode, encode(extensions.gen_random_bytes(6),'hex'), h.name, h.id, true, true) returning * into m;
    insert into alapon.calls(meeting_id, caller_id, video) values (m.id, h.id, coalesce((p->>'video')::boolean, true)) returning * into c;
    insert into alapon.call_members(call_id, host_id, invited_by) select c.id, unnest(ids), h.id;
    return jsonb_build_object('call_id', c.id, 'code', m.code, 'password', m.password, 'video', c.video,
      'names', (select jsonb_agg(name) from alapon.hosts where id = any(ids)),
      '_push', alapon._push(ids, jsonb_build_object('type','call','call_id',c.id,'caller_name',h.name,'video',c.video::text,
               'group', (cardinality(ids) > 1)::text)));

  -- ring more members into the meeting/call I am in
  elsif action = 'call_invite' then
    h := alapon._host(p->>'token');
    me := alapon._part(p);
    select * into m from alapon.meetings where id = me.meeting_id and status = 'open';
    if m.id is null then return '{"error":"ended"}'; end if;
    select array_agg(x.id) into ids from alapon.hosts x
     where x.active and x.id <> h.id and x.id::text in (select jsonb_array_elements_text(coalesce(p->'to','[]')));
    if ids is null then return '{"error":"missing"}'; end if;
    select * into c from alapon.calls where meeting_id = m.id order by created_at desc limit 1;
    if c.id is null then
      insert into alapon.calls(meeting_id, caller_id, video, status, answered_at) values (m.id, h.id, true, 'answered', now()) returning * into c;
    end if;
    select count(*) into n from alapon.participants where meeting_id = m.id and left_at is null and not kicked and last_seen > now() - interval '45 seconds';
    n := n + (select count(*) from alapon.call_members where call_id = c.id and status = 'ringing' and host_id <> all(ids));
    if n + cardinality(ids) > m.max_people then return jsonb_build_object('error','full'); end if;
    insert into alapon.call_members(call_id, host_id, invited_by) select c.id, unnest(ids), h.id
      on conflict (call_id, host_id) do update set status = 'ringing', at = now(), invited_by = excluded.invited_by;
    return jsonb_build_object('ok', true, 'call_id', c.id,
      '_push', alapon._push(ids, jsonb_build_object('type','call','call_id',c.id,'caller_name',h.name,'video',c.video::text,'group','true')));

  elsif action = 'call_answer' then
    h := alapon._host(p->>'token');
    select * into c from alapon.calls where id = nullif(p->>'call_id','')::uuid;
    select * into cm from alapon.call_members where call_id = c.id and host_id = h.id;
    if c.id is null or cm.call_id is null then return '{"error":"not_found"}'; end if;
    select * into m from alapon.meetings where id = c.meeting_id;
    if p->>'answer' = 'accept' then
      if m.status <> 'open' or c.status in ('missed','cancelled','ended','declined') then return '{"error":"call_over"}'; end if;
      update alapon.call_members set status = 'answered' where call_id = c.id and host_id = h.id;
      update alapon.calls set status = 'answered', answered_at = coalesce(answered_at, now()) where id = c.id;
      return jsonb_build_object('code', m.code, 'password', m.password, 'video', c.video, 'title', m.title);
    else
      update alapon.call_members set status = 'declined' where call_id = c.id and host_id = h.id and status = 'ringing';
      update alapon.calls x set status = 'declined', ended_at = now()
       where x.id = c.id and x.status = 'ringing'
         and not exists(select 1 from alapon.call_members where call_id = x.id and status in ('ringing','answered'));
      return '{"ok":true}';
    end if;

  -- the caller stops ringing (gave up or hung up before anyone answered)
  elsif action = 'call_cancel' then
    h := alapon._host(p->>'token');
    select * into c from alapon.calls where id = nullif(p->>'call_id','')::uuid;
    if c.id is null then return '{"error":"not_found"}'; end if;
    with x as (update alapon.call_members set status = 'missed' where call_id = c.id and status = 'ringing' returning host_id)
      select array_agg(host_id) into ringing_ids from x;
    update alapon.calls set status = case when p->>'reason' = 'missed' then 'missed' else 'cancelled' end, ended_at = now()
     where id = c.id and status = 'ringing';
    return jsonb_build_object('ok', true, '_push', alapon._push(ringing_ids,
      jsonb_build_object('type','call_end','call_id',c.id,'missed','1','caller_name',h.name)));

  elsif action = 'call_history' then
    h := alapon._host(p->>'token');
    return jsonb_build_object('calls', coalesce((select jsonb_agg(t.r order by (t.r->>'at') desc) from (
      select jsonb_build_object('id', k.id, 'at', k.created_at, 'video', k.video,
        'outgoing', k.caller_id = h.id,
        'status', case when k.caller_id = h.id then k.status
                       else (select status from alapon.call_members where call_id = k.id and host_id = h.id) end,
        'names', case when k.caller_id = h.id
                      then (select coalesce(jsonb_agg(x.name), '[]') from alapon.call_members y join alapon.hosts x on x.id = y.host_id where y.call_id = k.id)
                      else jsonb_build_array((select name from alapon.hosts where id = k.caller_id)) end,
        'ids', case when k.caller_id = h.id
                    then (select coalesce(jsonb_agg(y.host_id), '[]') from alapon.call_members y where y.call_id = k.id)
                    else jsonb_build_array(k.caller_id) end,
        'seconds', case when k.answered_at is null then 0 else extract(epoch from coalesce(k.ended_at, now()) - k.answered_at)::int end
      ) as r
      from alapon.calls k
      where (k.caller_id = h.id or exists(select 1 from alapon.call_members where call_id = k.id and host_id = h.id))
        and exists(select 1 from alapon.meetings where id = k.meeting_id and is_call)
      order by k.created_at desc limit 80) t), '[]'));
  end if;
  return '{"error":"unknown_action"}';
exception when raise_exception then
  if sqlerrm = 'auth' then return '{"error":"auth"}'; end if;
  raise;
end $$;

revoke all on all functions in schema alapon from public, anon, authenticated;
