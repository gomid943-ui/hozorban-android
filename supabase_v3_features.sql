-- Hozorban v3 (پنل مدیریتی شرکت برج ایمن رو اختر)
-- Run ONCE in Supabase > SQL Editor (safe to run again).
-- Run it AFTER: supabase_v2_features.sql, supabase_payslip_settings_tasks.sql, supabase_holidays.sql,
--               supabase_leave_policy.sql, supabase_sms_outbox.sql (they create employees, work_zones, assigned_tasks,
--               company_holidays, sms_log / sms_to_admin, my_employee_id, is_admin ...).
--
-- What this file adds
--   1) roles (supervisor / technical lead), contract employees, birthdays, delete-employee
--   2) holiday work requests (manager asks an employee to work on an official holiday)
--   3) zone categories + exit boundary (default 1 km) -> automatic exit / re-entry
--   4) GPS switched off by the employee for 10 minutes -> automatic exit, GPS back -> automatic re-entry
--   5) forgotten check-out -> overtime question (employee chooses how many hours)
--   6) in-app notifications + SMS to employee / supervisor / manager for leave, mission, task and GPS events
--   7) timed tasks (deadline, 90% warning, extension request, +/- score)
--   8) marketing (buildings under construction)

-- =====================================================================================================
-- 0) helpers
-- =====================================================================================================
alter table public.employees add column if not exists role text not null default 'employee';
alter table public.employees add column if not exists employment_type text not null default 'regular';
alter table public.employees add column if not exists birth_date date;
alter table public.employees add column if not exists birth_jmonth int;
alter table public.employees add column if not exists birth_jday int;
alter table public.employees add column if not exists supervisor_id bigint;
alter table public.employees add column if not exists contract_end date;
do $$ begin
  alter table public.employees add constraint employees_role_chk check (role in ('employee', 'supervisor', 'technical'));
exception when duplicate_object then null; end $$;
do $$ begin
  alter table public.employees add constraint employees_employment_chk check (employment_type in ('regular', 'contract'));
exception when duplicate_object then null; end $$;

-- the sms_log "kind" column may have an old CHECK list; new kinds are used below
alter table public.sms_log drop constraint if exists sms_log_kind_check;

create or replace function public.is_supervisor()
returns boolean language sql security definer stable set search_path = public as $$
  select exists (select 1 from public.employees e
                  where e.user_id = auth.uid() and e.role in ('supervisor', 'technical') and coalesce(e.is_active, true));
$$;
create or replace function public.is_staff()
returns boolean language sql security definer stable set search_path = public as $$
  select public.is_admin() or public.is_supervisor();
$$;
revoke all on function public.is_supervisor() from public, anon;
revoke all on function public.is_staff() from public, anon;
grant execute on function public.is_supervisor() to authenticated;
grant execute on function public.is_staff() to authenticated;

-- 'admin' | 'supervisor' | 'technical' | 'employee'
create or replace function public.my_staff_role()
returns text language plpgsql security definer stable set search_path = public as $$
declare v text;
begin
  if public.is_admin() then return 'admin'; end if;
  select e.role into v from public.employees e where e.user_id = auth.uid() limit 1;
  return coalesce(v, 'employee');
end;
$$;
revoke all on function public.my_staff_role() from public, anon;
grant execute on function public.my_staff_role() to authenticated;

-- Gregorian date -> "1405/09/13" (digits are Latin; used in SMS texts)
create or replace function public.to_jalali(p_date date)
returns text language plpgsql immutable as $$
declare
  gy int := extract(year from p_date)::int; gm int := extract(month from p_date)::int; gd int := extract(day from p_date)::int;
  g_d_m int[] := array[0,31,59,90,120,151,181,212,243,273,304,334];
  gy2 int; days int; jy int; jm int; jd int;
begin
  gy2 := case when gm > 2 then gy + 1 else gy end;
  days := 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + g_d_m[gm];
  jy := -1595 + (33 * (days / 12053));
  days := days % 12053;
  jy := jy + 4 * (days / 1461);
  days := days % 1461;
  if days > 365 then
    jy := jy + ((days - 1) / 365);
    days := (days - 1) % 365;
  end if;
  if days < 186 then
    jm := 1 + (days / 31); jd := 1 + (days % 31);
  else
    jm := 7 + ((days - 186) / 30); jd := 1 + ((days - 186) % 30);
  end if;
  return lpad(jy::text, 4, '0') || '/' || lpad(jm::text, 2, '0') || '/' || lpad(jd::text, 2, '0');
end;
$$;
create or replace function public.fa_dt(p_ts timestamptz)
returns text language sql immutable as $$
  select public.to_jalali((p_ts at time zone 'Asia/Tehran')::date) || ' ساعت ' || to_char(p_ts at time zone 'Asia/Tehran', 'HH24:MI');
$$;

-- =====================================================================================================
-- 1) employees: staff list for supervisors, extra fields for the manager, delete employee
-- =====================================================================================================
create or replace function public.staff_employee_list()
returns table (id bigint, full_name text, is_active boolean, role text, supervisor_id bigint)
language plpgsql security definer stable set search_path = public as $$
begin
  if not public.is_staff() then raise exception 'فقط مدیر یا سرپرست'; end if;
  return query select e.id::bigint, e.full_name::text, coalesce(e.is_active, true), e.role::text, e.supervisor_id
                 from public.employees e order by e.full_name;
end;
$$;
revoke all on function public.staff_employee_list() from public, anon;
grant execute on function public.staff_employee_list() to authenticated;

create or replace function public.admin_list_employee_extras()
returns table (id bigint, role text, employment_type text, birth_date date, birth_jmonth int, birth_jday int,
               supervisor_id bigint, contract_end date)
language plpgsql security definer stable set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'فقط مدیر'; end if;
  return query select e.id::bigint, e.role::text, e.employment_type::text, e.birth_date, e.birth_jmonth, e.birth_jday,
                      e.supervisor_id, e.contract_end
                 from public.employees e;
end;
$$;
revoke all on function public.admin_list_employee_extras() from public, anon;
grant execute on function public.admin_list_employee_extras() to authenticated;

create or replace function public.admin_set_employee_extras(
  p_id bigint, p_role text, p_employment_type text, p_birth_date date, p_birth_jmonth int, p_birth_jday int,
  p_supervisor_id bigint, p_contract_end date)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'فقط مدیر'; end if;
  if p_role not in ('employee', 'supervisor', 'technical') then raise exception 'نقش نامعتبر است.'; end if;
  if p_employment_type not in ('regular', 'contract') then raise exception 'نوع همکاری نامعتبر است.'; end if;
  update public.employees
     set role = p_role, employment_type = p_employment_type, birth_date = p_birth_date,
         birth_jmonth = p_birth_jmonth, birth_jday = p_birth_jday,
         supervisor_id = case when p_supervisor_id = p_id then null else p_supervisor_id end,
         contract_end = case when p_employment_type = 'contract' then p_contract_end else null end
   where id = p_id;
  if not found then raise exception 'کارمند پیدا نشد.'; end if;
end;
$$;
revoke all on function public.admin_set_employee_extras(bigint, text, text, date, int, int, bigint, date) from public, anon;
grant execute on function public.admin_set_employee_extras(bigint, text, text, date, int, int, bigint, date) to authenticated;

