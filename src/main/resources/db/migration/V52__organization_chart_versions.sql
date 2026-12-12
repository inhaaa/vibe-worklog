-- Organization chart versions effective from a start date. The applied version mirrors tna.organization;
-- future versions are snapshots applied on their start date.
CREATE TABLE tna.org_chart_version (
    tenant_id uuid NOT NULL REFERENCES platform.tenant_registry (id),
    id uuid NOT NULL,
    name varchar(120) NOT NULL,
    valid_from date NOT NULL,
    applied_at timestamptz(3),
    apply_error varchar(500),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by uuid,
    updated_at timestamptz(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by uuid,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, valid_from),
    FOREIGN KEY (tenant_id, created_by) REFERENCES tna.tenant_account (tenant_id, id),
    FOREIGN KEY (tenant_id, updated_by) REFERENCES tna.tenant_account (tenant_id, id),
    CONSTRAINT org_chart_version_name_not_blank CHECK (name = btrim(name) AND name <> ''),
    CONSTRAINT org_chart_version_version_nonnegative CHECK (version >= 0)
);

CREATE TABLE tna.org_chart_node (
    tenant_id uuid NOT NULL,
    version_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    parent_id uuid,
    name varchar(120) NOT NULL,
    sort_order integer NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, version_id, organization_id),
    FOREIGN KEY (tenant_id, version_id) REFERENCES tna.org_chart_version (tenant_id, id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id, organization_id) REFERENCES tna.organization (tenant_id, id),
    FOREIGN KEY (tenant_id, parent_id) REFERENCES tna.organization (tenant_id, id),
    CONSTRAINT org_chart_node_parent_not_self CHECK (parent_id IS NULL OR parent_id <> organization_id),
    CONSTRAINT org_chart_node_name_not_blank CHECK (name = btrim(name) AND name <> ''),
    CONSTRAINT org_chart_node_sort_order_range CHECK (sort_order BETWEEN 0 AND 999999)
);

ALTER TABLE tna.org_chart_version ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.org_chart_version FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.org_chart_version TO tna_app,tna_migration
    USING (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid);
ALTER TABLE tna.org_chart_node ENABLE ROW LEVEL SECURITY;
ALTER TABLE tna.org_chart_node FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tna.org_chart_node TO tna_app,tna_migration
    USING (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('app.tenant_id',true),'')::uuid);

REVOKE ALL ON tna.org_chart_version, tna.org_chart_node FROM PUBLIC;
GRANT SELECT, INSERT, DELETE ON tna.org_chart_version, tna.org_chart_node TO tna_app;
GRANT UPDATE (name, applied_at, apply_error, version, updated_at, updated_by) ON tna.org_chart_version TO tna_app;
GRANT UPDATE (parent_id, name, sort_order) ON tna.org_chart_node TO tna_app;

-- One-time: every company that already has organizations gets an applied '최초 조직도' with its active organizations.
CREATE POLICY org_chart_versions_registry_scan ON platform.tenant_registry FOR SELECT TO tna_migration USING (true);
DO $body$
DECLARE _tenant uuid; _version uuid;
BEGIN
    FOR _tenant IN SELECT id FROM platform.tenant_registry LOOP
        PERFORM pg_catalog.set_config('app.tenant_id',_tenant::text,true);
        IF EXISTS (SELECT 1 FROM tna.organization WHERE tenant_id=_tenant) THEN
            _version := gen_random_uuid();
            INSERT INTO tna.org_chart_version(tenant_id,id,name,valid_from,applied_at)
            SELECT _tenant,_version,'최초 조직도',min((created_at AT TIME ZONE 'Asia/Seoul')::date),CURRENT_TIMESTAMP
            FROM tna.organization WHERE tenant_id=_tenant;
            INSERT INTO tna.org_chart_node(tenant_id,version_id,organization_id,parent_id,name,sort_order)
            SELECT _tenant,_version,id,parent_id,name,sort_order FROM tna.organization WHERE tenant_id=_tenant AND active;
        END IF;
    END LOOP;
    PERFORM pg_catalog.set_config('app.tenant_id','',true);
END $body$;
DROP POLICY org_chart_versions_registry_scan ON platform.tenant_registry;
