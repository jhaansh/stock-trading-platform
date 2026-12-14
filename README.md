# Stock Trading Platform

A stock trading backend built as Spring Boot microservices. Users register, log in, buy and sell stocks with a wallet, and track their portfolio and profit or loss.

Stock prices are **simulated**. This is a learning project and does not trade on a real market.

## Architecture

```mermaid
flowchart LR
    C[Client] --> G[API Gateway :8080]
    G --> U[User :8081]
    G --> M[Market Data :8082]
    G --> O[Order :8083]
    G --> P[Portfolio :8084]
    O -->|price| M
    O -->|wallet| U
    P -->|price| M
    M --> R[(Redis)]
    U -->|user.registered| K{{Kafka}}
    O -->|order.executed / order.failed| K
    M -->|stock.price.updated| K
    K -->|order.executed| P
    K -->|all events except prices| N[Notification :8085]
```

| Service | Port | Responsibility | Database |
|---|---|---|---|
| `api-gateway` | 8080 | Routing and JWT validation | none |
| `user-service` | 8081 | Registration, login, tokens, wallet | `user_db` |
| `market-data-service` | 8082 | Simulated prices, Redis cache, WebSocket | `market_db` |
| `order-service` | 8083 | Buy and sell orders | `order_db` |
| `portfolio-service` | 8084 | Holdings and profit/loss | `portfolio_db` |
| `notification-service` | 8085 | Notifications, written to the console log | none |

## Tech stack

Java 17, Spring Boot 4.1.3, Spring Cloud 2025.1 (Gateway, OpenFeign), Spring Data JPA, MySQL 8, Apache Kafka, Redis, WebSocket (STOMP), JWT (jjwt), Maven and Docker Compose.

## Features

- JWT authentication checked at the gateway. Refresh tokens are rejected as access tokens.
- Buying deducts from the wallet and selling adds to it.
- Selling more shares than you own is rejected.
- Portfolio updates through Kafka events.
- Wallet endpoints require an internal service key.
- Clear errors for a duplicate email, a wrong password and an insufficient balance.

## Getting started

### Prerequisites

- JDK 17 or newer
- Maven, or an IDE with Maven support such as IntelliJ IDEA
- MySQL 8 running on `localhost:3306`
- Docker Desktop

### 1. Start Redis and Kafka

```bash
docker compose up -d redis kafka
```

### 2. Set the database user

Change `username` in the `application.yaml` of the user, market-data, order and portfolio services to your own MySQL user. The databases are created on first start.

### 3. Set environment variables

No secrets are stored in the repository. Set these in each service's run configuration.

| Variable | Needed by |
|---|---|
| `DB_PASSWORD` | user, market-data, order, portfolio |
| `JWT_SECRET` | user, api-gateway (same value) |
| `INTERNAL_API_KEY` | user, order (same value) |

Generate your own values:

```bash
openssl rand -base64 48   # JWT_SECRET
openssl rand -hex 24      # INTERNAL_API_KEY
```

### 4. Start the services

Start them in this order: user, market-data, order, portfolio, notification, api-gateway.

### 5. Add stocks

After `market-data-service` has started once, run this in MySQL, then **restart that service**:

```sql
INSERT INTO market_db.stocks (symbol, company_name, initial_price, exchange, currency, active) VALUES
('TSLA', 'Tesla', 189.52, 'NASDAQ', 'USD', 1),
('AAPL', 'Apple', 228.40, 'NASDAQ', 'USD', 1),
('INFY', 'Infosys', 1850.00, 'NSE', 'INR', 1);
```

The wallet has a single balance with no currency conversion.

## API

Base URL: `http://localhost:8080`. All endpoints except register and login need the header `Authorization: Bearer <accessToken>`.

| Method | Path | Description |
|---|---|---|
| POST | `/api/v1/users/register` | Create an account (10,000 starting balance by default) |
| POST | `/api/v1/users/login` | Get access and refresh tokens |
| GET | `/api/v1/users/me` | Profile and wallet balance |
| GET | `/api/v1/market/stocks` | All current prices |
| GET | `/api/v1/market/stocks/{symbol}` | Price of one stock |
| POST | `/api/v1/orders` | Place a buy or sell order |
| GET | `/api/v1/orders/my-orders` | Your order history |
| GET | `/api/v1/portfolio/me` | Holdings and profit/loss |

### Examples

Register:

```json
{ "email": "demo@test.com", "password": "test1234", "firstName": "Demo", "lastName": "User" }
```

Log in:

```json
{ "email": "demo@test.com", "password": "test1234" }
```

Place an order (`type` is `BUY` or `SELL`):

```json
{ "symbol": "TSLA", "type": "BUY", "quantity": 2 }
```

A rejected order comes back with `"status": "FAILED"` and a `failureReason`.

### Live prices

WebSocket endpoint: `/ws` (SockJS and STOMP). Subscribe to `/topic/prices/{symbol}`.

## Known limitations

- Not production-ready. There are no automated tests and no frontend.
- Simultaneous wallet updates are not protected against each other.
- The oversell check works with only one running copy of `order-service`.
- If a service fails partway through an order, money and order status can get out of step (no outbox or saga).
- A logged-in user can read another user's order if they know its ID.
- Duplicate Kafka messages would be counted twice in the portfolio.
- Live WebSocket streaming has not been tested with a client.

## Local development note

The `MYSQL_ROOT_PASSWORD` in `docker-compose.yml` is a local development default. Do not use it anywhere public.
