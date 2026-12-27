package ru.itmo.lawfirm.api;

import java.security.Principal;
import java.util.List;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import ru.itmo.lawfirm.api.Requests.*;
import ru.itmo.lawfirm.model.*;
import ru.itmo.lawfirm.service.*;

@RestController
@RequestMapping("/api/admin")
@org.springframework.context.annotation.Profile("legacy")
public class AdminController {
    private final RuleService rules;
    private final WorkflowService workflow;
    private final AccountService accounts;
    private final SettingsService settings;
    private final LicenseService license;

    public AdminController(RuleService rules, WorkflowService workflow, AccountService accounts, SettingsService settings, LicenseService license) {
        this.rules = rules;
        this.workflow = workflow;
        this.accounts = accounts;
        this.settings = settings;
        this.license = license;
    }

    @GetMapping("/rules")
    public List<BusinessRule> rules() {
        return rules.list();
    }

    @PostMapping("/rules")
    public BusinessRule createRule(@Valid @RequestBody RuleInput in, Principal p) {
        return rules.create(in, accounts.actor(p.getName()));
    }

    @PostMapping("/rules/{id}/deactivate")
    public BusinessRule deactivate(@PathVariable int id, Principal p) {
        return rules.deactivate(id, accounts.actor(p.getName()));
    }

    @PostMapping("/expire-priorities")
    public List<Integer> expire() {
        return workflow.expirePriorities();
    }

    @GetMapping("/users")
    public List<AccountService.AccountView> users() {
        return accounts.list();
    }

    @PostMapping("/users")
    public AccountService.AccountView createUser(@Valid @RequestBody UserInput in) {
        return accounts.create(in);
    }

    public record ActiveInput(@jakarta.validation.constraints.NotNull Boolean active) {
    }

    public record AccountRoleInput(@jakarta.validation.constraints.NotBlank String role) {
    }

    @PutMapping("/users/{id}/active")
    public AccountService.AccountView active(@PathVariable int id, @Valid @RequestBody ActiveInput in, Principal p) {
        return accounts.setActive(id, in.active(), accounts.actor(p.getName()));
    }

    @PostMapping("/users/{id}/roles")
    public AccountService.AccountView assign(@PathVariable int id, @Valid @RequestBody AccountRoleInput in) {
        return accounts.assignRole(id, in.role());
    }

    @GetMapping("/llm-settings")
    public List<LlmSetting> llmSettings() {
        return settings.llmSettings();
    }

    @PostMapping("/llm-settings")
    public LlmSetting saveLlm(@Valid @RequestBody LlmInput in, Principal p) {
        return settings.save(in, accounts.actor(p.getName()));
    }

    public record ActivationInput(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 32) String activationKey) {
    }

    @GetMapping("/licenses/status")
    public LicenseService.Status licenseStatus() {
        return license.status();
    }

    @PostMapping("/licenses")
    public LicenseActivation activate(@Valid @RequestBody ActivationInput in) {
        return license.activate(in.activationKey());
    }

    @PostMapping("/licenses/{id}/sync")
    public LicenseActivation sync(@PathVariable long id) {
        return license.sync(id);
    }

    @GetMapping("/licenses")
    public List<LicenseActivation> licenses() {
        return settings.licenseActivations();
    }
}