-- Permanently deletes an employee, his login and everything that belongs to him (attendance, schedules, requests ...).
create or replace function public.admin_delete_employee(p_id bigint)
returns jsonb language plpgsql security definer set search_path = public as $$
declare
  v_user uuid; pending text[]; still text[]; tbl text; pass int;
begin
  if not public.is_admin() then raise exception 'فقط مدیر'; end if;
  select e.user_id into v_user from public.employees e where e.id = p_id;
  if not found then raise exception 'کارمند پیدا نشد.'; end if;

  update public.employees set supervisor_id = null where supervisor_id = p_id;

  select array_agg(c.table_name::text) into pending
    from information_schema.columns c
    join information_schema.tables t on t.table_schema = c.table_schema and t.table_name = c.table_name and t.table_type = 'BASE TABLE'
   where c.table_schema = 'public' and c.column_name = 'employee_id' and c.table_name <> 'employees';

  -- tables reference each other (pings -> attendance events ...): retry the failed ones a few times
  for pass in 1..6 loop
    exit when pending is null or coalesce(array_length(pending, 1), 0) = 0;
    still := '{}';
    foreach tbl in array pending loop
      begin
        execute format('delete from public.%I where employee_id = $1', tbl) using p_id;
      exception when others then
        still := still || tbl;
      end;
    end loop;
    pending := still;
  end loop;
  if pending is not null and coalesce(array_length(pending, 1), 0) > 0 then
    raise exception 'حذف کامل ممکن نشد؛ جدول‌های وابسته: %', array_to_string(pending, ', ');
  end if;

  delete from public.employees where id = p_id;
  if v_user is not null then
    begin
      delete from auth.users where id = v_user;
    exception when others then
      null;   -- the login stays but has no employee record, so it cannot be used
    end;
  end if;
  return jsonb_build_object('success', true);
end;
$$;
revoke all on function public.admin_delete_employee(bigint) from public, anon;
grant execute on function public.admin_delete_employee(bigint) to authenticated;

-- =====================================================================================================
-- 2) official holidays: manager can ask an employee to work on a holiday
-- =====================================================================================================
create table if not exists public.holiday_work_requests (
  employee_id bigint not null,
  work_date date not null,
  note text,
  created_at timestamptz not null default now(),
  primary key (employee_id, work_date)
);
alter table public.holiday_work_requests enable row level security;
drop policy if exists "hwr admin" on public.holiday_work_requests;
create policy "hwr admin" on public.holiday_work_requests for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
drop policy if exists "hwr own read" on public.holiday_work_requests;
create policy "hwr own read" on public.holiday_work_requests for select to authenticated
  using (employee_id = public.my_employee_id() or public.is_supervisor());
grant select, insert, update, delete on public.holiday_work_requests to authenticated;
grant all on public.holiday_work_requests to service_role;

-- =====================================================================================================
-- 3) zone categories + exit boundary
-- =====================================================================================================
alter table public.work_zones add column if not exists category text not null default 'employee';
alter table public.work_zones add column if not exists exit_buffer_m int default 1000;
do $$ begin
  alter table public.work_zones add constraint work_zones_category_chk
    check (category in ('employee', 'inspection', 'elevator_building', 'elevator_service', 'construction'));
exception when duplicate_object then null; end $$;
do $$ begin
  alter table public.work_zones add constraint work_zones_exit_chk check (exit_buffer_m is null or exit_buffer_m between 0 and 50000);
exception when duplicate_object then null; end $$;

-- Only zones of the category "محدوده کارمندان" restrict check-in (other categories are location registers).
create or replace function public.enforce_checkin_zone()
returns trigger language plpgsql security definer set search_path = public as $$
begin
  if NEW.event_type::text <> 'check_in' then return NEW; end if;
  if not exists (
    select 1 from public.employee_zones ez
    join public.work_zones z on z.id = ez.zone_id and z.is_active and z.category = 'employee'
    where ez.employee_id = NEW.employee_id
  ) then
    return NEW;
  end if;
  if NEW.latitude is null or NEW.longitude is null then
    raise exception 'برای ثبت ورود، موقعیت مکانی لازم است.';
  end if;
  if not exists (
    select 1 from public.employee_zones ez
    join public.work_zones z on z.id = ez.zone_id and z.is_active and z.category = 'employee'
    where ez.employee_id = NEW.employee_id
      and public.geo_distance_m(NEW.latitude, NEW.longitude, z.latitude, z.longitude) <= z.radius_m
  ) then
    raise exception 'شما خارج از محدودهٔ مجاز هستید؛ ثبت ورود فقط داخل محدودهٔ تعیین‌شده برای شما ممکن است.';
  end if;
  return NEW;
end;
$$;

-- 'none|' no zone with an exit boundary | 'inside|name' within the radius | 'near|name' between radius and boundary | 'outside|name'
create or replace function public._zone_state(p_emp bigint, p_lat double precision, p_lng double precision)
returns text language plpgsql security definer stable set search_path = public as $$
declare v_n int; v_in boolean; v_near boolean; v_name text;
begin
  select count(*), coalesce(bool_or(q.d <= q.radius_m), false), coalesce(bool_or(q.d <= q.radius_m + q.buf), false),
         (array_agg(q.name order by q.d - q.radius_m))[1]
    into v_n, v_in, v_near, v_name
    from (
      select z.name, z.radius_m, z.exit_buffer_m as buf,
             public.geo_distance_m(p_lat, p_lng, z.latitude, z.longitude) as d
        from public.employee_zones ez
        join public.work_zones z on z.id = ez.zone_id and z.is_active and z.category = 'employee' and z.exit_buffer_m is not null
       where ez.employee_id = p_emp
    ) q;
  if coalesce(v_n, 0) = 0 then return 'none|'; end if;
  if v_in then return 'inside|' || coalesce(v_name, ''); end if;
  if v_near then return 'near|' || coalesce(v_name, ''); end if;
  return 'outside|' || coalesce(v_name, '');
end;
$$;
revoke all on function public._zone_state(bigint, double precision, double precision) from public, anon, authenticated;

-- =====================================================================================================
-- 4) automatic exit / re-entry
-- =====================================================================================================
create table if not exists public.auto_exit_state (
  employee_id bigint primary key,
  kind text not null,                 -- out_of_zone | gps_off
  since timestamptz not null default now(),
  last_lat double precision,
  last_lng double precision
);
alter table public.auto_exit_state enable row level security;
drop policy if exists "auto_exit admin read" on public.auto_exit_state;
create policy "auto_exit admin read" on public.auto_exit_state for select to authenticated using (public.is_staff());
grant select on public.auto_exit_state to authenticated;
grant all on public.auto_exit_state to service_role;

-- a manual check-in cancels a waiting automatic re-entry
create or replace function public.trg_clear_auto_exit()
returns trigger language plpgsql security definer set search_path = public as $$
begin
  if NEW.event_type::text = 'check_in' then
    delete from public.auto_exit_state where employee_id = NEW.employee_id;
  end if;
  return NEW;
exception when others then
  return NEW;
end;
$$;
drop trigger if exists attendance_events_clear_auto_exit on public.attendance_events;
create trigger attendance_events_clear_auto_exit after insert on public.attendance_events
  for each row execute function public.trg_clear_auto_exit();

