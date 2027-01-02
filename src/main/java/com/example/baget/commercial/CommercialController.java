package com.example.baget.commercial;

import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/commercial")
public class CommercialController {
    private final CommercialService service;
    private final ProductTermsApprovalService terms;

    public CommercialController(CommercialService service, ProductTermsApprovalService terms) {
        this.service = service;
        this.terms = terms;
    }

    @GetMapping("/branches")
    public Object branches(Authentication auth) {
        return service.branches(auth);
    }

    @PutMapping("/branches/{branch}")
    public Object configure(@PathVariable long branch, @Valid @RequestBody CommercialService.Settings request,
                            Authentication auth) {
        return service.configure(branch, request, auth);
    }

    @GetMapping("/pending")
    public Object pending(Authentication auth) {
        return service.pending(auth);
    }

    @GetMapping("/terms/pending")
    public Object pendingTerms(Authentication auth) {
        return terms.pending(auth);
    }

    @GetMapping("/products/{product}")
    public Object read(@PathVariable long product, Authentication auth) {
        return service.read(product, auth);
    }

    @PostMapping("/products/{product}/decision")
    public Object decide(@PathVariable long product, @Valid @RequestBody CommercialService.Decision request,
                         Authentication auth) {
        return service.decide(product, request, auth);
    }

    @GetMapping("/products/{product}/terms")
    public Object readTerms(@PathVariable long product, Authentication auth) {
        return terms.read(product, auth);
    }

    @PostMapping("/products/{product}/terms")
    public Object proposeTerms(@PathVariable long product,
                               @Valid @RequestBody ProductTermsApprovalService.ProposalRequest request,
                               Authentication auth) {
        return terms.propose(product, request, auth);
    }

    @PostMapping("/products/{product}/terms/decision")
    public Object decideTerms(@PathVariable long product,
                              @Valid @RequestBody ProductTermsApprovalService.DecisionRequest request,
                              Authentication auth) {
        return terms.decide(product, request, auth);
    }
}
