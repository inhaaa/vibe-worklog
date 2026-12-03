package kr.tna.org;

import static kr.tna.org.OrgCommands.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.BulkData.Operation;
import kr.tna.org.BulkData.OrganizationRow;
import kr.tna.org.OrgChartMapper.Node;
import kr.tna.org.OrgChartMapper.Version;
import kr.tna.org.OrgData.Organization;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 시작일별 조직도 버전. 가장 최근에 적용된 버전은 조직 행(tna.organization)과 늘 같고,
 * 예정 버전은 시작일에 적용(배치 또는 저장 즉시)되어 조직 행의 상위·이름·순서·사용 여부를 바꾼다.
 */
@Service
public final class OrgChartService {
    public enum Status { PAST, CURRENT, FUTURE, PENDING }
    public record VersionView(UUID id, String name, LocalDate validFrom, LocalDate lastDay, Status status,
                              String applyError, long version, int nodeCount) { }
    public record CreateForm(UUID commandId, LocalDate validFrom, String name, String reason) { }
    public record ChartView(LocalDate today, List<VersionView> versions, VersionView selected, boolean editable,
                            BulkData.Sheet sheet, CreateForm createForm) { }

    private final OrgChartMapper charts;
    private final OrganizationAdminMapper organizations;
    private final OrgCommands commands;
    private final JsonMapper json = JsonMapper.builder().build();

    public OrgChartService(OrgChartMapper charts, OrganizationAdminMapper organizations, OrgCommands commands) {
        this.charts = charts; this.organizations = organizations; this.commands = commands;
    }

    public ChartView view(TnaPrincipal actor, UUID requested, BulkData.Form<OrganizationRow> draft,
                          List<BulkData.FieldError> errors, CreateForm createForm) {
        return commands.read(actor, () -> {
            UUID tenant = actor.tenantId();
            LocalDate today = commands.today();
            var versions = views(tenant, today);
            var selected = versions.stream().filter(v -> v.id().equals(requested)).findFirst()
                    .or(() -> versions.stream().filter(v -> v.status() == Status.CURRENT).findFirst())
                    .or(() -> versions.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(versions.getLast()))
                    .orElse(null);
            BulkData.Sheet sheet = null;
            if (selected != null) {
                var latest = charts.nodes(tenant, selected.id()).stream().map(n -> organization(n, selected.version())).toList();
                sheet = BulkData.organizations(draft == null ? UUID.randomUUID() : draft.commandId(),
                        draft == null ? "" : draft.reason(), latest, draft == null ? List.of() : draft.rows(),
                        draft == null ? List.of() : errors);
            }
            return new ChartView(today, versions, selected, selected != null && selected.status() != Status.PAST, sheet,
                    createForm != null ? createForm : new CreateForm(UUID.randomUUID(), null, "", ""));
        });
    }

    public UUID create(TnaPrincipal actor, CreateForm form) {
        LocalDate today = commands.today();
        if (form.validFrom() == null || form.validFrom().isBefore(today)) {
            throw OrgException.invalid("시작일은 서울 기준 오늘 이후로 지정해 주세요.");
        }
        String name = form.name() == null || form.name().isBlank() ? form.validFrom() + " 조직도" : requiredText(form.name(), 120, "조직도명");
        String action = "ORG_CHART_CREATE";
        return commands.execute(actor, form.commandId(), action, "ORG_CHART", fingerprint(action, form.validFrom(), name),
                form.reason(), () -> {
                    UUID tenant = actor.tenantId();
                    var versions = charts.versions(tenant);
                    if (versions.stream().anyMatch(v -> v.validFrom().equals(form.validFrom()))) {
                        throw OrgException.invalid("같은 시작일의 조직도가 이미 있습니다.");
                    }
                    UUID id = UUID.randomUUID();
                    charts.insertVersion(tenant, id, name, form.validFrom(), null, actor.accountId());
                    var source = versions.stream().filter(v -> v.validFrom().isBefore(form.validFrom()))
                            .reduce((first, second) -> second).orElse(null);
                    if (source != null) charts.copyNodes(tenant, source.id(), id);
                    else charts.mirrorOrganizations(tenant, id);
                    if (!form.validFrom().isAfter(today)) apply(tenant, id, actor.accountId());
                    return new OrgCommands.Change(id, null, Map.of("name", name, "validFrom", form.validFrom().toString()));
                });
    }

    public UUID delete(TnaPrincipal actor, UUID id, Long expectedVersion, java.util.UUID commandId, String reason) {
        String action = "ORG_CHART_DELETE";
        return commands.execute(actor, commandId, action, "ORG_CHART", fingerprint(action, id, expectedVersion), reason, () -> {
            UUID tenant = actor.tenantId();
            var version = require(tenant, id);
            checkVersion(expectedVersion, version.version());
            if (version.appliedAt() != null || !version.validFrom().isAfter(commands.today())) {
                throw OrgException.invalid("아직 시작하지 않은 조직도만 삭제할 수 있습니다.");
            }
            charts.deleteVersion(tenant, id);
            return new OrgCommands.Change(id, Map.of("name", version.name(), "validFrom", version.validFrom().toString()), Map.of());
        });
    }