-- id (as text) of the open check-in of an employee, or null
create or replace function public._open_check_in(p_emp bigint)
returns text language sql security definer stable set search_path = public as $$
  select ci.id::text
    from public.attendance_events ci
   where ci.employee_id = p_emp
     and ci.event_type::text = 'check_in'
     and ci.occurred_at > now() - interval '24 hours'
     and not exists (select 1 from public.attendance_events nx
                      where nx.employee_id = ci.employee_id and nx.event_type::text = 'check_in' and nx.occurred_at > ci.occurred_at)
     and not exists (select 1 from public.attendance_events co
                      where co.check_in_event_id = ci.id and co.event_type::text = 'check_out')
   order by ci.occurred_at desc
   limit 1;
$$;
revoke all on function public._open_check_in(bigint) from public, anon, authenticated;

create or replace function public._last_location(p_emp bigint, p_in text)
returns jsonb language plpgsql security definer stable set search_path = public as $$
declare lat double precision; lng double precision;
begin
  select p.latitude, p.longitude into lat, lng
    from public.attendance_location_pings p
   where p.check_in_event_id::text = p_in
   order by p.recorded_at desc limit 1;
  if lat is null then
    select e.latitude, e.longitude into lat, lng from public.attendance_events e where e.id::text = p_in;
  end if;
  return jsonb_build_object('lat', lat, 'lng', lng);
end;
$$;
revoke all on function public._last_location(bigint, text) from public, anon, authenticated;

-- moves the newest check-out of an employee back to the given time (best effort)
create or replace function public._backdate_last_checkout(p_emp bigint, p_ts timestamptz)
returns void language plpgsql security definer set search_path = public as $$
begin
  update public.attendance_events
     set occurred_at = p_ts
   where id = (select x.id from public.attendance_events x
                where x.employee_id = p_emp and x.event_type::text = 'check_out' order by x.occurred_at desc limit 1)
     and occurred_at > p_ts;
exception when others then
  null;
end;
$$;
revoke all on function public._backdate_last_checkout(bigint, timestamptz) from public, anon, authenticated;

-- ---------------------------------------------------------------- notifications + SMS (needed below)
create table if not exists public.app_notifications (
  id bigint generated always as identity primary key,
  to_employee_id bigint,
  to_admin boolean not null default false,
  kind text not null,
  title text,
  body text,
  created_at timestamptz not null default now(),
  read_at timestamptz
);
create index if not exists app_notifications_emp_idx on public.app_notifications (to_employee_id, created_at desc);
create index if not exists app_notifications_admin_idx on public.app_notifications (to_admin, created_at desc);
alter table public.app_notifications enable row level security;
drop policy if exists "app_notifications read" on public.app_notifications;
create policy "app_notifications read" on public.app_notifications for select to authenticated
  using (to_employee_id = public.my_employee_id() or (to_admin and public.is_admin()));
drop policy if exists "app_notifications mark read" on public.app_notifications;
create policy "app_notifications mark read" on public.app_notifications for update to authenticated
  using (to_employee_id = public.my_employee_id() or (to_admin and public.is_admin()))
  with check (to_employee_id = public.my_employee_id() or (to_admin and public.is_admin()));
grant select, update on public.app_notifications to authenticated;
grant all on public.app_notifications to service_role;

create or replace function public._sms_queue(p_kind text, p_employee bigint, p_phone text, p_text text)
returns void language plpgsql security definer set search_path = public, extensions as $$
declare s public.sms_settings; v_id bigint;
begin
  if coalesce(btrim(p_phone), '') = '' then return; end if;
  select * into s from public.sms_settings where id = 1;
  if s.id is null or not s.enabled then return; end if;
  insert into public.sms_log (kind, employee_id, to_phone, message, status)
  values (p_kind, p_employee, btrim(p_phone), p_text, 'pending') returning id into v_id;
  begin
    if coalesce(s.project_url, '') <> '' then
      perform net.http_post(
        url := rtrim(s.project_url, '/') || '/functions/v1/send-sms',
        headers := jsonb_build_object('Content-Type', 'application/json', 'x-sms-secret', s.webhook_secret),
        body := jsonb_build_object('id', v_id));
    end if;
  exception when others then null;
  end;
exception when others then
  null;
end;
$$;
revoke all on function public._sms_queue(text, bigint, text, text) from public, anon, authenticated;

-- One event -> in-app message + SMS for the employee, his supervisor(s) and (optionally) the manager.
--   p_text        text for the employee          p_staff_text   text for supervisors / manager (default = p_text)
--   p_admin_inapp in-app message for the manager p_admin_sms    SMS to the manager (set false when an older trigger already sends it)
--   p_notify_supervisors  false = only the employee (and the manager if asked) is told
create or replace function public.notify_event(
  p_kind text, p_employee bigint, p_title text, p_text text,
  p_admin_inapp boolean default true, p_admin_sms boolean default false, p_staff_text text default null,
  p_notify_supervisors boolean default true)
returns void language plpgsql security definer set search_path = public as $$
declare r record; v_phone text; v_staff text := coalesce(p_staff_text, p_text); v_sup bigint;
begin
  if p_employee is not null then
    insert into public.app_notifications (to_employee_id, kind, title, body) values (p_employee, p_kind, p_title, p_text);
    begin
      execute 'select phone from public.employees where id = $1' into v_phone using p_employee;
    exception when others then v_phone := null;
    end;
    perform public._sms_queue(p_kind, p_employee, v_phone, p_text);
    select e.supervisor_id into v_sup from public.employees e where e.id = p_employee;
  end if;

  for r in
    select e.id from public.employees e
     where p_notify_supervisors and coalesce(e.is_active, true) and e.role in ('supervisor', 'technical')
       and e.id is distinct from p_employee
       and (v_sup is null or e.id = v_sup)
  loop
    insert into public.app_notifications (to_employee_id, kind, title, body) values (r.id, p_kind, p_title, v_staff);
    begin
      execute 'select phone from public.employees where id = $1' into v_phone using r.id;
    exception when others then v_phone := null;
    end;
    perform public._sms_queue(p_kind, r.id, v_phone, v_staff);
  end loop;

  if p_admin_inapp then
    insert into public.app_notifications (to_admin, kind, title, body) values (true, p_kind, p_title, v_staff);
  end if;
  if p_admin_sms then
    begin
      perform public.sms_to_admin(p_kind, p_employee, v_staff);
    exception when others then null;
    end;
  end if;
exception when others then
  null;     -- notifications must never break the action that caused them
end;
$$;
revoke all on function public.notify_event(text, bigint, text, text, boolean, boolean, text, boolean) from public, anon, authenticated;

create or replace function public._emp_name(p_emp bigint)
returns text language sql security definer stable set search_path = public as $$
  select coalesce((select e.full_name::text from public.employees e where e.id = p_emp), 'کارمند');
$$;
revoke all on function public._emp_name(bigint) from public, anon, authenticated;

