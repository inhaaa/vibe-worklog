package kr.tna.org;

import java.util.UUID;
import kr.tna.common.auth.TnaPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

@Controller
public class LegalEntityController {
    private static final String PATH = "/admin/legal-entity";
    private final LegalEntityService entities;

    public LegalEntityController(LegalEntityService entities) {
        this.entities = entities;
    }

    @GetMapping(PATH)
    ModelAndView legalEntity(@AuthenticationPrincipal TnaPrincipal actor, @RequestParam(defaultValue = "false") boolean saved,
            @RequestParam(defaultValue = "1") int historyPage) {
        var state = entities.snapshot(actor, historyPage);
        var latest = state.latest();
        return page(latest == null ? new View(null, null, null, "", UUID.randomUUID(), null, null, saved, state.history())
                : new View(latest.name(), latest.businessNumber(), latest.representativeName(), "", UUID.randomUUID(),
                        latest.version(), latest, saved, state.history()));
    }

    @PostMapping(PATH)
    ModelAndView save(@AuthenticationPrincipal TnaPrincipal actor,
            @ModelAttribute("form") LegalEntityService.Form form, BindingResult binding) {
        if (binding.hasErrors()) throw new OrgException(400, "식별자·버전의 입력 형식을 확인해 주세요.");
        try {
            entities.save(actor, form);
        } catch (OrgException exception) {
            if (exception.status() != 409 && exception.status() != 422) throw exception;
            var state = entities.snapshot(actor, 1);
            var view = page(new View(form.name(), form.businessNumber(), form.representativeName(), form.reason(),
                    form.commandId(), form.expectedVersion(), state.latest(), false, state.history()))
                    .addObject("error", exception.getMessage());
            view.setStatus(HttpStatusCode.valueOf(exception.status()));
            return view;
        }
        RedirectView redirect = new RedirectView(PATH + "?saved=true", true);
        redirect.setStatusCode(HttpStatus.SEE_OTHER);
        return new ModelAndView(redirect);
    }

    private static ModelAndView page(View view) {
        return new ModelAndView("org/legal-entity").addObject("legalEntity", view);
    }

    /** Form values beside the latest stored entity; a conflict keeps the submitted input and version. */
    public record View(String name, String businessNumber, String representativeName, String reason, UUID commandId,
                       Long expectedVersion, LegalEntityMapper.Entity latest, boolean saved,
                       LegalEntityService.HistoryPage history) { }
}
