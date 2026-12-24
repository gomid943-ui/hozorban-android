-- Late overtime decisions: preserve actual checkout time and count elapsed overtime.
create or replace function public.set_overtime_plan(p_hours numeric)
returns jsonb
language plpgsql
security definer
set search_path to 'pg_catalog', 'public', 'extensions'
as $function$
declare
  v_emp bigint;
  v_in text;
  v_end timestamptz;
  v_planned timestamptz;
  v_hours numeric;
begin
  v_emp := public.my_employee_id();
  if v_emp is null then raise exception 'برای این حساب، پرونده کارمندی پیدا نشد.'; end if;
  if p_hours is null or p_hours <= 0 or p_hours > 12 then raise exception 'مدت اضافه‌کاری باید بین ۱۵ دقیقه تا ۱۲ ساعت باشد.'; end if;
  v_in := public._open_check_in(v_emp);
  if v_in is null then raise exception 'ورود بازی برای شما ثبت نشده است.'; end if;
  v_end := public._shift_end_ts(v_emp);
  if v_end is null then raise exception 'پایان شیفت امروز پیدا نشد؛ با مدیر مجموعه تماس بگیرید.'; end if;

  if now() >= v_end then
    v_planned := now() + (p_hours * interval '1 hour');
    v_hours := round(extract(epoch from (v_planned - v_end)) / 3600.0, 2);
    if v_hours > 12 then raise exception 'مجموع اضافه‌کاری از ۱۲ ساعت بیشتر می‌شود؛ با مدیر مجموعه تماس بگیرید.'; end if;
  else
    v_hours := p_hours;
    v_planned := greatest(v_end + (p_hours * interval '1 hour'), now() + interval '15 minutes');
  end if;

  insert into public.overtime_plans (employee_id, check_in_event_id, hours, planned_end)
  values (v_emp, v_in, v_hours, v_planned)
  on conflict (check_in_event_id) do update
    set hours = excluded.hours, planned_end = excluded.planned_end, created_at = now();

  perform public.notify_event(
    'overtime_plan', v_emp, 'اضافه‌کاری ثبت شد',
    'مجموع اضافه‌کاری ثبت‌شده ' || v_hours::text || ' ساعت است. خروج شما در زمان تعیین‌شده ثبت می‌شود: ' || public.fa_dt(v_planned),
    true, false,
    public._emp_name(v_emp) || ' اعلام کرد مجموع اضافه‌کاری او ' || v_hours::text || ' ساعت خواهد بود.'
  );
  return jsonb_build_object('success', true, 'planned_end', v_planned, 'total_overtime_hours', v_hours);
end;
$function$;

create or replace function public.finish_late_overtime()
returns jsonb
language plpgsql
security definer
set search_path to 'pg_catalog', 'public', 'extensions'
as $function$
declare
  v_emp bigint;
  v_in text;
  v_end timestamptz;
  v_now timestamptz := clock_timestamp();
  v_hours numeric;
  loc jsonb;
  v_res jsonb;
begin
  v_emp := public.my_employee_id();
  if v_emp is null then raise exception 'برای این حساب، پرونده کارمندی پیدا نشد.'; end if;
  v_in := public._open_check_in(v_emp);
  if v_in is null then return jsonb_build_object('success', false, 'reason', 'no_open_check_in'); end if;
  v_end := public._shift_end_ts(v_emp);
  if v_end is null or v_now < v_end then raise exception 'این گزینه فقط پس از پایان شیفت قابل استفاده است.'; end if;

  v_hours := round(greatest(0, extract(epoch from (v_now - v_end)) / 3600.0), 2);
  if v_hours > 12 then raise exception 'مدت اضافه‌کاری بیش از ۱۲ ساعت است؛ برای اصلاح با مدیر مجموعه تماس بگیرید.'; end if;

  loc := public._last_location(v_emp, v_in);
  v_res := public.record_attendance(
    p_event_type => 'check_out',
    p_latitude => (loc ->> 'lat')::double precision,
    p_longitude => (loc ->> 'lng')::double precision
  )::jsonb;
  if coalesce(v_res ->> 'success', '') <> 'true' then
    raise exception 'ثبت خروج انجام نشد؛ موقعیت مکانی و اتصال اینترنت را بررسی کنید.';
  end if;

  insert into public.overtime_plans(employee_id, check_in_event_id, hours, planned_end)
  values (v_emp, v_in, v_hours, v_now)
  on conflict (check_in_event_id) do update
    set hours = excluded.hours, planned_end = excluded.planned_end, created_at = now();

  perform public.notify_event(
    'overtime_completed', v_emp, 'پایان کار و خروج ثبت شد',
    'خروج شما در زمان ثبت تصمیم ثبت شد؛ اضافه‌کاری محاسبه‌شده ' || v_hours::text || ' ساعت است.',
    false, false, null, false
  );
  return jsonb_build_object('success', true, 'event_id', v_res -> 'event_id', 'overtime_hours', v_hours, 'checked_out_at', v_now);
end;
$function$;

revoke all on function public.finish_late_overtime() from public, anon;
grant execute on function public.finish_late_overtime() to authenticated;