    public BulkData.Result save(TnaPrincipal actor, UUID versionId, Long expectedVersion, BulkData.Form<OrganizationRow> form) {
        String reason = OrgBulkService.validateForm(form);
        var rows = form.rows().stream().map(row -> new OrganizationRow(row.clientRowId(), row.id(), row.expectedVersion(),
                row.operation(), row.code(), row.operation() == Operation.DEACTIVATE ? row.name()
                : OrgBulkService.text(row, "name", () -> requiredText(row.name(), 120, "조직 이름")), row.parentId(),
                row.active(), null, OrgBulkService.sortOrder(row), row.parentClientRowId())).toList();
        OrgBulkService.checkParentReferences(rows);
        String action = "ORG_CHART_SAVE";
        return commands.executeBatch(actor, form.commandId(), action, "ORG_CHART",
                fingerprint(action, versionId, expectedVersion, reason, json.writeValueAsString(rows)), reason, () -> {
                    UUID tenant = actor.tenantId();
                    LocalDate today = commands.today();
                    var version = require(tenant, versionId);
                    var status = status(version, charts.versions(tenant), today);
                    if (status == Status.PAST) throw OrgException.invalid("지난 조직도는 바꿀 수 없습니다.");
                    checkVersion(expectedVersion, version.version());
                    Map<UUID, Node> before = new LinkedHashMap<>();
                    for (var node : charts.nodes(tenant, versionId)) before.put(node.organizationId(), node);
                    Map<UUID, Node> after = new LinkedHashMap<>(before);
                    Map<UUID, OrganizationRow> changed = new LinkedHashMap<>();
                    Map<String, UUID> created = new HashMap<>();
                    for (var row : rows) if (row.operation() == Operation.CREATE) created.put(row.clientRowId(), UUID.randomUUID());
                    var createdAt = commands.creationTime();
                    var codes = new OrganizationCodes(createdAt, organizations.codes(tenant));
                    for (var row : rows) {
                        UUID id = row.operation() == Operation.CREATE ? created.get(row.clientRowId()) : row.id();
                        if (row.operation() != Operation.CREATE && !before.containsKey(id)) throw OrgException.notFound();
                        if (row.operation() == Operation.DEACTIVATE) {
                            after.remove(id);
                        } else {
                            UUID parent = row.parentClientRowId() == null ? row.parentId() : created.get(row.parentClientRowId());
                            int order = row.sortOrder() != null ? row.sortOrder() : before.containsKey(id) ? before.get(id).sortOrder() : 0;
                            String code = before.containsKey(id) ? before.get(id).code()
                                    : OrgBulkService.text(row, "code", () -> codes.issue(OrganizationCodes.normalize(row.code())));
                            after.put(id, new Node(id, code, parent, row.name(), order));
                        }
                        changed.put(id, row);
                    }
                    validate(after, changed);
                    for (var entry : changed.entrySet()) {
                        UUID id = entry.getKey();
                        Node old = before.get(id), current = after.get(id);
                        if (old == null) {
                            organizations.insert(tenant, new Organization(id, current.code(), current.name(), null, false, 0, null,
                                    current.sortOrder()), actor.accountId(), createdAt);
                        }
                    }
                    var changes = new ArrayList<BulkData.Change>();
                    for (var entry : changed.entrySet()) {
                        UUID id = entry.getKey();
                        Node old = before.get(id), current = after.get(id);
                        if (current == null) charts.deleteNode(tenant, versionId, id);
                        else if (old == null) charts.insertNode(tenant, versionId, id, current.parentId(), current.name(), current.sortOrder());
                        else charts.updateNode(tenant, versionId, id, current.parentId(), current.name(), current.sortOrder());
                        changes.add(new BulkData.Change(entry.getValue().clientRowId(), id, version.version() + 1, old, current));
                    }
                    if (charts.touch(tenant, versionId, version.version(), actor.accountId()) != 1) {
                        throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 확인해 주세요.");
                    }
                    if (status == Status.CURRENT || status == Status.PENDING) {
                        try { apply(tenant, versionId, actor.accountId()); }
                        catch (OrgException failure) { throw new BulkException(failure.status(), failure.getMessage(), "", "rows"); }
                    }
                    return changes;
                });
    }

    /**
     * 버전 내용대로 조직 행을 맞춘다. 호출하는 쪽 트랜잭션(회사 문맥·잠금 포함)에서 실행한다.
     * 버전에 없는 활성 조직은 비활성으로 바꾸며, 오늘 또는 미래 소속이 남아 있으면 거부한다.
     */
    void apply(UUID tenant, UUID versionId, UUID actorId) {
        var nodes = charts.nodes(tenant, versionId).stream().collect(Collectors.toMap(Node::organizationId, n -> n));
        LocalDate today = commands.today();
        for (var organization : organizations.options(tenant)) {
            Node node = nodes.get(organization.id());
            if (node == null) {
                if (!organization.active()) continue;
                if (organizations.hasCurrentOrFutureAssignments(tenant, organization.id(), today)) {
                    throw OrgException.invalid(organization.name() + "에 오늘 또는 미래 소속 사원이 있어 조직도에서 뺄 수 없습니다.");
                }
                update(tenant, organization, organization.parentId(), organization.name(), organization.sortOrder(), false, actorId);
            } else if (!organization.active() || !Objects.equals(organization.parentId(), node.parentId())
                    || !organization.name().equals(node.name()) || organization.sortOrder() != node.sortOrder()) {
                update(tenant, organization, node.parentId(), node.name(), node.sortOrder(), true, actorId);
            }
        }
        charts.markApplied(tenant, versionId);
    }

