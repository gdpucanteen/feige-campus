package com.feige.v2.web.rest.identity;

import com.feige.v2.identity.application.SchoolPolicyWorkflow;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class V2EffectiveActionsController {
    private final SchoolPolicyWorkflow workflow;
    public V2EffectiveActionsController(SchoolPolicyWorkflow workflow) { this.workflow = workflow; }

    @GetMapping("/api/v2/auth/me/effective-actions")
    public SchoolPolicyWorkflow.EffectiveActions effective(HttpServletRequest request) {
        return workflow.effective(V2Requests.tenant(request));
    }
}
