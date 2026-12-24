-- Apply with the app release that has the class alarm.
-- When the office changes a student's teacher, days, time, name or status, the teacher's phone is told at once
-- and sets its alarms again. Without this the phone still looks every hour, 5 minutes before and at class time.
create or replace function public.class_alarm_push() returns trigger
language plpgsql security definer set search_path to '' as $$
declare v_secret text; v_profile uuid;
begin
  if tg_op = 'UPDATE' and (new.teacher_id, new.class_days, new.class_time, new.status, new.full_name)
     is not distinct from (old.teacher_id, old.class_days, old.class_time, old.status, old.full_name) then return new; end if;
  select value into v_secret from public.live_secrets where key = 'push_hook_secret';
  for v_profile in
    select distinct t.profile_id from public.teachers t
    where t.profile_id is not null and t.id in (new.teacher_id, case when tg_op = 'UPDATE' then old.teacher_id end)
  loop
    -- a silent push: the app sets its alarms again, older versions ignore it
    perform net.http_post(
      url := 'https://zbyzvzutudyxhecuytzo.supabase.co/functions/v1/live-push',
      body := jsonb_build_object('kind', 'test', 'profile_id', v_profile),
      headers := jsonb_build_object('Content-Type', 'application/json', 'x-live-secret', v_secret),
      timeout_milliseconds := 10000);
  end loop;
  return new;
exception when others then return new; -- saving a student must never fail because of a push
end $$;
revoke all on function public.class_alarm_push() from public, anon, authenticated;

create trigger students_class_alarm after insert or update of teacher_id, class_days, class_time, status, full_name
  on public.students for each row execute function public.class_alarm_push();
