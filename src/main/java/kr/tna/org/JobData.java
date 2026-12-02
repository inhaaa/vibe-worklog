package kr.tna.org;

import java.util.List;
import java.util.UUID;

public final class JobData {
    private JobData() { }
    public record Job(UUID id,String code,String name,int sortOrder,boolean active,long version) { }
    public record JobRow(String clientRowId,UUID id,Long expectedVersion,BulkData.Operation operation,String code,String name,int sortOrder,boolean active) implements BulkData.Row { }
    public record View(String q,int page,boolean hasNext,List<Job> jobs,BulkData.Sheet sheet) { }
}
