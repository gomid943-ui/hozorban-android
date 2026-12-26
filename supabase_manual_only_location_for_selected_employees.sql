-- Restrict continuous/background GPS tracking to all employees except the two
-- explicitly configured for attendance-button-only location capture.
CREATE OR REPLACE FUNCTION private.employee_location_tracking_enabled(p_employee_id bigint)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, extensions
AS $$
  SELECT p_employee_id IS NOT NULL AND p_employee_id NOT IN (8, 9);
$$;
REVOKE ALL ON FUNCTION private.employee_location_tracking_enabled(bigint) FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION public.my_location_tracking_enabled()
RETURNS boolean
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, extensions
AS $$
DECLARE
  v_emp bigint;
BEGIN
  v_emp := public.my_employee_id();
  IF v_emp IS NULL THEN
    RAISE EXCEPTION 'برای این حساب، پرونده کارمندی پیدا نشد.';
  END IF;
  RETURN private.employee_location_tracking_enabled(v_emp);
END;
$$;
REVOKE ALL ON FUNCTION public.my_location_tracking_enabled() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.my_location_tracking_enabled() TO authenticated;

CREATE OR REPLACE FUNCTION public.record_location_ping(
  p_latitude double precision,
  p_longitude double precision,
  p_accuracy double precision DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, extensions
AS $$
DECLARE
  v_emp_id public.employees.id%type;
  v_active boolean;
  v_in_id public.attendance_events.id%type;
  v_state text;
  v_on_mission boolean := false;
  v_res jsonb;
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'ورود شما تأیید نشد؛ دوباره وارد شوید.';
  END IF;

  SELECT e.id, e.is_active INTO v_emp_id, v_active
  FROM public.employees e WHERE e.user_id = auth.uid();

  IF v_emp_id IS NULL THEN
    RAISE EXCEPTION 'برای این حساب، پرونده کارمندی پیدا نشد.';
  END IF;
  IF v_active IS FALSE THEN
    RAISE EXCEPTION 'حساب شما غیرفعال شده است؛ با مدیر مجموعه تماس بگیرید.';
  END IF;

  -- These employees send location only with explicit check-in/check-out actions.
  IF NOT private.employee_location_tracking_enabled(v_emp_id) THEN
    RETURN jsonb_build_object('success', true, 'skipped', true, 'tracking_disabled', true);
  END IF;

  IF p_latitude IS NULL OR p_longitude IS NULL
     OR p_latitude NOT BETWEEN -90 AND 90 OR p_longitude NOT BETWEEN -180 AND 180 THEN
    RAISE EXCEPTION 'مختصات نامعتبر است.';
  END IF;
  IF p_accuracy IS NOT NULL AND (p_accuracy < 0 OR p_accuracy::text IN ('NaN', 'Infinity', '-Infinity')) THEN
    RAISE EXCEPTION 'دقت GPS نامعتبر است.';
  END IF;

  SELECT ci.id INTO v_in_id
  FROM public.attendance_events ci
  WHERE ci.employee_id = v_emp_id
    AND ci.event_type::text = 'check_in'
    AND ci.occurred_at > now() - interval '24 hours'
    AND NOT EXISTS (
      SELECT 1 FROM public.attendance_events nx
      WHERE nx.employee_id = ci.employee_id
        AND nx.event_type::text = 'check_in'
        AND nx.occurred_at > ci.occurred_at
    )
    AND NOT EXISTS (
      SELECT 1 FROM public.attendance_events co
      WHERE co.check_in_event_id = ci.id AND co.event_type::text = 'check_out'
    )
  ORDER BY ci.occurred_at DESC
  LIMIT 1;

  IF v_in_id IS NULL THEN
    RETURN public._try_auto_reentry(v_emp_id::bigint, p_latitude, p_longitude);
  END IF;

  UPDATE public.gps_alerts SET resolved_at = now()
  WHERE employee_id = v_emp_id AND resolved_at IS NULL;

  v_state := public._zone_state(v_emp_id::bigint, p_latitude, p_longitude);
  IF split_part(v_state, '|', 1) = 'outside' THEN
    BEGIN
      SELECT EXISTS (
        SELECT 1 FROM public.mission_requests m
        WHERE m.employee_id = v_emp_id AND m.status = 'approved'
          AND now() BETWEEN m.start_at AND m.end_at
      ) INTO v_on_mission;
    EXCEPTION WHEN OTHERS THEN
      v_on_mission := false;
    END;

    IF NOT v_on_mission THEN
      BEGIN
        v_res := public.record_attendance(
          p_event_type => 'check_out',
          p_latitude => p_latitude,
          p_longitude => p_longitude
        )::jsonb;
        IF coalesce(v_res ->> 'success', '') <> 'true' THEN
          RAISE EXCEPTION 'check-out refused';
        END IF;

        INSERT INTO public.auto_exit_state (employee_id, kind, since, last_lat, last_lng)
        VALUES (v_emp_id::bigint, 'out_of_zone', now(), p_latitude, p_longitude)
        ON CONFLICT (employee_id) DO UPDATE
        SET kind = 'out_of_zone', since = now(),
            last_lat = excluded.last_lat, last_lng = excluded.last_lng;

        PERFORM public.notify_event(
          'zone_exit', v_emp_id::bigint, 'هشدار خروج از محدوده',
          'شما از محدودهٔ کاری (' || split_part(v_state, '|', 2) ||
          ') خارج شدید و خروج شما ثبت شد. با بازگشت به محدوده، ورود مجدد ثبت می‌شود.',
          true, true,
          'هشدار خروج از محدوده: ' || public._emp_name(v_emp_id::bigint) ||
          ' از محدودهٔ ' || split_part(v_state, '|', 2) || ' خارج شد و خروج ثبت شد.'
        );
        RETURN jsonb_build_object('success', true, 'auto_exit', true, 'reason', 'out_of_zone');
      EXCEPTION WHEN OTHERS THEN
        NULL;
      END;
    END IF;
  END IF;

  IF EXISTS (
    SELECT 1 FROM public.attendance_location_pings p
    WHERE p.check_in_event_id = v_in_id AND p.recorded_at > now() - interval '60 seconds'
  ) THEN
    RETURN jsonb_build_object('success', true, 'skipped', true);
  END IF;

  INSERT INTO public.attendance_location_pings
    (employee_id, check_in_event_id, latitude, longitude, accuracy_m)
  VALUES (v_emp_id, v_in_id, p_latitude, p_longitude, p_accuracy);

  RETURN jsonb_build_object('success', true);
END;
$$;

CREATE OR REPLACE FUNCTION public.gps_off_auto_checkout()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, extensions
AS $$
DECLARE
  v_emp bigint;
  v_in text;
  loc jsonb;
  v_res jsonb;
BEGIN
  v_emp := public.my_employee_id();
  IF v_emp IS NULL THEN
    RAISE EXCEPTION 'برای این حساب، پرونده کارمندی پیدا نشد.';
  END IF;
  IF NOT private.employee_location_tracking_enabled(v_emp) THEN
    RETURN jsonb_build_object('success', false, 'reason', 'tracking_disabled');
  END IF;

  v_in := public._open_check_in(v_emp);
  IF v_in IS NULL THEN
    RETURN jsonb_build_object('success', false, 'reason', 'no_open_check_in');
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.gps_alerts a
    WHERE a.employee_id = v_emp AND a.kind = 'gps_off'
      AND a.resolved_at IS NULL
      AND a.created_at <= now() - interval '9 minutes'
  ) THEN
    RETURN jsonb_build_object('success', false, 'reason', 'not_due');
  END IF;

  loc := public._last_location(v_emp, v_in);
  v_res := public.record_attendance(
    p_event_type => 'check_out',
    p_latitude => (loc ->> 'lat')::double precision,
    p_longitude => (loc ->> 'lng')::double precision
  )::jsonb;

  IF coalesce(v_res ->> 'success', '') <> 'true' THEN
    RETURN jsonb_build_object('success', false, 'reason', 'refused');
  END IF;

  INSERT INTO public.auto_exit_state (employee_id, kind, since, last_lat, last_lng)
  VALUES (v_emp, 'gps_off', now(), (loc ->> 'lat')::double precision, (loc ->> 'lng')::double precision)
  ON CONFLICT (employee_id) DO UPDATE
  SET kind = 'gps_off', since = now(),
      last_lat = excluded.last_lat, last_lng = excluded.last_lng;

  PERFORM public.notify_event(
    'gps_auto_exit', v_emp, 'خروج خودکار به‌دلیل قطع GPS',
    'GPS شما بیش از ۱۰ دقیقه خاموش بود و خروج شما ثبت شد. با روشن‌شدن GPS، ورود مجدد ثبت می‌شود.',
    true, true,
    public._emp_name(v_emp) || ': GPS را بیش از ۱۰ دقیقه خاموش کرد؛ خروج خودکار ثبت شد.'
  );
  RETURN jsonb_build_object('success', true);