-- ---------------------------------------------------------------- location ping with automatic exit / re-entry
create or replace function public._try_auto_reentry(p_emp bigint, p_lat double precision, p_lng double precision)
returns jsonb language plpgsql security definer set search_path = public as $$
declare s public.auto_exit_state; v_end time; v_res jsonb; v_zone text; v_now_t time := (now() at time zone 'Asia/Tehran')::time;
begin
  select * into s from public.auto_exit_state where employee_id = p_emp;
  if s.employee_id is null then
    return jsonb_build_object('success', false, 'reason', 'no_open_check_in');
  end if;
  if s.since < now() - interval '14 hours' then
    delete from public.auto_exit_state where employee_id = p_emp;
    return jsonb_build_object('success', false, 'reason', 'no_open_check_in');
  end if;

  -- the planned shift of today is over: do not check in again
  begin
    select max(m.end_time) into v_end from public.monthly_work_schedules m
     where m.employee_id = p_emp and m.schedule_date = (now() at time zone 'Asia/Tehran')::date
       and m.status = 'work' and m.end_time > m.start_time;
  exception when others then v_end := null;
  end;
  if v_end is not null and v_now_t > v_end then
    delete from public.auto_exit_state where employee_id = p_emp;
    return jsonb_build_object('success', false, 'reason', 'no_open_check_in', 'note', 'shift_over');
  end if;

  if s.kind = 'out_of_zone' then
    v_zone := public._zone_state(p_emp, p_lat, p_lng);
    if split_part(v_zone, '|', 1) not in ('inside', 'none') then
      return jsonb_build_object('success', false, 'reason', 'auto_exited', 'kind', s.kind);
    end if;
  end if;

  begin
    v_res := public.record_attendance(p_event_type => 'check_in', p_latitude => p_lat, p_longitude => p_lng)::jsonb;
    if coalesce(v_res ->> 'success', '') <> 'true' then raise exception 'check-in refused'; end if;
    delete from public.auto_exit_state where employee_id = p_emp;
    perform public.notify_event('auto_reentry', p_emp, 'ورود مجدد ثبت شد',
      case when s.kind = 'out_of_zone' then 'به محدوده بازگشتید؛ ورود مجدد شما ثبت شد.' else 'GPS روشن شد؛ ورود مجدد شما ثبت شد.' end,
      true, false,
      public._emp_name(p_emp) || ': ورود مجدد ثبت شد (' || case when s.kind = 'out_of_zone' then 'بازگشت به محدوده' else 'روشن‌شدن GPS' end || ').');
    return jsonb_build_object('success', true, 'reentered', true);
  exception when others then
    return jsonb_build_object('success', false, 'reason', 'auto_exited', 'kind', s.kind);
  end;
end;
$$;
revoke all on function public._try_auto_reentry(bigint, double precision, double precision) from public, anon, authenticated;

create or replace function public.record_location_ping(
  p_latitude double precision, p_longitude double precision, p_accuracy double precision default null)
returns jsonb language plpgsql security definer set search_path = public as $$
declare
  v_emp_id public.employees.id%type;
  v_active boolean;
  v_in_id public.attendance_events.id%type;
  v_state text;
  v_on_mission boolean := false;
  v_res jsonb;
begin
  if auth.uid() is null then raise exception 'ورود شما تأیید نشد؛ دوباره وارد شوید.'; end if;
  select e.id, e.is_active into v_emp_id, v_active from public.employees e where e.user_id = auth.uid();
  if v_emp_id is null then raise exception 'برای این حساب، پرونده کارمندی پیدا نشد.'; end if;
  if v_active is false then raise exception 'حساب شما غیرفعال شده است؛ با مدیر مجموعه تماس بگیرید.'; end if;
  if p_latitude is null or p_longitude is null or p_latitude not between -90 and 90 or p_longitude not between -180 and 180 then
    raise exception 'مختصات نامعتبر است.';
  end if;

  select ci.id into v_in_id
    from public.attendance_events ci
   where ci.employee_id = v_emp_id and ci.event_type::text = 'check_in'
     and ci.occurred_at > now() - interval '24 hours'
     and not exists (select 1 from public.attendance_events nx
                      where nx.employee_id = ci.employee_id and nx.event_type::text = 'check_in' and nx.occurred_at > ci.occurred_at)
     and not exists (select 1 from public.attendance_events co
                      where co.check_in_event_id = ci.id and co.event_type::text = 'check_out')
   order by ci.occurred_at desc limit 1;

  if v_in_id is null then
    -- no open check-in: maybe the employee was checked out automatically and is back now
    return public._try_auto_reentry(v_emp_id::bigint, p_latitude, p_longitude);
  end if;

  update public.gps_alerts set resolved_at = now() where employee_id = v_emp_id and resolved_at is null;

  -- left the zone by more than the boundary (default 1 km): automatic exit
  v_state := public._zone_state(v_emp_id::bigint, p_latitude, p_longitude);
  if split_part(v_state, '|', 1) = 'outside' then
    begin
      select exists (select 1 from public.mission_requests m
                      where m.employee_id = v_emp_id and m.status = 'approved' and now() between m.start_at and m.end_at)
        into v_on_mission;
    exception when others then v_on_mission := false;
    end;
    if not v_on_mission then
      begin
        v_res := public.record_attendance(p_event_type => 'check_out', p_latitude => p_latitude, p_longitude => p_longitude)::jsonb;
        if coalesce(v_res ->> 'success', '') <> 'true' then raise exception 'check-out refused'; end if;
        insert into public.auto_exit_state (employee_id, kind, since, last_lat, last_lng)
        values (v_emp_id::bigint, 'out_of_zone', now(), p_latitude, p_longitude)
        on conflict (employee_id) do update set kind = 'out_of_zone', since = now(), last_lat = excluded.last_lat, last_lng = excluded.last_lng;
        perform public.notify_event('zone_exit', v_emp_id::bigint, 'هشدار خروج از محدوده',
          'شما از محدودهٔ کاری (' || split_part(v_state, '|', 2) || ') خارج شدید و خروج شما ثبت شد. با بازگشت به محدوده، ورود مجدد ثبت می‌شود.',
          true, true,
          'هشدار خروج از محدوده: ' || public._emp_name(v_emp_id::bigint) || ' از محدودهٔ ' || split_part(v_state, '|', 2) || ' خارج شد و خروج ثبت شد.');
        return jsonb_build_object('success', true, 'auto_exit', true, 'reason', 'out_of_zone');
      exception when others then
        null;   -- could not check out: keep the normal ping below
      end;
    end if;
  end if;

  if exists (select 1 from public.attendance_location_pings p
              where p.check_in_event_id = v_in_id and p.recorded_at > now() - interval '60 seconds') then
    return jsonb_build_object('success', true, 'skipped', true);
  end if;
  insert into public.attendance_location_pings (employee_id, check_in_event_id, latitude, longitude, accuracy_m)
  values (v_emp_id, v_in_id, p_latitude, p_longitude, p_accuracy);
  return jsonb_build_object('success', true);
end;
$$;
revoke all on function public.record_location_ping(double precision, double precision, double precision) from public, anon;
grant execute on function public.record_location_ping(double precision, double precision, double precision) to authenticated;

-- The employee switched GPS off himself and it stayed off for 10 minutes -> exit is recorded.
create or replace function public.gps_off_auto_checkout()
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_emp bigint; v_in text; loc jsonb; v_res jsonb;
begin
  v_emp := public.my_employee_id();
  if v_emp is null then raise exception 'برای این حساب، پرونده کارمندی پیدا نشد.'; end if;
  v_in := public._open_check_in(v_emp);
  if v_in is null then return jsonb_build_object('success', false, 'reason', 'no_open_check_in'); end if;
  if not exists (select 1 from public.gps_alerts a
                  where a.employee_id = v_emp and a.kind = 'gps_off' and a.resolved_at is null
                    and a.created_at <= now() - interval '9 minutes') then
    return jsonb_build_object('success', false, 'reason', 'not_due');
  end if;
  loc := public._last_location(v_emp, v_in);
  v_res := public.record_attendance(p_event_type => 'check_out',
             p_latitude => (loc ->> 'lat')::double precision, p_longitude => (loc ->> 'lng')::double precision)::jsonb;
  if coalesce(v_res ->> 'success', '') <> 'true' then
    return jsonb_build_object('success', false, 'reason', 'refused');
  end if;
  insert into public.auto_exit_state (employee_id, kind, since, last_lat, last_lng)
  values (v_emp, 'gps_off', now(), (loc ->> 'lat')::double precision, (loc ->> 'lng')::double precision)
  on conflict (employee_id) do update set kind = 'gps_off', since = now(), last_lat = excluded.last_lat, last_lng = excluded.last_lng;
  perform public.notify_event('gps_auto_exit', v_emp, 'خروج خودکار به‌دلیل قطع GPS',
    'GPS شما بیش از ۱۰ دقیقه خاموش بود و خروج شما ثبت شد. با روشن‌شدن GPS، ورود مجدد ثبت می‌شود.', true, true,
    public._emp_name(v_emp) || ': GPS را بیش از ۱۰ دقیقه خاموش کرد؛ خروج خودکار ثبت شد.');
  return jsonb_build_object('success', true);
