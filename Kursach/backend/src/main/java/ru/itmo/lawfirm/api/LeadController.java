package ru.itmo.lawfirm.api;

import java.security.Principal;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import ru.itmo.lawfirm.api.Requests.FinanceInput;
import ru.itmo.lawfirm.service.*;

@RestController
@RequestMapping("/api/leads")
@org.springframework.context.annotation.Profile("legacy")
public class LeadController {
    private final WorkflowService workflow;
    private final AccountService accounts;

    public LeadController(WorkflowService workflow, AccountService accounts) {
        this.workflow = workflow;
        this.accounts = accounts;
    }

    @PutMapping("/{id}/finance")
    public WorkflowService.CaseView finance(@PathVariable int id, @Valid @RequestBody FinanceInput in, Principal p) {
        return workflow.updateFinance(id, in, accounts.actor(p.getName()));
    }

    @PostMapping("/{id}/select")
    public WorkflowService.CaseView select(@PathVariable int id, Principal p) {
        return workflow.selectLead(id, accounts.actor(p.getName()));
    }

    @PostMapping("/{id}/sign")
    public WorkflowService.SigningResult sign(@PathVariable int id, Principal p) {
        return workflow.sign(id, accounts.actor(p.getName()));
    }
}
