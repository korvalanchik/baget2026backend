package com.example.baget.commercial;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class ProductTermsApprovalTest {
    @Test
    void priceProposalRequiresOnlyPriceValues() {
        var proposal = new ProductTermsApproval.Proposal(
                12, ProductTermsApproval.ProposalType.PRICE,
                new BigDecimal("100.00"), new BigDecimal("115.00"),
                null, null, "Перерахунок після обміру");

        assertEquals(ProductTermsApproval.ProposalType.PRICE, proposal.type());
        assertNull(proposal.proposedDueDate());
    }

    @Test
    void deadlineProposalRequiresOnlyDateValues() {
        var proposal = new ProductTermsApproval.Proposal(
                12, ProductTermsApproval.ProposalType.DEADLINE,
                null, null, LocalDate.of(2027, 1, 10),
                LocalDate.of(2027, 1, 15), "Зміна строку");

        assertEquals(LocalDate.of(2027, 1, 15), proposal.proposedDueDate());
        assertNull(proposal.proposedPrice());
    }

    @Test
    void combinedProposalCarriesBothTermsTogether() {
        var proposal = new ProductTermsApproval.Proposal(
                12, ProductTermsApproval.ProposalType.PRICE_AND_DEADLINE,
                new BigDecimal("100.00"), new BigDecimal("115.00"),
                LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 15), "");

        assertNotNull(proposal.proposedPrice());
        assertNotNull(proposal.proposedDueDate());
    }

    @Test
    void rejectsPartialCombinedProposal() {
        assertThrows(IllegalArgumentException.class, () -> new ProductTermsApproval.Proposal(
                12, ProductTermsApproval.ProposalType.PRICE_AND_DEADLINE,
                new BigDecimal("100.00"), new BigDecimal("115.00"),
                LocalDate.of(2027, 1, 10), null, ""));
    }

    @Test
    void rejectsUnchangedTerms() {
        assertThrows(IllegalArgumentException.class, () -> new ProductTermsApproval.Proposal(
                12, ProductTermsApproval.ProposalType.DEADLINE,
                null, null, LocalDate.of(2027, 1, 10),
                LocalDate.of(2027, 1, 10), ""));
    }

    @Test
    void decisionVocabularyKeepsClarificationSeparateFromDecline() {
        assertNotEquals(ProductTermsApproval.Decision.RETURN_FOR_CLARIFICATION,
                ProductTermsApproval.Decision.CLIENT_DECLINED);
        assertEquals(ProductTermsApproval.Status.RETURNED_FOR_CLARIFICATION.name(),
                ProductTermsApproval.Decision.RETURN_FOR_CLARIFICATION.name().replace("RETURN_FOR", "RETURNED_FOR"));
    }
}