end;
$$;
revoke all on function public.gps_off_auto_checkout() from public, anon;
grant execute on function public.gps_off_auto_checkout() to authenticated;

-- =====================================================================================================
-- 5) forgotten check-out -> overtime question
-- =====================================================================================================
create table if not exists public.overtime_plans (
  id bigint generated always as identity primary key,
  employee_id bigint not null,
  check_in_event_id text not null unique,
  hours numeric not null check (hours > 0 and hours <= 12),
  planned_end timestamptz not null,
  created_at timestamptz not null default now()
);
alter table public.overtime_plans enable row level security;
drop policy if exists "overtime read" on public.overtime_plans;
create policy "overtime read" on public.overtime_plans for select to authenticated
  using (employee_id = public.my_employee_id() or public.is_staff());
grant select on public.overtime_plans to authenticated;
grant all on public.overtime_plans to service_role;

create or replace function public._shift_end_ts(p_emp bigint)
returns timestamptz language plpgsql security definer stable set search_path = public as $$
declare v_today date := (now() at time zone 'Asia/Tehran')::date; v_end time; v_hol boolean := false;
begin
  begin
    select exists (select 1 from public.company_holidays h where h.holiday_date = v_today) into v_hol;
    if v_hol and not exists (select 1 from public.holiday_work_requests w where w.employee_id = p_emp and w.work_date = v_today) then
      return null;
    end if;
    select max(m.end_time) into v_end from public.monthly_work_schedules m
     where m.employee_id = p_emp and m.schedule_date = v_today and m.status = 'work' and m.end_time > m.start_time;
  exception when others then
    return null;
  end;
  if v_end is null then return null; end if;
  return ((v_today + v_end) at time zone 'Asia/Tehran');
end;
$$;
revoke all on function public._shift_end_ts(bigint) from public, anon, authenticated;

create or replace function public.my_shift_status()
returns jsonb language plpgsql security definer stable set search_path = public as $$
declare v_emp bigint; v_in text; v_end timestamptz; v_plan public.overtime_plans;
begin
  v_emp := public.my_employee_id();
  if v_emp is null then return jsonb_build_object('open', false); end if;
  v_in := public._open_check_in(v_emp);
  if v_in is null then return jsonb_build_object('open', false); end if;
  v_end := public._shift_end_ts(v_emp);
  select * into v_plan from public.overtime_plans where check_in_event_id = v_in;
  return jsonb_build_object(
    'open', true, 'check_in_id', v_in, 'shift_end', v_end,
    'shift_over', v_end is not null and now() > v_end,
    'plan_hours', v_plan.hours, 'planned_end', v_plan.planned_end,
    'plan_over', v_plan.planned_end is not null and now() >= v_plan.planned_end);
end;
$$;
revoke all on function public.my_shift_status() from public, anon;
grant execute on function public.my_shift_status() to authenticated;

-- "I stay N hours of overtime" (counted from the end of the shift)
create or replace function public.set_overtime_plan(p_hours numeric)
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_emp bigint; v_in text; v_end timestamptz; v_planned timestamptz;
begin
  v_emp := public.my_employee_id();
  if v_emp is null then raise exception 'برای این حساب، پرونده کارمندی پیدا نشد.'; end if;
  if p_hours is null or p_hours <= 0 or p_hours > 12 then raise exception 'مدت اضافه‌کاری باید بین ۱۵ دقیقه تا ۱۲ ساعت باشد.'; end if;
  v_in := public._open_check_in(v_emp);
  if v_in is null then raise exception 'ورود بازی برای شما ثبت نشده است.'; end if;
  v_end := coalesce(public._shift_end_ts(v_emp), now());
  v_planned := greatest(v_end + (p_hours * interval '1 hour'), now() + interval '15 minutes');
  insert into public.overtime_plans (employee_id, check_in_event_id, hours, planned_end)
  values (v_emp, v_in, p_hours, v_planned)
  on conflict (check_in_event_id) do update set hours = excluded.hours, planned_end = excluded.planned_end, created_at = now();
  perform public.notify_event('overtime_plan', v_emp, 'اضافه‌کاری ثبت شد',
    'اضافه‌کاری ' || p_hours::text || ' ساعته شما ثبت شد. خروج شما تا ' || public.fa_dt(v_planned) || ' ثبت می‌شود.', true, false,
    public._emp_name(v_emp) || ' اعلام کرد ' || p_hours::text || ' ساعت اضافه‌کار می‌ماند.');
  return jsonb_build_object('success', true, 'planned_end', v_planned);
end;
$$;
revoke all on function public.set_overtime_plan(numeric) from public, anon;
grant execute on function public.set_overtime_plan(numeric) to authenticated;

-- "I only forgot to check out": the exit is recorded at the end of the shift.
create or replace function public.checkout_at_shift_end()
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_emp bigint; v_in text; v_end timestamptz; loc jsonb; v_res jsonb;
begin
  v_emp := public.my_employee_id();
  if v_emp is null then raise exception 'برای این حساب، پرونده کارمندی پیدا نشد.'; end if;
  v_in := public._open_check_in(v_emp);
  if v_in is null then return jsonb_build_object('success', false, 'reason', 'no_open_check_in'); end if;
  v_end := public._shift_end_ts(v_emp);
  loc := public._last_location(v_emp, v_in);
  v_res := public.record_attendance(p_event_type => 'check_out',
             p_latitude => (loc ->> 'lat')::double precision, p_longitude => (loc ->> 'lng')::double precision)::jsonb;
  if coalesce(v_res ->> 'success', '') <> 'true' then return jsonb_build_object('success', false, 'reason', 'refused'); end if;
  if v_end is not null and v_end < now() then perform public._backdate_last_checkout(v_emp, v_end); end if;
  return jsonb_build_object('success', true);
end;
$$;
revoke all on function public.checkout_at_shift_end() from public, anon;
grant execute on function public.checkout_at_shift_end() to authenticated;

