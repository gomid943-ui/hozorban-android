-- Hozorban: official / company holidays (entered by Jalali date in the monthly schedule screen).
-- Run ONCE in Supabase > SQL Editor (safe to run again). Needs public.is_admin().
create table if not exists public.company_holidays (
  holiday_date date primary key,
  title text not null default 'تعطیل رسمی',
  created_at timestamptz not null default now()
);
alter table public.company_holidays enable row level security;
drop policy if exists "holidays read" on public.company_holidays;
create policy "holidays read" on public.company_holidays for select to authenticated using (true);
drop policy if exists "holidays admin write" on public.company_holidays;
create policy "holidays admin write" on public.company_holidays for all to authenticated
  using (public.is_admin()) with check (public.is_admin());
grant select on public.company_holidays to authenticated;
grant insert, update, delete on public.company_holidays to authenticated;
grant all on public.company_holidays to service_role;
