package kr.tna.workspace;

import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Comparator;
import java.util.List;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.tenant.BusinessCommands;
import kr.tna.org.EmployeePersonnelMapper;
import kr.tna.org.OrgException;
import org.springframework.stereotype.Service;

@Service
public final class WorkspaceAnniversaries {
    public record Entry(String employeeName, String date) { }

    private final BusinessCommands commands;
    private final EmployeePersonnelMapper personnel;
    private final WorkspaceAnniversaryMapper mapper;

    public WorkspaceAnniversaries(BusinessCommands commands, EmployeePersonnelMapper personnel,
            WorkspaceAnniversaryMapper mapper) {
        this.commands = commands;
        this.personnel = personnel;
        this.mapper = mapper;
    }

    public List<Entry> forHome(TnaPrincipal actor, LocalDate today) {
        if (actor != null && actor.roles().contains("ATTENDANCE_ADMIN")) {
            try {
                return commands.readShared(actor, "ATTENDANCE_ADMIN", () -> {
                    String firstDay = MonthDay.from(today).toString().substring(2);
                    return mapper.organization(actor.tenantId(), actor.employeeId(), today).stream()
                            .sorted(Comparator.comparing((Entry entry) -> entry.date().compareTo(firstDay) < 0)
                                    .thenComparing(Entry::date).thenComparing(Entry::employeeName))
                            .toList();
                });
            } catch (OrgException error) {
                if (error.status() != 403) throw error;
            }
        }
        return commands.read(actor, () -> {
            personnel.lock(actor.tenantId());
            var birthday = mapper.self(actor.tenantId(), actor.employeeId(), today);
            return birthday == null ? List.of() : List.of(birthday);
        });
    }
}