END;
$$;

CREATE OR REPLACE FUNCTION public._try_auto_reentry(
  p_emp bigint, p_lat double precision, p_lng double precision
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, extensions
AS $$
DECLARE
  s public.auto_exit_state;
  v_end time;
  v_res jsonb;
  v_zone text;
  v_now_t time := (now() at time zone 'Asia/Tehran')::time;
BEGIN
  IF NOT private.employee_location_tracking_enabled(p_emp) THEN
    RETURN jsonb_build_object('success', false, 'reason', 'tracking_disabled');
  END IF;

  SELECT * INTO s FROM public.auto_exit_state WHERE employee_id = p_emp;
  IF s.employee_id IS NULL THEN
    RETURN jsonb_build_object('success', false, 'reason', 'no_open_check_in');
  END IF;
  IF s.since < now() - interval '14 hours' THEN
    DELETE FROM public.auto_exit_state WHERE employee_id = p_emp;
    RETURN jsonb_build_object('success', false, 'reason', 'no_open_check_in');
  END IF;

  BEGIN
    SELECT max(m.end_time) INTO v_end
    FROM public.monthly_work_schedules m
    WHERE m.employee_id = p_emp
      AND m.schedule_date = (now() at time zone 'Asia/Tehran')::date
      AND m.status = 'work' AND m.end_time > m.start_time;
  EXCEPTION WHEN OTHERS THEN
    v_end := NULL;
  END;

  IF v_end IS NOT NULL AND v_now_t > v_end THEN
    DELETE FROM public.auto_exit_state WHERE employee_id = p_emp;
    RETURN jsonb_build_object('success', false, 'reason', 'no_open_check_in', 'note', 'shift_over');
  END IF;

  IF s.kind = 'out_of_zone' THEN
    v_zone := public._zone_state(p_emp, p_lat, p_lng);
    IF split_part(v_zone, '|', 1) NOT IN ('inside', 'none') THEN
      RETURN jsonb_build_object('success', false, 'reason', 'auto_exited', 'kind', s.kind);
    END IF;
  END IF;

  BEGIN
    v_res := public.record_attendance(
      p_event_type => 'check_in', p_latitude => p_lat, p_longitude => p_lng
    )::jsonb;
    IF coalesce(v_res ->> 'success', '') <> 'true' THEN
      RAISE EXCEPTION 'check-in refused';
    END IF;

    DELETE FROM public.auto_exit_state WHERE employee_id = p_emp;
    PERFORM public.notify_event(
      'auto_reentry', p_emp, 'ورود مجدد ثبت شد',
      CASE WHEN s.kind = 'out_of_zone'
        THEN 'به محدوده بازگشتید؛ ورود مجدد شما ثبت شد.'
        ELSE 'GPS روشن شد؛ ورود مجدد شما ثبت شد.' END,
      true, false,
      public._emp_name(p_emp) || ': ورود مجدد ثبت شد (' ||
      CASE WHEN s.kind = 'out_of_zone' THEN 'بازگشت به محدوده' ELSE 'روشن‌شدن GPS' END || ').'
    );
    RETURN jsonb_build_object('success', true, 'reentered', true);
  EXCEPTION WHEN OTHERS THEN
    RETURN jsonb_build_object('success', false, 'reason', 'auto_exited', 'kind', s.kind);
  END;
END;
$$;

CREATE OR REPLACE FUNCTION public.report_gps_issue(p_kind text, p_message text DEFAULT NULL)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, extensions
AS $$
DECLARE
  v_emp bigint;
BEGIN
  v_emp := public.my_employee_id();
  IF v_emp IS NULL THEN
    RETURN jsonb_build_object('success', false);
  END IF;
  IF NOT private.employee_location_tracking_enabled(v_emp) THEN
    RETURN jsonb_build_object('success', true, 'skipped', true, 'tracking_disabled', true);
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.gps_alerts a
    WHERE a.employee_id = v_emp AND a.kind = p_kind AND a.resolved_at IS NULL
  ) THEN
    INSERT INTO public.gps_alerts (employee_id, kind, message)
    VALUES (v_emp, left(p_kind, 40), left(p_message, 300));
  END IF;
  RETURN jsonb_build_object('success', true);
