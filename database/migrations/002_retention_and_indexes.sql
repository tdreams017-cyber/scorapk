-- ORBIT CONTROL Migration 002: Retention policies, cleanup functions, and operational views

CREATE OR REPLACE FUNCTION purge_expired_orbit_records()
RETURNS TABLE(purged_logs INTEGER, purged_nonces INTEGER, purged_tokens INTEGER)
LANGUAGE plpgsql
AS $$
DECLARE
    v_logs INTEGER := 0;
    v_nonces INTEGER := 0;
    v_tokens INTEGER := 0;
BEGIN
    DELETE FROM audit_logs al
    USING user_settings us
    WHERE al.user_id = us.user_id
      AND al.created_at < NOW() - make_interval(days => us.audit_retention_days);
    GET DIAGNOSTICS v_logs = ROW_COUNT;

    DELETE FROM replay_nonces WHERE expires_at < NOW();
    GET DIAGNOSTICS v_nonces = ROW_COUNT;

    DELETE FROM pairing_tokens
    WHERE mode = 'ONE_TIME' AND expires_at < NOW() - INTERVAL '24 hours';
    GET DIAGNOSTICS v_tokens = ROW_COUNT;

    RETURN QUERY SELECT v_logs, v_nonces, v_tokens;
END;
$$;

CREATE OR REPLACE VIEW v_active_orbit_sessions AS
SELECT
    s.id AS session_id,
    s.session_type,
    s.state,
    s.started_at,
    s.expires_at,
    m.device_name AS master_name,
    n.device_name AS node_name,
    (n.telemetry_json->>'batteryPercent')::int AS battery_percent,
    u.email AS owner_email
FROM device_sessions s
JOIN devices m ON m.id = s.master_device_id
JOIN devices n ON n.id = s.node_device_id
JOIN users u ON u.id = s.user_id
WHERE s.state IN ('REQUESTING', 'ACTIVE', 'PAUSED');
