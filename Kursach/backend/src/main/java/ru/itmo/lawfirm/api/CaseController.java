package ru.itmo.lawfirm.api;

import java.security.Principal;
import java.util.List;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import ru.itmo.lawfirm.api.Requests.*;
import ru.itmo.lawfirm.model.Case;
import ru.itmo.lawfirm.service.*;

@RestController
@RequestMapping("/api/cases")
@org.springframework.context.annotation.Profile("legacy")
public class CaseController {
    private final WorkflowService workflow;
    private final AccountService accounts;

    public CaseController(WorkflowService workflow, AccountService accounts) {
        this.workflow = workflow;
        this.accounts = accounts;
    }

    @GetMapping
    public List<Case> list() {
        return workflow.list();
    }

    @GetMapping("/{id}")
    public WorkflowService.CaseView get(@PathVariable int id) {
        return workflow.get(id);
    }

    @GetMapping("/duplicates")
    public List<Case> duplicates(@RequestParam int clientId, @RequestParam int opponentId) {
        return workflow.possibleCases(clientId, opponentId);
    }

    @PostMapping
    public WorkflowService.CaseView create(@Valid @RequestBody CaseInput in, Principal p) {
        return workflow.create(in, actor(p));
    }

    @PutMapping("/{id}/parties")
    public WorkflowService.CaseView parties(@PathVariable int id, @Valid @RequestBody CaseInput in, Principal p) {
        return workflow.changeParties(id, in, actor(p));
    }

    @PostMapping("/{id}/conflict-check")
    public WorkflowService.CaseView check(@PathVariable int id, Principal p) {
        return workflow.recheck(id, actor(p));
    }

    @PostMapping("/{id}/conflict-review")
    public WorkflowService.CaseView review(@PathVariable int id, @Valid @RequestBody ReviewInput in, Principal p) {
        return workflow.manualReview(id, in, actor(p));
    }

    @PostMapping("/{id}/leads")
    public WorkflowService.CaseView addLead(@PathVariable int id, @Valid @RequestBody LeadInput in, Principal p) {
        return workflow.addLead(id, in, actor(p));
    }

    @GetMapping("/{id}/offers")
    public WorkflowService.Comparison offers(@PathVariable int id) {
        return workflow.compare(id);
    }

    @PostMapping("/{id}/close")
    public WorkflowService.CaseView close(@PathVariable int id, Principal p) {
        return workflow.close(id, actor(p));
    }

    @PostMapping("/{id}/cancel")
    public WorkflowService.CaseView cancel(@PathVariable int id, Principal p) {
        return workflow.cancel(id, actor(p));
    }

    private int actor(Principal p) {
        return accounts.actor(p.getName());
    }
}