END;
$$;

CREATE OR REPLACE FUNCTION public.sms_scan_silent()
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, extensions
AS $$
DECLARE
  v_min int;
  n int := 0;
  r record;
BEGIN
  SELECT silent_minutes INTO v_min FROM public.sms_settings WHERE id = 1;
  v_min := coalesce(v_min, 15);

  FOR r IN
    WITH open_in AS (
      SELECT DISTINCT ON (ci.employee_id)
        ci.employee_id, ci.id AS check_in_id, ci.occurred_at
      FROM public.attendance_events ci
      WHERE ci.event_type::text = 'check_in'
        AND ci.occurred_at > now() - interval '16 hours'
        AND private.employee_location_tracking_enabled(ci.employee_id)
        AND NOT EXISTS (
          SELECT 1 FROM public.attendance_events co
          WHERE co.check_in_event_id = ci.id AND co.event_type::text = 'check_out'
        )
      ORDER BY ci.employee_id, ci.occurred_at DESC
    ),
    last_ping AS (
      SELECT p.check_in_event_id, max(p.recorded_at) AS at
      FROM public.attendance_location_pings p
      GROUP BY p.check_in_event_id
    )
    SELECT oi.employee_id
    FROM open_in oi
    LEFT JOIN last_ping lp ON lp.check_in_event_id = oi.check_in_id
    WHERE coalesce(lp.at, oi.occurred_at) < now() - make_interval(mins => v_min)
      AND NOT EXISTS (
        SELECT 1 FROM public.gps_alerts a
        WHERE a.employee_id = oi.employee_id AND a.resolved_at IS NULL
      )
  LOOP
    INSERT INTO public.gps_alerts (employee_id, kind, message)
    VALUES (r.employee_id, 'no_signal', 'موقعیت چند دقیقه است ارسال نشده');
    n := n + 1;
  END LOOP;
  RETURN n;
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_gps_status(p_silent_minutes integer DEFAULT 15)
RETURNS TABLE(
  employee_id bigint,
  full_name text,
  check_in_at timestamp with time zone,
  last_ping_at timestamp with time zone,
  silent_minutes integer,
  open_alert_kinds text,
  open_alert_since timestamp with time zone
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, extensions
AS $$
BEGIN
  IF NOT public.is_admin() THEN
    RAISE EXCEPTION 'فقط مدیر مجموعه اجازهٔ دیدن این بخش را دارد.';
  END IF;

  RETURN QUERY
  WITH open_in AS (
    SELECT DISTINCT ON (ci.employee_id)
      ci.employee_id, ci.id AS check_in_id, ci.occurred_at
    FROM public.attendance_events ci
    WHERE ci.event_type::text = 'check_in'
      AND ci.occurred_at > now() - interval '24 hours'
      AND NOT EXISTS (
        SELECT 1 FROM public.attendance_events co
        WHERE co.check_in_event_id = ci.id AND co.event_type::text = 'check_out'
      )
    ORDER BY ci.employee_id, ci.occurred_at DESC
  ),
  last_ping AS (
    SELECT p.check_in_event_id, max(p.recorded_at) AS at
    FROM public.attendance_location_pings p
    GROUP BY p.check_in_event_id
  ),
  alerts AS (
    SELECT a.employee_id, string_agg(DISTINCT a.kind, ',') AS kinds, min(a.created_at) AS since
    FROM public.gps_alerts a
    WHERE a.resolved_at IS NULL
    GROUP BY a.employee_id
  )
  SELECT e.id::bigint,
    e.full_name::text,
    oi.occurred_at,
    lp.at,
    (extract(epoch FROM (now() - coalesce(lp.at, oi.occurred_at))) / 60)::int,
    al.kinds,
    al.since
  FROM public.employees e
  LEFT JOIN open_in oi ON oi.employee_id = e.id
  LEFT JOIN last_ping lp ON lp.check_in_event_id = oi.check_in_id
  LEFT JOIN alerts al ON al.employee_id = e.id
  WHERE private.employee_location_tracking_enabled(e.id)
    AND (
      al.employee_id IS NOT NULL
      OR (
        oi.employee_id IS NOT NULL
        AND coalesce(lp.at, oi.occurred_at) < now() - make_interval(mins => p_silent_minutes)
      )
    )
  ORDER BY 5 DESC NULLS LAST;
END;
$$;

-- Clear only stale monitoring alerts for these two employees; attendance data is untouched.
UPDATE public.gps_alerts
SET resolved_at = now()
WHERE employee_id IN (8, 9) AND resolved_at IS NULL;