-- the planned overtime is over: exit is recorded at the planned time
create or replace function public.overtime_auto_checkout()
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_emp bigint; v_in text; v_plan public.overtime_plans; loc jsonb; v_res jsonb;
begin
  v_emp := public.my_employee_id();
  if v_emp is null then return jsonb_build_object('success', false); end if;
  v_in := public._open_check_in(v_emp);
  if v_in is null then return jsonb_build_object('success', false, 'reason', 'no_open_check_in'); end if;
  select * into v_plan from public.overtime_plans where check_in_event_id = v_in;
  if v_plan.id is null or v_plan.planned_end > now() then return jsonb_build_object('success', false, 'reason', 'not_due'); end if;
  loc := public._last_location(v_emp, v_in);
  v_res := public.record_attendance(p_event_type => 'check_out',
             p_latitude => (loc ->> 'lat')::double precision, p_longitude => (loc ->> 'lng')::double precision)::jsonb;
  if coalesce(v_res ->> 'success', '') <> 'true' then return jsonb_build_object('success', false, 'reason', 'refused'); end if;
  perform public._backdate_last_checkout(v_emp, v_plan.planned_end);
  return jsonb_build_object('success', true);
end;
$$;
revoke all on function public.overtime_auto_checkout() from public, anon;
grant execute on function public.overtime_auto_checkout() to authenticated;

-- =====================================================================================================
-- 6) notifications for leave / mission / GPS events
-- =====================================================================================================
create or replace function public.trg_request_notify()
returns trigger language plpgsql security definer set search_path = public as $$
declare v_name text; v_kind text := case when TG_TABLE_NAME = 'leave_requests' then 'مرخصی' else 'مأموریت' end; v_st text;
begin
  v_name := public._emp_name(NEW.employee_id::bigint);
  if TG_OP = 'INSERT' then
    -- the manager's SMS for a new request is sent by the older trigger; here: employee + supervisor + in-app
    perform public.notify_event('request_new', NEW.employee_id::bigint, 'ثبت درخواست ' || v_kind,
      'درخواست ' || v_kind || ' شما ثبت شد و در انتظار بررسی است.', true, false,
      'درخواست ' || v_kind || ' جدید از ' || v_name);
  elsif NEW.status is distinct from OLD.status and NEW.status in ('approved', 'rejected') then
    v_st := case when NEW.status = 'approved' then 'تأیید' else 'رد' end;
    perform public.notify_event('request_' || NEW.status, NEW.employee_id::bigint, 'نتیجه درخواست ' || v_kind,
      'درخواست ' || v_kind || ' شما ' || v_st || ' شد.', true, not public.is_admin(),
      'درخواست ' || v_kind || ' ' || v_name || ' ' || v_st || ' شد.');
  end if;
  return NEW;
exception when others then
  return NEW;
end;
$$;
drop trigger if exists leave_requests_notify on public.leave_requests;
create trigger leave_requests_notify after insert or update on public.leave_requests
  for each row execute function public.trg_request_notify();
drop trigger if exists mission_requests_notify on public.mission_requests;
create trigger mission_requests_notify after insert or update on public.mission_requests
  for each row execute function public.trg_request_notify();

-- supervisors: see and review requests of other employees (never their own)
drop policy if exists "supervisor reads leave" on public.leave_requests;
create policy "supervisor reads leave" on public.leave_requests for select to authenticated using (public.is_supervisor());
drop policy if exists "supervisor reviews leave" on public.leave_requests;
create policy "supervisor reviews leave" on public.leave_requests for update to authenticated
  using (public.is_supervisor() and employee_id is distinct from public.my_employee_id())
  with check (public.is_supervisor() and employee_id is distinct from public.my_employee_id());
drop policy if exists "supervisor reads mission" on public.mission_requests;
create policy "supervisor reads mission" on public.mission_requests for select to authenticated using (public.is_supervisor());
drop policy if exists "supervisor reviews mission" on public.mission_requests;
create policy "supervisor reviews mission" on public.mission_requests for update to authenticated
  using (public.is_supervisor() and employee_id is distinct from public.my_employee_id())
  with check (public.is_supervisor() and employee_id is distinct from public.my_employee_id());
grant update on public.leave_requests, public.mission_requests to authenticated;

-- GPS alerts -> employee / supervisor / manager (in-app + SMS; the manager's SMS comes from the older trigger)
create or replace function public.trg_gps_alert_notify()
returns trigger language plpgsql security definer set search_path = public as $$
declare v_name text; v_msg text;
begin
  v_name := public._emp_name(NEW.employee_id::bigint);
  v_msg := case NEW.kind
    when 'gps_off' then 'GPS گوشی شما خاموش شد. اگر تا ۱۰ دقیقه روشن نشود، خروج شما ثبت می‌شود.'
    when 'permission_denied' then 'دسترسی موقعیت برنامه قطع شده است؛ آن را دوباره فعال کنید.'
    else 'موقعیت شما دریافت نمی‌شود؛ GPS و اینترنت گوشی را بررسی کنید.' end;
  perform public.notify_event('gps_alert', NEW.employee_id::bigint, 'هشدار GPS', v_msg, true, false,
    'هشدار GPS: ' || v_name || ' — ' || case NEW.kind when 'gps_off' then 'GPS خاموش شد' when 'permission_denied' then 'دسترسی موقعیت قطع شد' else 'موقعیت دریافت نمی‌شود' end);
  return NEW;
exception when others then
  return NEW;
end;
$$;
drop trigger if exists gps_alerts_notify on public.gps_alerts;
create trigger gps_alerts_notify after insert on public.gps_alerts
  for each row execute function public.trg_gps_alert_notify();

-- =====================================================================================================
-- 7) tasks with deadline, 90% warning, extension request and score
-- =====================================================================================================
alter table public.assigned_tasks add column if not exists due_at timestamptz;
alter table public.assigned_tasks add column if not exists warned_at timestamptz;
alter table public.assigned_tasks add column if not exists due_notified_at timestamptz;
alter table public.assigned_tasks add column if not exists on_time boolean;
alter table public.assigned_tasks add column if not exists ext_status text;       -- requested | granted | rejected
alter table public.assigned_tasks add column if not exists ext_minutes int;
alter table public.assigned_tasks add column if not exists ext_reason text;
alter table public.assigned_tasks add column if not exists ext_requested_at timestamptz;
alter table public.assigned_tasks add column if not exists ext_decided_at timestamptz;
alter table public.assigned_tasks add column if not exists score int;
alter table public.assigned_tasks add column if not exists score_note text;
alter table public.assigned_tasks add column if not exists scored_at timestamptz;

drop policy if exists "supervisor tasks select" on public.assigned_tasks;
create policy "supervisor tasks select" on public.assigned_tasks for select to authenticated using (public.is_supervisor());
drop policy if exists "supervisor tasks insert" on public.assigned_tasks;
create policy "supervisor tasks insert" on public.assigned_tasks for insert to authenticated with check (public.is_supervisor());
drop policy if exists "supervisor tasks update" on public.assigned_tasks;
create policy "supervisor tasks update" on public.assigned_tasks for update to authenticated
  using (public.is_supervisor()) with check (public.is_supervisor());

-- only the manager may change the score
create or replace function public.trg_task_guard()
returns trigger language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() and auth.uid() is not null and
     (NEW.score is distinct from OLD.score or NEW.score_note is distinct from OLD.score_note or NEW.scored_at is distinct from OLD.scored_at) then
    raise exception 'فقط مدیر می‌تواند امتیاز ثبت کند.';
  end if;
  return NEW;
end;
$$;
drop trigger if exists assigned_tasks_guard on public.assigned_tasks;
create trigger assigned_tasks_guard before update on public.assigned_tasks
  for each row execute function public.trg_task_guard();

