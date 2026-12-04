ALTER TABLE tna.appointment_type_policy
    DROP CONSTRAINT appointment_type_policy_code_check,
    ALTER COLUMN code TYPE varchar(40);

CREATE FUNCTION tna.seed_appointment_types(_tenant uuid) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $body$
DECLARE _group uuid; _previous text;
BEGIN
    _previous := current_setting('app.tenant_id', true);
    PERFORM set_config('app.tenant_id', _tenant::text, true);

    INSERT INTO tna.common_code_group(tenant_id,id,code,name,description,system_owned)
    VALUES (_tenant,gen_random_uuid(),'APPOINTMENT_TYPE','발령구분','인사 발령에 사용하는 구분',true)
    ON CONFLICT(tenant_id,code) DO UPDATE SET active=true,system_owned=true
    RETURNING id INTO _group;

    INSERT INTO tna.common_code(tenant_id,id,group_id,code,name,sort_order,system_owned)
    VALUES (_tenant,gen_random_uuid(),_group,'HIRE','입사',0,true),
           (_tenant,gen_random_uuid(),_group,'TRANSFER','전보',1,true),
           (_tenant,gen_random_uuid(),_group,'JOB_CHANGE','직무변경',2,true)
    ON CONFLICT(tenant_id,group_id,code) DO UPDATE SET active=true,system_owned=true;

    PERFORM set_config('app.tenant_id', coalesce(_previous,''), true);
END $body$;
REVOKE ALL ON FUNCTION tna.seed_appointment_types(uuid) FROM PUBLIC;

CREATE FUNCTION tna.provision_appointment_types() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $body$
BEGIN
    PERFORM tna.seed_appointment_types(NEW.id);
    RETURN NEW;
END $body$;
REVOKE ALL ON FUNCTION tna.provision_appointment_types() FROM PUBLIC;
CREATE TRIGGER tenant_appointment_types_provision AFTER INSERT ON platform.tenant_registry
    FOR EACH ROW EXECUTE FUNCTION tna.provision_appointment_types();

CREATE POLICY appointment_types_registry_scan ON platform.tenant_registry FOR SELECT TO tna_migration USING(true);
DO $body$
DECLARE _tenant uuid;
BEGIN
    FOR _tenant IN SELECT id FROM platform.tenant_registry LOOP
        PERFORM tna.seed_appointment_types(_tenant);
    END LOOP;
END $body$;
DROP POLICY appointment_types_registry_scan ON platform.tenant_registry;
