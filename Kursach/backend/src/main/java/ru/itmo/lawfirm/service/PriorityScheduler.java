package ru.itmo.lawfirm.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@org.springframework.context.annotation.Profile("legacy")
public class PriorityScheduler {
    private final WorkflowService workflow;

    public PriorityScheduler(WorkflowService workflow) {
        this.workflow = workflow;
    }

    @Scheduled(initialDelayString = "${lawfirm.expire-delay-ms}", fixedDelayString = "${lawfirm.expire-delay-ms}")
    public void expire() {
        workflow.expirePriorities();
    }
}