    /** 조직 행을 직접 바꾸는 기존 경로(단건 화면·결재 단위 저장) 뒤에 호출해 적용중 버전을 조직 행과 같게 만든다. */
    void reflect(UUID tenant, UUID actorId) {
        var current = latestApplied(charts.versions(tenant), commands.today());
        UUID id;
        if (current == null) {
            id = UUID.randomUUID();
            charts.insertVersion(tenant, id, "최초 조직도", commands.today(), java.time.Instant.now(), actorId);
        } else {
            id = current.id();
            if (charts.touch(tenant, id, current.version(), actorId) != 1) {
                throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 확인해 주세요.");
            }
            charts.deleteNodes(tenant, id);
        }
        charts.mirrorOrganizations(tenant, id);
    }

    /** 배치: 시작일이 지난 최신 미적용 버전이 있으면 적용할 버전 ID와 처리자를 돌려준다. */
    Version due(UUID tenant, LocalDate today) {
        var due = charts.versions(tenant).stream().filter(v -> !v.validFrom().isAfter(today)).reduce((a, b) -> b).orElse(null);
        return due == null || due.appliedAt() != null ? null : due;
    }

    void markFailed(UUID tenant, UUID versionId, String error) {
        charts.markFailed(tenant, versionId, error.length() > 500 ? error.substring(0, 500) : error);
    }

    private void update(UUID tenant, Organization old, UUID parentId, String name, int sortOrder, boolean active, UUID actorId) {
        var updated = new Organization(old.id(), old.code(), name, parentId, active, old.version(), old.approvalUnit(), sortOrder);
        if (organizations.update(tenant, updated, actorId) != 1) {
            throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 확인해 주세요.");
        }
    }

    private static void validate(Map<UUID, Node> after, Map<UUID, OrganizationRow> changed) {
        for (var node : after.values()) {
            if (node.parentId() != null && !after.containsKey(node.parentId())) {
                var row = changed.getOrDefault(node.organizationId(), changed.get(node.parentId()));
                throw new BulkException(422, "상위 조직이 이 조직도에 없습니다. 하위 조직을 먼저 옮기거나 함께 비활성화해 주세요.",
                        row == null ? "" : row.clientRowId(), "parentId");
            }
            var seen = new HashSet<UUID>();
            for (UUID cursor = node.organizationId(); cursor != null; cursor = after.get(cursor).parentId()) {
                if (!seen.add(cursor)) {
                    var row = changed.getOrDefault(node.organizationId(), changed.values().iterator().next());
                    throw new BulkException(422, "조직은 자신이나 하위 조직을 상위 조직으로 지정할 수 없습니다.", row.clientRowId(), "parentId");
                }
            }
        }
    }

    private List<VersionView> views(UUID tenant, LocalDate today) {
        var versions = charts.versions(tenant);
        var result = new ArrayList<VersionView>();
        for (int index = 0; index < versions.size(); index++) {
            var version = versions.get(index);
            LocalDate lastDay = index + 1 < versions.size() ? versions.get(index + 1).validFrom().minusDays(1) : null;
            result.add(new VersionView(version.id(), version.name(), version.validFrom(), lastDay, status(version, versions, today),
                    version.applyError(), version.version(), charts.nodes(tenant, version.id()).size()));
        }
        return result;
    }

    /** 적용중 = 적용된 버전 중 시작일이 가장 늦은 것. 시작일이 지났는데 아직 적용 전이면 대기(실패 포함)다. */
    static Status status(Version version, List<Version> all, LocalDate today) {
        var current = latestApplied(all, today);
        if (current != null && current.id().equals(version.id())) return Status.CURRENT;
        if (version.validFrom().isAfter(today)) return Status.FUTURE;
        boolean newerDue = all.stream().anyMatch(other -> !other.validFrom().isAfter(today) && other.validFrom().isAfter(version.validFrom()));
        if (version.appliedAt() == null && !newerDue) return Status.PENDING;
        return Status.PAST;
    }

    private static Version latestApplied(List<Version> all, LocalDate today) {
        return all.stream().filter(v -> v.appliedAt() != null && !v.validFrom().isAfter(today)).reduce((a, b) -> b).orElse(null);
    }

    private Version require(UUID tenant, UUID id) {
        var version = charts.version(tenant, id);
        if (version == null) throw OrgException.notFound();
        return version;
    }

    private static Organization organization(Node node, long chartVersion) {
        return new Organization(node.organizationId(), node.code(), node.name(), node.parentId(), true, chartVersion, null, node.sortOrder());
    }
}
