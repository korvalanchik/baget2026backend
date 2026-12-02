package com.example.baget.orderproduct;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/workshop-stop-requests")
public class WorkshopStopRequestController {
    private final WorkshopService workshop;

    public WorkshopStopRequestController(WorkshopService workshop) {
        this.workshop = workshop;
    }

    @GetMapping("/orders/{orderNo}")
    public List<WorkshopService.StopRequestView> forOrder(@org.springframework.web.bind.annotation.PathVariable long orderNo,
            Authentication authentication) {
        return workshop.stopRequestsForOrder(orderNo,authentication);
    }

    @GetMapping("/pending")
    public List<Map<String,Object>> pending(Authentication authentication) {
        return workshop.pendingStopRequests(authentication);
    }
}
