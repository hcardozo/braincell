package com.shop.web;

import com.shop.service.OrderService;
import com.shop.web.dto.OrderRequest;
import com.shop.web.dto.OrderResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(OrderController.BASE)
@RequiredArgsConstructor
@CrossOrigin
public class OrderController {

    static final String BASE = "/api/orders";

    private final OrderService orderService;

    @GetMapping("/{id}")
    public OrderResponse get(@PathVariable Long id) {
        return orderService.findOrder(id);
    }

    @PostMapping
    @PreAuthorize("hasRole('USER')")
    public OrderResponse create(@RequestBody OrderRequest request) {
        return orderService.create(request);
    }

    @RequestMapping(value = {"/search", "/find"}, method = RequestMethod.GET)
    public List<Map<String, Object>> search(@RequestParam("status") String status) {
        return orderService.report(status);
    }
}
