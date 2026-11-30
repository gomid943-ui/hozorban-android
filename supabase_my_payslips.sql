-- Hozorban: lets an employee read ONLY their own payslips of LOCKED payroll months (used by the Android app).
-- Run ONCE in Supabase > SQL Editor, after supabase_payroll.sql and supabase_payroll_lock.sql (safe to run again).

create or replace function public.my_payslips()
returns jsonb
language sql
stable
security definer
set search_path = public
as $$
  select coalesce(jsonb_agg(
    jsonb_build_object(
      'year', l.period_year,
      'month', l.period_month,
      'label', l.snapshot->>'label',
      'company', l.snapshot->'settings'->>'company_name',
      'currency', l.snapshot->'settings'->>'currency_label',
      'name', l.snapshot->'slips'->(e.id::text)->>'name',
      'result', l.snapshot->'slips'->(e.id::text)->'result'
    ) order by l.period_year desc, l.period_month desc
  ), '[]'::jsonb)
  from public.employees e
  join public.payroll_locks l on (l.snapshot->'slips') ? (e.id::text)
  where e.user_id = auth.uid();
$$;

revoke all on function public.my_payslips() from public;
grant execute on function public.my_payslips() to authenticated;
