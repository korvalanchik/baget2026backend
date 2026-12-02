package com.example.baget.prro;

import com.example.baget.prro.service.PrroRefundCheckService;
import com.example.baget.prro.service.PrroTestCheckSubmissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/prro/refunds")
@ConditionalOnProperty(prefix = "baget.prro", name = "enabled", havingValue = "true")
public class PrroRefundCheckController {
    private final PrroRefundCheckService refunds;
    private final PrroTestCheckSubmissionService submission;
    public PrroRefundCheckController(PrroRefundCheckService refunds,PrroTestCheckSubmissionService submission) {
        this.refunds=refunds; this.submission=submission;
    }
    @GetMapping("/recent")
    public List<PrroRefundCheckService.RecentRefund> recent(@RequestParam @Positive long branchNo,Authentication authentication) {
        return refunds.recent(branchNo,authentication);
    }
    @GetMapping("/{refundTransactionId}/status")
    public PrroRefundCheckService.OperationStatus status(@PathVariable @Positive long refundTransactionId,
            @RequestParam @Positive long branchNo,Authentication authentication) {
        return refunds.status(refundTransactionId,branchNo,authentication);
    }
    @PostMapping("/{refundTransactionId}/prepare-check")
    public PrroRefundCheckService.PreparationResult prepare(@PathVariable @Positive long refundTransactionId,
            @Valid @RequestBody PrroRefundCheckService.PrepareRequest request,Authentication authentication) {
        return refunds.prepare(refundTransactionId,request,authentication);
    }
    @PostMapping("/{refundTransactionId}/submit-check")
    public PrroTestCheckSubmissionService.SubmissionResult submit(@PathVariable @Positive long refundTransactionId,
            @Valid @RequestBody PrroTestCheckSubmissionService.SubmitRequest request,Authentication authentication) {
        return submission.submitRefund(refundTransactionId,request,authentication);
    }
}
