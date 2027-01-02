package com.example.baget.commercial;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Domain vocabulary and immutable proposal snapshot for customer approval of product terms.
 *
 * Persistence and workflow orchestration are intentionally implemented in later PRs.
 */
public final class ProductTermsApproval {
    private ProductTermsApproval() {}

    public enum ProposalType {
        PRICE,
        DEADLINE,
        PRICE_AND_DEADLINE
    }

    public enum Status {
        WAITING,
        RETURNED_FOR_CLARIFICATION,
        APPROVED,
        CLIENT_DECLINED,
        AUTO_RESOLVED
    }

    public enum Decision {
        APPROVE,
        RETURN_FOR_CLARIFICATION,
        CLIENT_DECLINED
    }

    public record Proposal(
            long productId,
            ProposalType type,
            BigDecimal originalPrice,
            BigDecimal proposedPrice,
            LocalDate originalDueDate,
            LocalDate proposedDueDate,
            String note) {
        public Proposal {
            if (productId <= 0) {
                throw new IllegalArgumentException("productId must be positive");
            }
            if (type == null) {
                throw new IllegalArgumentException("proposal type is required");
            }
            boolean hasPrice = type == ProposalType.PRICE || type == ProposalType.PRICE_AND_DEADLINE;
            boolean hasDeadline = type == ProposalType.DEADLINE || type == ProposalType.PRICE_AND_DEADLINE;
            boolean hasBothPrices = originalPrice != null && proposedPrice != null;
            boolean hasAnyPrice = originalPrice != null || proposedPrice != null;
            if (hasPrice != hasBothPrices || (!hasPrice && hasAnyPrice)) {
                throw new IllegalArgumentException("Price values must match proposal type");
            }
            boolean hasBothDates = originalDueDate != null && proposedDueDate != null;
            boolean hasAnyDate = originalDueDate != null || proposedDueDate != null;
            if (hasDeadline != hasBothDates || (!hasDeadline && hasAnyDate)) {
                throw new IllegalArgumentException("Due-date values must match proposal type");
            }
            if (originalPrice != null && (originalPrice.signum() < 0 || proposedPrice.signum() < 0)) {
                throw new IllegalArgumentException("Prices must not be negative");
            }
            if (hasPrice && originalPrice.compareTo(proposedPrice) == 0) {
                throw new IllegalArgumentException("Proposed price must differ from original price");
            }
            if (hasDeadline && originalDueDate.equals(proposedDueDate)) {
                throw new IllegalArgumentException("Proposed due date must differ from original due date");
            }
            note = note == null ? "" : note.trim();
        }
    }

    public record DecisionRequest(long expectedRevision, Decision decision, String note) {
        public DecisionRequest {
            if (expectedRevision <= 0) {
                throw new IllegalArgumentException("expectedRevision must be positive");
            }
            if (decision == null) {
                throw new IllegalArgumentException("decision is required");
            }
            note = note == null ? "" : note.trim();
        }
    }

    public record Snapshot(
            long id,
            long productId,
            ProposalType type,
            BigDecimal originalPrice,
            BigDecimal proposedPrice,
            LocalDate originalDueDate,
            LocalDate proposedDueDate,
            Status status,
            long revision,
            String note,
            String createdBy) {}
}
