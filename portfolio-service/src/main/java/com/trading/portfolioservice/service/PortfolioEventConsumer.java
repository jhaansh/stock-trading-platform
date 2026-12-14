package com.trading.portfolioservice.service;

import com.trading.portfolioservice.entity.Holding;
import com.trading.portfolioservice.repository.HoldingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class PortfolioEventConsumer {

    private final HoldingRepository holdingRepository;

    @KafkaListener(topics = "order.executed")
    public void consumeOrderExecuted(@Payload Map<String, Object> payload) {

        String userId = (String) payload.get("userId");
        String symbol = (String) payload.get("symbol");
        String type = (String) payload.get("type");
        int quantity = Integer.parseInt(payload.get("quantity").toString());
        BigDecimal price = new BigDecimal(payload.get("price").toString());

        log.info("Updating portfolio - user: {} {} {} x {} at {}",
                userId, type, symbol, quantity, price);

        if ("BUY".equals(type)) {
            addHolding(userId, symbol, quantity, price);
        } else if ("SELL".equals(type)) {
            removeHolding(userId, symbol, quantity);
        }
    }

    /** Adds to a holding after a BUY and recalculates the average price. */
    private void addHolding(String userId, String symbol, int quantity, BigDecimal price) {

        Holding holding = holdingRepository
                .findByUserIdAndSymbol(userId, symbol)
                .orElse(null);

        BigDecimal cost = price.multiply(BigDecimal.valueOf(quantity));

        if (holding == null) {
            holding = new Holding();
            holding.setUserId(userId);
            holding.setSymbol(symbol);
            holding.setCompanyName(symbol);
            holding.setQuantity(quantity);
            holding.setAverageBuyPrice(price);
            holding.setTotalInvested(cost);
        } else {
            int newQuantity = holding.getQuantity() + quantity;
            BigDecimal newInvested = holding.getTotalInvested().add(cost);

            holding.setQuantity(newQuantity);
            holding.setTotalInvested(newInvested);
            holding.setAverageBuyPrice(newInvested.divide(
                    BigDecimal.valueOf(newQuantity), 2, RoundingMode.HALF_UP));
        }

        holdingRepository.save(holding);
        log.info("Holding updated: {} now has {} shares of {}",
                userId, holding.getQuantity(), symbol);
    }

    /** Reduces a holding after a SELL. */
    private void removeHolding(String userId, String symbol, int quantity) {

        Holding holding = holdingRepository
                .findByUserIdAndSymbol(userId, symbol)
                .orElseThrow(() -> new RuntimeException("Holding not found: " + symbol));

        if (holding.getQuantity() < quantity) {
            throw new RuntimeException("Insufficient shares to SELL");
        }

        int newQuantity = holding.getQuantity() - quantity;

        if (newQuantity == 0) {
            holdingRepository.delete(holding);
            log.info("Holding removed: {} sold all {} shares", userId, symbol);
        } else {
            holding.setQuantity(newQuantity);
            holding.setTotalInvested(holding.getAverageBuyPrice()
                    .multiply(BigDecimal.valueOf(newQuantity)));
            holdingRepository.save(holding);
            log.info("Holding reduced: {} now has {} shares of {}",
                    userId, newQuantity, symbol);
        }
    }
}