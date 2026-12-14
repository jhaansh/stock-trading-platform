package com.trading.orderservice.service;

import com.trading.orderservice.client.MarketDataClient;
import com.trading.orderservice.client.UserServiceClient;
import com.trading.orderservice.dto.OrderRequest;
import com.trading.orderservice.entity.Order;
import com.trading.orderservice.entity.OrderStatus;
import com.trading.orderservice.entity.OrderType;
import com.trading.orderservice.repository.OrderRepository;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@Slf4j
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final MarketDataClient marketDataClient;
    private final UserServiceClient userServiceClient;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    // One lock per user, so two sells can't both pass the check
    private final Map<String, Object> userLocks = new ConcurrentHashMap<>();

    private static final String ORDER_EXECUTED_TOPIC = "order.executed";
    private static final String ORDER_FAILED_TOPIC = "order.failed";

    private static final Pattern MESSAGE_PATTERN =
            Pattern.compile("\"message\"\\s*:\\s*\"([^\"]*)\"");

    public Order placeOrder(OrderRequest request) {
        String userId = request.getUserId();
        String symbol = request.getSymbol().toUpperCase();

        log.info("Placing {} order: {} x {} for user: {}",
                request.getType(), request.getQuantity(), symbol, userId);

        Map<String, Object> priceData = marketDataClient.getStockPrice(symbol);
        BigDecimal currentPrice = new BigDecimal(priceData.get("price").toString());
        BigDecimal totalAmount = currentPrice.multiply(
                BigDecimal.valueOf(request.getQuantity()));

        Order order = new Order();
        order.setUserId(userId);
        order.setSymbol(symbol);
        order.setType(request.getType());
        order.setQuantity(request.getQuantity());
        order.setPrice(currentPrice);
        order.setTotalAmount(totalAmount);
        order.setStatus(OrderStatus.PENDING);

        Order savedOrder;
        synchronized (userLocks.computeIfAbsent(userId, id -> new Object())) {
            if (request.getType() == OrderType.SELL
                    && orderRepository.availableShares(userId, symbol) < request.getQuantity()) {
                order.setStatus(OrderStatus.FAILED);
                order.setFailureReason("Not enough shares to sell");
            }
            // Saving a PENDING sell reserves those shares
            savedOrder = orderRepository.save(order);
        }

        if (savedOrder.getStatus() == OrderStatus.FAILED) {
            publishOrderEvent(ORDER_FAILED_TOPIC, savedOrder, savedOrder.getFailureReason());
            return savedOrder;
        }

        try {
            if (request.getType() == OrderType.BUY) {
                userServiceClient.deductFunds(userId, totalAmount);
            } else {
                userServiceClient.creditFunds(userId, totalAmount);
            }

            savedOrder.setStatus(OrderStatus.EXECUTED);
            savedOrder.setExecutedAt(LocalDateTime.now());

        } catch (FeignException e) {
            String reason = extractReason(e);
            savedOrder.setStatus(OrderStatus.FAILED);
            savedOrder.setFailureReason(reason);
            log.error("Order FAILED: {} reason: {}", savedOrder.getId(), reason);

        } catch (Exception e) {
            String reason = String.valueOf(e.getMessage());
            savedOrder.setStatus(OrderStatus.FAILED);
            savedOrder.setFailureReason(
                    reason.length() > 255 ? reason.substring(0, 255) : reason);
            log.error("Order FAILED: {} reason: {}", savedOrder.getId(), reason);
        }

        savedOrder = orderRepository.save(savedOrder);

        String topic = savedOrder.getStatus() == OrderStatus.EXECUTED
                ? ORDER_EXECUTED_TOPIC : ORDER_FAILED_TOPIC;
        publishOrderEvent(topic, savedOrder, savedOrder.getFailureReason());

        return savedOrder;
    }

    public Order getOrder(String orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new RuntimeException("Order not found: " + orderId));
    }

    public List<Order> getMyOrders(String userId) {
        return orderRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    private void publishOrderEvent(String topic, Order order, String reason) {
        Map<String, Object> orderEvent = new HashMap<>();
        orderEvent.put("orderId", order.getId());
        orderEvent.put("userId", order.getUserId());
        orderEvent.put("symbol", order.getSymbol());
        orderEvent.put("type", order.getType().name());
        orderEvent.put("quantity", order.getQuantity());
        orderEvent.put("price", order.getPrice());
        orderEvent.put("totalAmount", order.getTotalAmount());
        orderEvent.put("status", order.getStatus().name());
        if (reason != null) orderEvent.put("reason", reason);

        kafkaTemplate.send(topic, order.getId(), orderEvent);
        log.info("Event published: {} for order: {}", topic, order.getId());
    }

    private String extractReason(FeignException e) {
        if (e.status() == 400 || e.status() == 409) {
            Matcher m = MESSAGE_PATTERN.matcher(e.contentUTF8());
            if (m.find()) {
                return m.group(1);
            }
        }
        if (e.status() == -1) {
            return "Wallet service is unavailable";
        }
        return "Wallet service error (" + e.status() + ")";
    }
}