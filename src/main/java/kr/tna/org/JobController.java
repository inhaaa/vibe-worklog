package kr.tna.org;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.org.JobData.JobRow;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Controller
public final class JobController {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> PARAMETERS=Set.of("commandId","reason","rows","q","page","_csrf");
    private static final Set<String> FIELDS=Set.of("clientRowId","id","expectedVersion","operation","code","name","sortOrder","active");
    private final JobService service;
    public JobController(JobService service){this.service=service;}

    @GetMapping("/admin/jobs")
    ModelAndView jobs(@AuthenticationPrincipal TnaPrincipal actor,@RequestParam(defaultValue="")String q,@RequestParam(defaultValue="0")int page){return jobsPage(actor,q,page,null,List.of());}
    @PostMapping("/admin/jobs/bulk")
    ModelAndView save(@AuthenticationPrincipal TnaPrincipal actor,HttpServletRequest request){
        parameters(request);UUID command=command(request);String reason=parameter(request,"reason",""),q=parameter(request,"q","");int page=page(request);
        var rows=new ArrayList<JobRow>();for(var n:rows(request))rows.add(new JobRow(client(n),uuid(n),version(n),operation(n),text(n,"code"),text(n,"name"),integer(n,"sortOrder"),bool(n,"active")));
        var form=new BulkData.Form<>(command,reason,List.copyOf(rows));jobsPage(actor,q,page,null,List.of());
        try{service.save(actor,form);return redirect(UriComponentsBuilder.fromPath("/admin/jobs").queryParam("q",q).queryParam("page",page).queryParam("saved","").build().encode().toUriString());}
        catch(OrgException error){if(error.status()!=409&&error.status()!=422)throw error;return failure(jobsPage(actor,q,page,form,errors(error)),error);}
    }
    private ModelAndView jobsPage(TnaPrincipal actor,String q,int page,BulkData.Form<JobRow> form,List<BulkData.FieldError> errors){return new ModelAndView("org/jobs").addObject("jobs",service.view(actor,q,page,form,errors));}
    private static List<JsonNode> rows(HttpServletRequest request){
        String raw=request.getParameter("rows");if(raw==null||raw.length()>200000)throw malformed();
        try{var tree=JSON.readTree(raw);if(tree==null||!tree.isArray())throw malformed();var result=new ArrayList<JsonNode>();
            for(var node:tree){if(!node.isObject())throw malformed();for(String field:node.propertyNames())if(!FIELDS.contains(field))throw malformed();result.add(node);}return List.copyOf(result);
        }catch(JacksonException|IllegalArgumentException e){throw malformed();}
    }
    private static UUID command(HttpServletRequest r){try{return UUID.fromString(parameter(r,"commandId",""));}catch(IllegalArgumentException e){throw malformed();}}
    private static int page(HttpServletRequest r){try{return Integer.parseInt(parameter(r,"page","0"));}catch(IllegalArgumentException e){throw malformed();}}
    private static List<BulkData.FieldError> errors(OrgException error){return error instanceof BulkException bulk?bulk.errors():List.of(new BulkData.FieldError("","rows",error.getMessage()));}
    private static ModelAndView failure(ModelAndView view,OrgException error){view.addObject("error",error.getMessage());view.setStatus(HttpStatusCode.valueOf(error.status()));return view;}
    private static ModelAndView redirect(String uri){var view=new RedirectView(uri,true);view.setStatusCode(HttpStatus.SEE_OTHER);return new ModelAndView(view);}
    private static void parameters(HttpServletRequest r){r.getParameterMap().forEach((name,values)->{if(!PARAMETERS.contains(name)||values.length!=1)throw malformed();});}
    private static String client(JsonNode n){String value=text(n,"clientRowId");try{if(!UUID.fromString(value).toString().equals(value))throw malformed();return value;}catch(IllegalArgumentException e){throw malformed();}}
    private static UUID uuid(JsonNode n){String value=nullableText(n,"id");try{return value==null||value.isEmpty()?null:UUID.fromString(value);}catch(IllegalArgumentException e){throw malformed();}}
    private static String nullableText(JsonNode n,String field){var v=n.get(field);if(v==null||v.isNull())return null;if(!v.isString())throw malformed();return v.asString();}
    private static String text(JsonNode n,String field){String value=nullableText(n,field);return value==null?"":value;}
    private static Long version(JsonNode n){var v=n.get("expectedVersion");if(v==null||v.isNull())return null;if(!v.isIntegralNumber()||!v.canConvertToLong())throw malformed();return v.asLong();}
    private static int integer(JsonNode n,String field){var v=n.get(field);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw malformed();return v.asInt();}
    private static boolean bool(JsonNode n,String field){var v=n.get(field);if(v==null||!v.isBoolean())throw malformed();return v.asBoolean();}
    private static BulkData.Operation operation(JsonNode n){try{return BulkData.Operation.valueOf(text(n,"operation"));}catch(IllegalArgumentException e){throw malformed();}}
    private static String parameter(HttpServletRequest r,String name,String fallback){String value=r.getParameter(name);return value==null?fallback:value;}
    private static OrgException malformed(){return new OrgException(400,"행의 필드·식별자·버전 입력 형식을 확인해 주세요.");}
}
