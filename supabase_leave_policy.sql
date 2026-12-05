-- Hozorban: leave limit per employee (default: 2 days per Jalali month). Run ONCE in Supabase > SQL Editor (safe to run again).
-- Requires public.is_admin() (from the earlier SQL files) and the table public.leave_requests.

-- 1) the policy (one row). Change the numbers with a normal UPDATE, e.g.:
--    update public.leave_policy set max_days = 3 where id = 1;          -- allowed days
--    update public.leave_policy set period = 'year' where id = 1;       -- 'month' or 'year' (Jalali)
--    update public.leave_policy set counted_types = '{annual,sick,unpaid}' where id = 1;
create table if not exists public.leave_policy (
  id int primary key default 1 check (id = 1),
  max_days numeric not null default 2 check (max_days >= 0),
  period text not null default 'month' check (period in ('month', 'year')),
  hours_per_day numeric not null default 8 check (hours_per_day > 0),   -- an hourly leave counts as hours / hours_per_day days
  counted_types text[] not null default '{annual,unpaid}'               -- leave types the limit applies to (sick leave is not limited by default)
);
insert into public.leave_policy (id) values (1) on conflict (id) do nothing;
alter table public.leave_policy enable row level security;
drop policy if exists "leave policy read" on public.leave_policy;
create policy "leave policy read" on public.leave_policy for select to authenticated using (true);
drop policy if exists "leave policy admin write" on public.leave_policy;
create policy "leave policy admin write" on public.leave_policy for all to authenticated using (public.is_admin()) with check (public.is_admin());
grant select on public.leave_policy to authenticated;
grant all on public.leave_policy to service_role;

-- 2) Gregorian date -> Jalali year*100+month (e.g. 140509)
create or replace function public.jalali_ym(g date)
returns int
language plpgsql
immutable
as $$
declare
  gy int := extract(year from g)::int;
  gm int := extract(month from g)::int;
  gd int := extract(day from g)::int;
  gdm int[] := array[0,31,59,90,120,151,181,212,243,273,304,334];
  jy int; gy2 int; days int; jm int;
begin
  if gy > 1600 then jy := 979; gy := gy - 1600; else jy := 0; gy := gy - 621; end if;
  gy2 := case when gm > 2 then gy + 1 else gy end;
  days := 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 - 80 + gd + gdm[gm];
  jy := jy + 33 * (days / 12053); days := days % 12053;
  jy := jy + 4 * (days / 1461); days := days % 1461;
  if days > 365 then jy := jy + (days - 1) / 365; days := (days - 1) % 365; end if;
  if days < 186 then jm := 1 + days / 31; else jm := 7 + (days - 186) / 30; end if;
  return jy * 100 + jm;
end;
$$;

-- 3) days used by one leave row (hourly leave = hours / hours_per_day)
create or replace function public.leave_row_days(p_duration text, p_start date, p_end date, p_st time, p_et time, p_hours numeric)
returns numeric
language sql
immutable
as $$
  select case
    when p_duration = 'hourly' and p_st is not null and p_et is not null
      then greatest(extract(epoch from (p_et - p_st)) / 3600.0, 0) / p_hours
    else (p_end - p_start + 1)::numeric
  end;
$$;

-- 4) the limit itself: employees cannot register more leave than allowed (managers are not limited)
create or replace function public.enforce_leave_limit()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  pol public.leave_policy%rowtype;
  new_days numeric;
  used numeric;
  key_new int;
  per_label text;
begin
  if public.is_admin() then return new; end if;
  select * into pol from public.leave_policy where id = 1;
  if not found then return new; end if;
  if not (new.leave_type = any (pol.counted_types)) then return new; end if;

  new_days := public.leave_row_days(new.duration_type, new.start_date, new.end_date, new.start_time::time, new.end_time::time, pol.hours_per_day);
  key_new := public.jalali_ym(new.start_date);

  select coalesce(sum(public.leave_row_days(r.duration_type, r.start_date, r.end_date, r.start_time::time, r.end_time::time, pol.hours_per_day)), 0)
    into used
    from public.leave_requests r
   where r.employee_id = new.employee_id
     and r.status in ('pending', 'approved')
     and r.leave_type = any (pol.counted_types)
     and case when pol.period = 'year' then public.jalali_ym(r.start_date) / 100 = key_new / 100
              else public.jalali_ym(r.start_date) = key_new end;

  if used + new_days > pol.max_days + 0.0001 then
    per_label := case when pol.period = 'year' then 'سال' else 'ماه' end;
    raise exception 'سقف مرخصی مجاز % روز در هر % است. تا الان % روز ثبت شده و این درخواست % روز است.',
      trim_scale(pol.max_days), per_label, trim_scale(round(used, 2)), trim_scale(round(new_days, 2));
  end if;
  return new;
end;
$$;

drop trigger if exists leave_limit_trg on public.leave_requests;
create trigger leave_limit_trg before insert on public.leave_requests
  for each row execute function public.enforce_leave_limit();
