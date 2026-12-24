-- Fix multi-shift attendance matching and shift-specific automatic checkout.
-- Applied to production Supabase project on 2026-12-24.
-- New check-ins are attached to the eligible shift whose start time is closest
-- to the actual check-in timestamp. Automatic shift-end logic then follows that
-- exact check-in's schedule_id instead of taking the latest end time of the day.

CREATE OR REPLACE FUNCTION public.record_attendance(p_event_type text, p_latitude double precision, p_longitude double precision)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'pg_catalog', 'public', 'extensions'
AS $function$
DECLARE
  v_emp bigint;
  v_id bigint;
  v_checkin bigint;
  v_schedule bigint;
  v_work_date date;
  v_now timestamptz;
  v_today date;
  v_open record;
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'Authentication required';
  END IF;
  IF p_event_type IS NULL OR p_event_type NOT IN ('check_in', 'check_out') THEN
    RAISE EXCEPTION 'Invalid event type';
  END IF;
  IF p_latitude IS NULL OR p_longitude IS NULL
     OR p_latitude NOT BETWEEN -90 AND 90
     OR p_longitude NOT BETWEEN -180 AND 180 THEN
    RAISE EXCEPTION 'Invalid GPS coordinates';
  END IF;

  v_now := clock_timestamp();
  v_today := (v_now AT TIME ZONE 'Asia/Tehran')::date;

  SELECT id INTO v_emp
  FROM public.employees
  WHERE user_id = auth.uid() AND is_active = true
  FOR UPDATE;
  IF v_emp IS NULL THEN
    RAISE EXCEPTION 'Active employee not found';
  END IF;

  IF p_event_type = 'check_in' THEN
    IF EXISTS (
      SELECT 1
      FROM public.attendance_events ci
      WHERE ci.employee_id = v_emp
        AND ci.event_type = 'check_in'
        AND (ci.occurred_at AT TIME ZONE 'Asia/Tehran')::date = v_today
        AND NOT EXISTS (
          SELECT 1 FROM public.attendance_events co
          WHERE co.check_in_event_id = ci.id AND co.event_type = 'check_out'
        )
    ) THEN
      RAISE EXCEPTION 'Previous check-in is still open today';
    END IF;

    SELECT s.id, s.schedule_date
    INTO v_schedule, v_work_date
    FROM public.monthly_work_schedules s
    WHERE s.employee_id = v_emp
      AND s.status = 'work'
      AND s.schedule_date BETWEEN v_today - 1 AND v_today
      AND v_now BETWEEN
        ((s.schedule_date + s.start_time) AT TIME ZONE 'Asia/Tehran') - interval '4 hours'
        AND
        ((s.schedule_date + s.end_time
          + CASE WHEN s.end_time <= s.start_time THEN interval '1 day' ELSE interval '0' END)
          AT TIME ZONE 'Asia/Tehran') + interval '4 hours'
    ORDER BY
      abs(extract(epoch FROM (
        v_now - ((s.schedule_date + s.start_time) AT TIME ZONE 'Asia/Tehran')
      ))) ASC,
      s.schedule_date DESC,
      s.shift_number DESC,
      s.start_time DESC
    LIMIT 1;

    IF v_work_date IS NULL THEN
      v_work_date := v_today;
      v_schedule := NULL;
    END IF;

    INSERT INTO public.attendance_events (
      employee_id, event_type, occurred_at, latitude, longitude, schedule_id, work_date
    )
    VALUES (v_emp, 'check_in', v_now, p_latitude, p_longitude, v_schedule, v_work_date)
    RETURNING id INTO v_id;

    RETURN jsonb_build_object(
      'success', true, 'event_type', 'check_in', 'event_id', v_id,
      'schedule_id', v_schedule, 'work_date', v_work_date
    );
  END IF;

  IF p_event_type = 'check_out' THEN
    SELECT ci.id, ci.schedule_id, ci.work_date
    INTO v_open
    FROM public.attendance_events ci
    WHERE ci.employee_id = v_emp
      AND ci.event_type = 'check_in'
      AND ci.occurred_at > v_now - interval '18 hours'
      AND NOT EXISTS (
        SELECT 1 FROM public.attendance_events co
        WHERE co.check_in_event_id = ci.id AND co.event_type = 'check_out'
      )
    ORDER BY ci.occurred_at DESC
    LIMIT 1;

    IF v_open.id IS NULL THEN
      RAISE EXCEPTION 'No open check-in found';
    END IF;

    v_checkin := v_open.id;
    v_schedule := v_open.schedule_id;
    v_work_date := v_open.work_date;

    INSERT INTO public.attendance_events (
      employee_id, event_type, occurred_at, latitude, longitude,
      schedule_id, work_date, check_in_event_id
    )
    VALUES (
      v_emp, 'check_out', v_now, p_latitude, p_longitude,
      v_schedule, v_work_date, v_checkin
    )
    RETURNING id INTO v_id;

    RETURN jsonb_build_object(
      'success', true, 'event_type', 'check_out', 'event_id', v_id,
      'check_in_event_id', v_checkin, 'schedule_id', v_schedule, 'work_date', v_work_date
    );
  END IF;
END;
$function$;

CREATE OR REPLACE FUNCTION public._shift_end_ts(p_emp bigint)
RETURNS timestamptz
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path TO 'pg_catalog', 'public', 'extensions'
AS $function$
DECLARE
  v_today date := (now() AT TIME ZONE 'Asia/Tehran')::date;
  v_checkin text;
  v_schedule_date date;
  v_start time;
  v_end time;
  v_end_local timestamp;
  v_holiday boolean := false;
BEGIN
  IF p_emp IS NULL THEN
    RETURN NULL;
  END IF;

  SELECT EXISTS (
    SELECT 1 FROM public.company_holidays h WHERE h.holiday_date = v_today
  ) INTO v_holiday;

  IF v_holiday AND NOT EXISTS (
    SELECT 1 FROM public.holiday_work_requests w
    WHERE w.employee_id = p_emp AND w.work_date = v_today
  ) THEN
    RETURN NULL;
  END IF;

  v_checkin := public._open_check_in(p_emp);
  IF v_checkin IS NULL THEN
    RETURN NULL;
  END IF;

  SELECT m.schedule_date, m.start_time, m.end_time
  INTO v_schedule_date, v_start, v_end
  FROM public.attendance_events ci
  JOIN public.monthly_work_schedules m
    ON m.id = ci.schedule_id AND m.employee_id = ci.employee_id
  WHERE ci.id = v_checkin::bigint
    AND ci.employee_id = p_emp
    AND ci.event_type = 'check_in'
    AND m.status = 'work';

  IF v_schedule_date IS NULL OR v_start IS NULL OR v_end IS NULL THEN
    RETURN NULL;
  END IF;

  v_end_local := v_schedule_date + v_end
    + CASE WHEN v_end <= v_start THEN interval '1 day' ELSE interval '0' END;

  RETURN v_end_local AT TIME ZONE 'Asia/Tehran';
END;
$function$;