create or replace function public.trg_task_new_notify()
returns trigger language plpgsql security definer set search_path = public as $$
declare v_name text := public._emp_name(NEW.employee_id::bigint);
begin
  perform public.notify_event('task_new', NEW.employee_id::bigint, 'وظیفه جدید',
    'وظیفه جدید: ' || left(NEW.task_text, 80) || case when NEW.due_at is not null then ' | مهلت: ' || public.fa_dt(NEW.due_at) else '' end,
    not public.is_admin(), false,
    'وظیفه جدید برای ' || v_name || ': ' || left(NEW.task_text, 60) || case when NEW.due_at is not null then ' | مهلت: ' || public.fa_dt(NEW.due_at) else '' end);
  return NEW;
exception when others then
  return NEW;
end;
$$;
drop trigger if exists assigned_tasks_new_notify on public.assigned_tasks;
create trigger assigned_tasks_new_notify after insert on public.assigned_tasks
  for each row execute function public.trg_task_new_notify();

create or replace function public.complete_assigned_task(p_id bigint)
returns void language plpgsql security definer set search_path = public as $$
declare t public.assigned_tasks;
begin
  update public.assigned_tasks
     set status = 'done', done_at = now(), on_time = (due_at is null or now() <= due_at)
   where id = p_id and employee_id = public.my_employee_id() and status = 'pending'
   returning * into t;
  if t.id is null then
    raise exception 'این وظیفه پیدا نشد یا قبلاً تأیید شده است.';
  end if;
  perform public.notify_event('task_done', t.employee_id::bigint, 'وظیفه انجام شد',
    'انجام وظیفهٔ شما ثبت شد: ' || left(t.task_text, 50), true, true,
    public._emp_name(t.employee_id::bigint) || ' وظیفه را انجام داد' ||
    case when t.due_at is null then '' when t.on_time then ' (در موعد مقرر)' else ' (با تأخیر)' end || ': ' || left(t.task_text, 50));
end;
$$;
revoke all on function public.complete_assigned_task(bigint) from public, anon;
grant execute on function public.complete_assigned_task(bigint) to authenticated;

-- tasks without a deadline keep the old 3-day rule
create or replace function public.process_overdue_tasks()
returns jsonb language plpgsql security definer set search_path = public as $$
declare r record; result jsonb := '[]'::jsonb;
begin
  if not public.is_admin() then raise exception 'فقط مدیر'; end if;
  for r in
    with upd as (
      update public.assigned_tasks t set alerted_at = now()
       where t.status = 'pending' and t.alerted_at is null and t.due_at is null and t.assigned_at <= now() - interval '3 days'
      returning t.id, t.employee_id, t.task_text, t.assigned_at)
    select upd.id, upd.employee_id, upd.task_text, upd.assigned_at, e.full_name
      from upd left join public.employees e on e.id = upd.employee_id
  loop
    result := result || jsonb_build_object('id', r.id, 'employee_id', r.employee_id, 'full_name', r.full_name,
                                           'task_text', r.task_text, 'assigned_at', r.assigned_at);
    begin
      perform public.sms_to_admin('task_overdue', r.employee_id,
        'هشدار: وظیفهٔ محوله به ' || coalesce(r.full_name, 'کارمند') || ' بیش از ۳ روز است تأیید نشده: ' || left(r.task_text, 60));
    exception when others then null;
    end;
  end loop;
  return result;
end;
$$;
revoke all on function public.process_overdue_tasks() from public, anon;
grant execute on function public.process_overdue_tasks() to authenticated;

-- 90% of the time is gone (warning to employee, supervisor, manager) and deadline passed (second message).
-- Staff call it for all tasks; an employee's phone calls it for his own tasks only.
create or replace function public.process_task_deadlines()
returns jsonb language plpgsql security definer set search_path = public as $$
declare r record; v_staff boolean := public.is_staff(); v_me bigint := public.my_employee_id(); result jsonb := '[]'::jsonb; v_name text;
begin
  if not v_staff and v_me is null then return result; end if;

  for r in
    with upd as (
      update public.assigned_tasks t set warned_at = now()
       where t.status = 'pending' and t.due_at is not null and t.warned_at is null and now() < t.due_at
         and now() >= t.assigned_at + ((t.due_at - t.assigned_at) * 0.9)
         and (v_staff or t.employee_id = v_me)
      returning t.id, t.employee_id, t.task_text, t.due_at)
    select * from upd
  loop
    v_name := public._emp_name(r.employee_id::bigint);
    perform public.notify_event('task_warn', r.employee_id::bigint, 'هشدار مهلت وظیفه',
      'هشدار: ۹۰٪ مهلت وظیفهٔ «' || left(r.task_text, 50) || '» گذشته و هنوز انجام نشده است. مهلت: ' || public.fa_dt(r.due_at), true, true,
      'هشدار: ۹۰٪ مهلت وظیفهٔ ' || v_name || ' گذشته و انجام نشده: ' || left(r.task_text, 50) || ' | مهلت: ' || public.fa_dt(r.due_at));
    result := result || jsonb_build_object('id', r.id, 'employee_id', r.employee_id, 'full_name', v_name,
                                           'task_text', r.task_text, 'kind', 'warn');
  end loop;

  for r in
    with upd as (
      update public.assigned_tasks t set due_notified_at = now()
       where t.status = 'pending' and t.due_at is not null and t.due_notified_at is null and now() >= t.due_at
         and (v_staff or t.employee_id = v_me)
      returning t.id, t.employee_id, t.task_text, t.due_at)
    select * from upd
  loop
    v_name := public._emp_name(r.employee_id::bigint);
    perform public.notify_event('task_due', r.employee_id::bigint, 'مهلت وظیفه تمام شد',
      'مهلت وظیفهٔ «' || left(r.task_text, 50) || '» تمام شد و انجام نشده است. در صورت نیاز درخواست زمان بیشتر ثبت کنید.', true, true,
      'مهلت وظیفهٔ ' || v_name || ' تمام شد و انجام نشده: ' || left(r.task_text, 50));
    result := result || jsonb_build_object('id', r.id, 'employee_id', r.employee_id, 'full_name', v_name,
                                           'task_text', r.task_text, 'kind', 'due');
  end loop;
  return result;
end;
$$;
revoke all on function public.process_task_deadlines() from public, anon;
grant execute on function public.process_task_deadlines() to authenticated;

create or replace function public.request_task_extension(p_id bigint, p_minutes int, p_reason text)
returns void language plpgsql security definer set search_path = public as $$
declare t public.assigned_tasks;
begin
  if p_minutes is null or p_minutes < 5 or p_minutes > 14400 then raise exception 'مدت زمان درخواستی معتبر نیست.'; end if;
  update public.assigned_tasks
     set ext_status = 'requested', ext_minutes = p_minutes, ext_reason = left(p_reason, 300), ext_requested_at = now(), ext_decided_at = null
   where id = p_id and employee_id = public.my_employee_id() and status = 'pending'
   returning * into t;
  if t.id is null then raise exception 'این وظیفه پیدا نشد یا قبلاً انجام شده است.'; end if;
  perform public.notify_event('task_ext_request', t.employee_id::bigint, 'درخواست زمان بیشتر',
    'درخواست زمان بیشتر شما ثبت شد و در انتظار بررسی است.', true, true,
    public._emp_name(t.employee_id::bigint) || ' برای وظیفه «' || left(t.task_text, 40) || '» ' || p_minutes::text || ' دقیقه زمان بیشتر خواست.');
end;
$$;
revoke all on function public.request_task_extension(bigint, int, text) from public, anon;
grant execute on function public.request_task_extension(bigint, int, text) to authenticated;

