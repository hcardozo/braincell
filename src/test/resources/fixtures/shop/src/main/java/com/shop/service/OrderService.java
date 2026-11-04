package com.shop.service;

import com.shop.web.dto.OrderRequest;
import com.shop.web.dto.OrderResponse;

import java.util.List;
import java.util.Map;

public interface OrderService {

    OrderResponse findOrder(Long id);

    OrderResponse create(OrderRequest request);

    List<Map<String, Object>> report(String status);
}
