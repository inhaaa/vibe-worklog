package kr.tna.common.web;

import java.time.Clock;
import java.util.Map;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.common.auth.AuthStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public final class DemoController {
    private final LocalDemoLogin localDemo;
    private final AuthStore authStore;
    private final Clock clock;

    public DemoController(LocalDemoLogin localDemo, AuthStore authStore, Clock clock) {
        this.localDemo = localDemo;
        this.authStore = authStore;
        this.clock = clock;
    }

    @GetMapping("/")
    String index(RedirectAttributes redirectAttributes) {
        return localDemo.enabled() ? "redirect:/demo" : "redirect:/me/home";
    }

    @GetMapping("/login")
    String login(@RequestParam Map<String, String> parameters, Model model,
            RedirectAttributes redirectAttributes) {
        if (localDemo.enabled()) {
            String flags = parameters.containsKey("error") ? "?error" : "";
            if (parameters.containsKey("logout")) flags += flags.isEmpty() ? "?logout" : "&logout";
            return "redirect:/demo" + flags;
        }
        model.addAttribute("localDemo", false);
        return "login";
    }

    @GetMapping("/demo")
    String demo(Model model) {
        if (!localDemo.enabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        model.addAttribute("demoLogin", LocalDemoLogin.LOGIN);
        model.addAttribute("demoPassword", LocalDemoLogin.PASSWORD);
        model.addAttribute("demoApproverLogin", LocalDemoLogin.APPROVER_LOGIN);
        model.addAttribute("demoApproverPassword", LocalDemoLogin.APPROVER_PASSWORD);
        model.addAttribute("publicDemo", localDemo.publicDemo());
        model.addAttribute("demoAccounts", authStore.demoAccounts());
        model.addAttribute("serverTime", clock.millis());
        return "demo";
    }
}
