package com.example.baget.orderproduct;
import org.junit.jupiter.api.Test;
import static com.example.baget.orderproduct.WorkshopRules.State.*;
import static org.junit.jupiter.api.Assertions.*;
class WorkshopRulesTest {
    @Test void receiveBeforeWork() {
        assertTrue(WorkshopRules.transition(WAITING,ACCEPTED));
        assertFalse(WorkshopRules.transition(WAITING,IN_PROGRESS));
        assertFalse(WorkshopRules.editable(WAITING));
        assertTrue(WorkshopRules.editable(ACCEPTED));
        assertTrue(WorkshopRules.transition(WAITING,STOPPED));
    }
    @Test void pausePreservesWorkAndNeedsReason() {
        assertTrue(WorkshopRules.transition(IN_PROGRESS,PAUSED));
        assertTrue(WorkshopRules.transition(PAUSED,IN_PROGRESS));
        assertTrue(WorkshopRules.needsReason(IN_PROGRESS,PAUSED));
        assertTrue(WorkshopRules.needsReason(PAUSED,IN_PROGRESS));
        assertFalse(WorkshopRules.editable(PAUSED));
        assertTrue(WorkshopRules.transition(ACCEPTED,STOPPED));
        assertTrue(WorkshopRules.transition(IN_PROGRESS,STOPPED));
        assertTrue(WorkshopRules.transition(PAUSED,STOPPED));
        assertTrue(WorkshopRules.needsReason(IN_PROGRESS,STOPPED));
    }
    @Test void completionMustUsePostingEndpoint() {
        for(var state:WorkshopRules.State.values()) assertFalse(WorkshopRules.transition(state,COMPLETED));
    }
    @Test void confirmedProductCannotReopenOrBecomeManagerEditable() {
        for(var state:WorkshopRules.State.values()) assertFalse(WorkshopRules.transition(COMPLETED,state));
        for(var state:WorkshopRules.State.values()) assertFalse(WorkshopRules.transition(STOPPED,state));
        assertFalse(WorkshopRules.transition(IN_PROGRESS,WAITING));
        assertFalse(WorkshopRules.editable(COMPLETED));
    }
}