create or replace function public.decide_task_extension(p_id bigint, p_grant boolean, p_minutes int default null)
returns void language plpgsql security definer set search_path = public as $$
declare t public.assigned_tasks; v_min int;
begin
  if not public.is_staff() then raise exception 'فقط مدیر یا سرپرست'; end if;
  select * into t from public.assigned_tasks where id = p_id;
  if t.id is null or t.ext_status is distinct from 'requested' then raise exception 'درخواست زمان بیشتری برای این وظیفه وجود ندارد.'; end if;
  if public.is_supervisor() and not public.is_admin() and t.employee_id = public.my_employee_id() then
    raise exception 'درخواست خودتان را فقط مدیر می‌تواند بررسی کند.';
  end if;
  if p_grant then
    v_min := coalesce(p_minutes, t.ext_minutes, 60);
    update public.assigned_tasks
       set due_at = greatest(coalesce(due_at, now()), now()) + (v_min * interval '1 minute'),
           warned_at = null, due_notified_at = null, ext_status = 'granted', ext_minutes = v_min, ext_decided_at = now()
     where id = p_id;
    perform public.notify_event('task_ext_granted', t.employee_id::bigint, 'زمان بیشتر تأیید شد',
      v_min::text || ' دقیقه به مهلت وظیفهٔ «' || left(t.task_text, 40) || '» اضافه شد.', false, false, null, false);
  else
    update public.assigned_tasks set ext_status = 'rejected', ext_decided_at = now() where id = p_id;
    perform public.notify_event('task_ext_rejected', t.employee_id::bigint, 'درخواست زمان بیشتر رد شد',
      'درخواست زمان بیشتر برای وظیفهٔ «' || left(t.task_text, 40) || '» رد شد.', false, false, null, false);
  end if;
end;
$$;
revoke all on function public.decide_task_extension(bigint, boolean, int) from public, anon;
grant execute on function public.decide_task_extension(bigint, boolean, int) to authenticated;

create or replace function public.score_task(p_id bigint, p_points int, p_note text default null)
returns void language plpgsql security definer set search_path = public as $$
declare t public.assigned_tasks;
begin
  if not public.is_admin() then raise exception 'فقط مدیر می‌تواند امتیاز ثبت کند.'; end if;
  if p_points is null or p_points < -100 or p_points > 100 then raise exception 'امتیاز باید بین ۱۰۰- تا ۱۰۰ باشد.'; end if;
  update public.assigned_tasks set score = p_points, score_note = left(p_note, 200), scored_at = now()
   where id = p_id returning * into t;
  if t.id is null then raise exception 'وظیفه پیدا نشد.'; end if;
  perform public.notify_event('task_score', t.employee_id::bigint, 'امتیاز وظیفه',
    'امتیاز ' || case when p_points > 0 then '+' else '' end || p_points::text || ' برای وظیفهٔ «' || left(t.task_text, 40) || '» ثبت شد.', false, false, null, false);
end;
$$;
revoke all on function public.score_task(bigint, int, text) from public, anon;
grant execute on function public.score_task(bigint, int, text) to authenticated;

create or replace function public.task_score_summary()
returns table (employee_id bigint, total int, positives int, negatives int, done_on_time int, done_late int, not_done_in_time int)
language plpgsql security definer stable set search_path = public as $$
declare v_staff boolean := public.is_staff(); v_me bigint := public.my_employee_id();
begin
  return query
    select t.employee_id::bigint,
           coalesce(sum(t.score), 0)::int,
           (count(*) filter (where t.score > 0))::int,
           (count(*) filter (where t.score < 0))::int,
           (count(*) filter (where t.status = 'done' and t.on_time is true and t.due_at is not null))::int,
           (count(*) filter (where t.status = 'done' and t.on_time is false))::int,
           (count(*) filter (where t.status <> 'done' and t.due_at is not null and t.due_at < now()))::int
      from public.assigned_tasks t
     where v_staff or t.employee_id = v_me
     group by t.employee_id;
end;
$$;
revoke all on function public.task_score_summary() from public, anon;
grant execute on function public.task_score_summary() to authenticated;

-- =====================================================================================================
-- 8) marketing: buildings under construction
-- =====================================================================================================
create table if not exists public.marketing_sites (
  id bigint generated always as identity primary key,
  employee_id bigint not null default public.my_employee_id(),
  building_name text,
  owner_name text not null,
  owner_phone text,
  address text,
  latitude double precision check (latitude is null or latitude between -90 and 90),
  longitude double precision check (longitude is null or longitude between -180 and 180),
  stage text,                          -- free text: فونداسیون، اسکلت، نازک‌کاری ...
  floors int,
  follow_status text not null default 'new',   -- new | contacted | quoted | won | lost
  notes text,
  created_at timestamptz not null default now()
);
create index if not exists marketing_sites_emp_idx on public.marketing_sites (employee_id, created_at desc);
alter table public.marketing_sites enable row level security;
drop policy if exists "marketing own" on public.marketing_sites;
create policy "marketing own" on public.marketing_sites for all to authenticated
  using (employee_id = public.my_employee_id()) with check (employee_id = public.my_employee_id());
drop policy if exists "marketing staff read" on public.marketing_sites;
create policy "marketing staff read" on public.marketing_sites for select to authenticated using (public.is_staff());
drop policy if exists "marketing admin all" on public.marketing_sites;
create policy "marketing admin all" on public.marketing_sites for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
grant select, insert, update, delete on public.marketing_sites to authenticated;
grant all on public.marketing_sites to service_role;

-- =====================================================================================================
-- 9) birthdays: the Windows program calls this with TOMORROW's Persian month/day -> message to the manager
-- =====================================================================================================
create table if not exists public.birthday_notices (
  employee_id bigint not null,
  notice_year int not null,
  created_at timestamptz not null default now(),
  primary key (employee_id, notice_year)
);
alter table public.birthday_notices enable row level security;
drop policy if exists "birthday notices admin" on public.birthday_notices;
create policy "birthday notices admin" on public.birthday_notices for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
grant select, insert, delete on public.birthday_notices to authenticated;
grant all on public.birthday_notices to service_role;

create or replace function public.process_birthdays(p_month int, p_day int, p_year int)
returns jsonb language plpgsql security definer set search_path = public as $$
declare r record; result jsonb := '[]'::jsonb;
begin
  if not public.is_admin() then raise exception 'فقط مدیر'; end if;
  for r in
    select e.id, e.full_name from public.employees e
     where coalesce(e.is_active, true) and e.birth_jmonth = p_month and e.birth_jday = p_day
       and not exists (select 1 from public.birthday_notices n where n.employee_id = e.id and n.notice_year = p_year)
  loop
    insert into public.birthday_notices (employee_id, notice_year) values (r.id, p_year) on conflict do nothing;
    insert into public.app_notifications (to_admin, kind, title, body)
    values (true, 'birthday', 'تولد همکار', 'فردا تولد ' || r.full_name || ' است.');
    begin
      perform public.sms_to_admin('birthday', r.id::bigint, 'یادآوری: فردا تولد ' || r.full_name || ' است.');
    exception when others then null;
    end;
    result := result || jsonb_build_object('id', r.id, 'full_name', r.full_name);
  end loop;
  return result;
end;
$$;
revoke all on function public.process_birthdays(int, int, int) from public, anon;
grant execute on function public.process_birthdays(int, int, int) to authenticated;
