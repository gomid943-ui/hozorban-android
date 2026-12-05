-- Hozorban: (1) per-employee payslip settings + karaneh / factor / bonus / eidi, (2) late grace (10 minutes),
-- (3) "وظیفه محوله" (assigned tasks) with a 3-day overdue warning for the manager.
-- Run ONCE in Supabase > SQL Editor (safe to run again). Needs supabase_payroll.sql and supabase_v2_features.sql first
-- (my_employee_id() and is_admin() must exist).

-- ------------------------------------------------------------------ 1) general late grace (minutes per day)
alter table public.payroll_settings add column if not exists late_grace_minutes numeric not null default 10;

-- ------------------------------------------------------------------ 2) per-employee payslip settings
-- ov_* = this employee's own value of a general setting (NULL = use the general setting)
alter table public.employee_salaries add column if not exists ov_month_days numeric;
alter table public.employee_salaries add column if not exists ov_monthly_hours numeric;
alter table public.employee_salaries add column if not exists ov_overtime_multiplier numeric;
alter table public.employee_salaries add column if not exists ov_late_multiplier numeric;
alter table public.employee_salaries add column if not exists ov_insurance_percent numeric;
alter table public.employee_salaries add column if not exists ov_tax_percent numeric;
alter table public.employee_salaries add column if not exists ov_tax_exempt numeric;
alter table public.employee_salaries add column if not exists ov_late_grace_minutes numeric;
-- fixed monthly allowances: housing, food (bon), child, marital
alter table public.employee_salaries add column if not exists housing_allowance numeric not null default 0;
alter table public.employee_salaries add column if not exists food_allowance numeric not null default 0;
alter table public.employee_salaries add column if not exists child_allowance numeric not null default 0;
alter table public.employee_salaries add column if not exists marital_allowance numeric not null default 0;
-- pay period start day (1 = normal calendar month; 19 = from the 19th to the 18th of the next month)
alter table public.employee_salaries add column if not exists pay_start_day int not null default 1;
do $$ begin
  alter table public.employee_salaries add constraint employee_salaries_pay_start_chk check (pay_start_day between 1 and 30);
exception when duplicate_object then null; end $$;
-- bank details printed on the payslip
alter table public.employee_salaries add column if not exists bank_account text;
alter table public.employee_salaries add column if not exists bank_sheba text;
alter table public.employee_salaries add column if not exists bank_card text;
-- extra monthly earnings
alter table public.employee_salaries add column if not exists karaneh_amount numeric not null default 0;
alter table public.employee_salaries add column if not exists factor_amount numeric not null default 0;
alter table public.employee_salaries add column if not exists bonus_amount numeric not null default 0;
alter table public.employee_salaries add column if not exists eidi_yearly numeric not null default 0;
alter table public.employee_salaries add column if not exists eidi_mode text not null default 'off';
do $$ begin
  alter table public.employee_salaries add constraint employee_salaries_eidi_mode_chk check (eidi_mode in ('off', 'monthly', 'esfand'));
exception when duplicate_object then null; end $$;

-- ------------------------------------------------------------------ 3) assigned tasks
create table if not exists public.assigned_tasks (
  id bigint generated always as identity primary key,
  employee_id bigint not null,
  task_text text not null check (length(btrim(task_text)) > 0),
  assigned_at timestamptz not null default now(),   -- the date the task was sent
  assigned_by uuid default auth.uid(),
  status text not null default 'pending' check (status in ('pending', 'done')),
  done_at timestamptz,                              -- when the employee confirmed it
  alerted_at timestamptz                            -- when the manager was warned (3 days without confirmation)
);
create index if not exists assigned_tasks_emp_idx on public.assigned_tasks (employee_id, status);
alter table public.assigned_tasks enable row level security;

drop policy if exists "admin tasks all" on public.assigned_tasks;
create policy "admin tasks all" on public.assigned_tasks
  for all to authenticated using (public.is_admin()) with check (public.is_admin());
drop policy if exists "employee reads own tasks" on public.assigned_tasks;
create policy "employee reads own tasks" on public.assigned_tasks
  for select to authenticated using (employee_id = public.my_employee_id());
grant select, insert, update, delete on public.assigned_tasks to authenticated;
grant all on public.assigned_tasks to service_role;

-- the employee confirms that the task is done (only own, only pending tasks)
create or replace function public.complete_assigned_task(p_id bigint)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  update public.assigned_tasks
     set status = 'done', done_at = now()
   where id = p_id and employee_id = public.my_employee_id() and status = 'pending';
  if not found then
    raise exception 'این وظیفه پیدا نشد یا قبلاً تأیید شده است.';
  end if;
end;
$$;
revoke all on function public.complete_assigned_task(bigint) from public, anon;
grant execute on function public.complete_assigned_task(bigint) to authenticated;

-- manager warning: tasks still pending 3 days after sending. Each task is reported once (alerted_at);
-- the Windows program calls this every few minutes. Returns the newly overdue tasks and queues an SMS to the manager.
create or replace function public.process_overdue_tasks()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  r record;
  result jsonb := '[]'::jsonb;
begin
  if not public.is_admin() then
    raise exception 'فقط مدیر';
  end if;
  for r in
    with upd as (
      update public.assigned_tasks t
         set alerted_at = now()
       where t.status = 'pending' and t.alerted_at is null and t.assigned_at <= now() - interval '3 days'
      returning t.id, t.employee_id, t.task_text, t.assigned_at
    )
    select upd.id, upd.employee_id, upd.task_text, upd.assigned_at, e.full_name
      from upd left join public.employees e on e.id = upd.employee_id
  loop
    result := result || jsonb_build_object('id', r.id, 'employee_id', r.employee_id, 'full_name', r.full_name,
                                           'task_text', r.task_text, 'assigned_at', r.assigned_at);
    begin
      perform public.sms_to_admin('task_overdue', r.employee_id,
        'هشدار حضوربان: وظیفهٔ محوله به ' || coalesce(r.full_name, 'کارمند') || ' بیش از ۳ روز است تأیید نشده: ' || left(r.task_text, 60));
    exception when others then
      null;   -- SMS is best effort; the in-app warning is what matters
    end;
  end loop;
  return result;
end;
$$;
revoke all on function public.process_overdue_tasks() from public, anon;
grant execute on function public.process_overdue_tasks() to authenticated;
