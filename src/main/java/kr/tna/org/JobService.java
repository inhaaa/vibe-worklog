package kr.tna.org;

import static kr.tna.org.OrgCommands.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.BulkData.Operation;
import kr.tna.org.JobData.*;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public final class JobService {
    private final JobMapper mapper;
    private final OrgCommands commands;
    private final JsonMapper json=JsonMapper.builder().build();
    public JobService(JobMapper mapper,OrgCommands commands){this.mapper=mapper;this.commands=commands;}

    public View view(TnaPrincipal actor,String q,int page,BulkData.Form<JobRow> draft,List<BulkData.FieldError> errors) {
        String query=q==null||q.isBlank()?"":requiredText(q,120,"검색어");int offset=offset(page);
        return commands.readShared(actor,()->{
            var found=mapper.jobs(actor.tenantId(),query,offset);var jobs=List.copyOf(found.subList(0,Math.min(50,found.size())));
            return new View(query,page,found.size()>50,jobs,sheet(actor.tenantId(),jobs,draft,errors));
        });
    }
    /** Active names for the personnel 직무 select; the same name under two codes is offered once. */
    public List<String> activeNames(TnaPrincipal actor) {
        return commands.read(actor,()->List.copyOf(new LinkedHashSet<>(mapper.activeNames(actor.tenantId()))));
    }
    public BulkData.Result save(TnaPrincipal actor,BulkData.Form<JobRow> form) {
        String reason=validate(form);
        var rows=form.rows().stream().map(r->new JobRow(r.clientRowId(),r.id(),r.expectedVersion(),r.operation(),
                text(r,"code",r.code(),40,"직무코드"),text(r,"name",r.name(),120,"직무명"),order(r,r.sortOrder()),r.operation()!=Operation.DEACTIVATE&&r.active())).toList();
        return commands.executeBatch(actor,form.commandId(),"JOB_BULK","JOB",fingerprint("JOB_BULK",reason,json.writeValueAsString(rows)),reason,()->{
            var codes=new HashSet<String>();var before=new LinkedHashMap<String,Job>();var after=new LinkedHashMap<String,Job>();
            for(var row:rows){
                Job old=row.id()==null?null:require(actor.tenantId(),row.id());
                if(old!=null){version(row,old.version());if(!old.code().equals(row.code()))throw issue(row,"code",422,"직무코드는 저장 후 변경할 수 없습니다.");}
                Job existing=mapper.jobCode(actor.tenantId(),row.code());
                if(!codes.add(row.code())||existing!=null&&!existing.id().equals(row.id()))throw issue(row,"code",422,"이미 사용 중인 직무코드입니다.");
                before.put(row.clientRowId(),old);after.put(row.clientRowId(),new Job(old==null?UUID.randomUUID():old.id(),row.code(),row.name(),row.sortOrder(),row.active(),old==null?0:old.version()+1));
            }
            var changes=new ArrayList<BulkData.Change>();for(var row:rows){var old=before.get(row.clientRowId());var current=after.get(row.clientRowId());
                changed(old==null?mapper.insert(actor.tenantId(),current,actor.accountId()):mapper.update(actor.tenantId(),current,old.version(),actor.accountId()));
                changes.add(new BulkData.Change(row.clientRowId(),current.id(),current.version(),old,current));}return changes;
        });
    }
    private Job require(UUID tenant,UUID id){var value=mapper.job(tenant,id);if(value==null)throw OrgException.notFound();return value;}
    /** Latest page rows overlaid with a failed draft; drafted rows outside the page keep their latest value for comparison. */
    private BulkData.Sheet sheet(UUID tenant,List<Job> latest,BulkData.Form<JobRow> draft,List<BulkData.FieldError> errors) {
        var originals=new LinkedHashMap<UUID,Job>();for(var job:latest)originals.put(job.id(),job);
        if(draft!=null&&draft.rows().size()<=50)for(var row:draft.rows())if(row.id()!=null)originals.computeIfAbsent(row.id(),id->require(tenant,id));
        var rows=new ArrayList<JobRow>();for(var job:originals.values())rows.add(new JobRow(job.id().toString(),job.id(),job.version(),Operation.UPDATE,job.code(),job.name(),job.sortOrder(),job.active()));
        if(draft!=null){var replaced=new HashSet<UUID>();for(var row:draft.rows()){int index=-1;if(row.id()!=null&&replaced.add(row.id()))for(int i=0;i<rows.size();i++)if(row.id().equals(rows.get(i).id())){index=i;break;}if(index<0)rows.add(row);else rows.set(index,row);}}
        return new BulkData.Sheet(draft==null?UUID.randomUUID():draft.commandId(),draft==null?"":draft.reason(),List.copyOf(rows),List.copyOf(originals.values()),errors);
    }
    private static String validate(BulkData.Form<JobRow> form){
        if(form==null||form.commandId()==null)throw new BulkException(422,"명령 식별자가 필요합니다.","","commandId");
        String reason;try{reason=requiredText(form.reason(),500,"변경 사유");}catch(OrgException e){throw new BulkException(e.status(),e.getMessage(),"","reason");}
        if(form.rows()==null||form.rows().isEmpty()||form.rows().size()>50)throw new BulkException(422,"한 번에 변경한 1~50행을 저장해 주세요.","","rows");
        var clients=new HashSet<String>();var ids=new HashSet<UUID>();for(var row:form.rows()){
            if(row==null||row.clientRowId()==null||row.operation()==null)throw new BulkException(422,"행 식별자와 작업이 필요합니다.","","rows");
            try{if(!UUID.fromString(row.clientRowId()).toString().equals(row.clientRowId()))throw new IllegalArgumentException();}catch(IllegalArgumentException e){throw issue(row,"clientRowId",422,"올바른 행 식별자가 필요합니다.");}
            if(!clients.add(row.clientRowId())||row.id()!=null&&!ids.add(row.id()))throw issue(row,"id",422,"같은 행이나 대상을 중복 저장할 수 없습니다.");
            if(row.operation()==Operation.CREATE&&(row.id()!=null||row.expectedVersion()!=null))throw issue(row,"id",422,"신규 행에 기존 식별자나 버전을 지정할 수 없습니다.");
            if(row.operation()!=Operation.CREATE&&(row.id()==null||row.expectedVersion()==null||row.expectedVersion()<0))throw issue(row,"expectedVersion",422,"기존 행의 식별자와 현재 버전이 필요합니다.");
        }return reason;
    }
    private static String text(BulkData.Row row,String field,String value,int max,String label){try{return requiredText(value,max,label);}catch(OrgException e){throw issue(row,field,e.status(),e.getMessage());}}
    private static int order(BulkData.Row row,int value){if(value<0||value>999_999)throw issue(row,"sortOrder",422,"순서는 0~999999 사이의 정수로 입력해 주세요.");return value;}
    private static void version(BulkData.Row row,long actual){try{checkVersion(row.expectedVersion(),actual);}catch(OrgException e){throw issue(row,"expectedVersion",e.status(),e.getMessage());}}
    private static BulkException issue(BulkData.Row row,String field,int status,String message){return new BulkException(status,message,row.clientRowId(),field);}
    private static void changed(int rows){if(rows!=1)throw OrgException.conflict("다른 변경이 반영되었습니다. 최신 내용을 확인해 주세요.");}
}
