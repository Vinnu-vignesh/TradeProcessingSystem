# Trade Processing System

A trade processing system written in **Scala 2.13.18**, built with **Gradle**. It demonstrates an event-driven, multi-process architecture where a client application, an executor service, and a validation engine communicate through an **AMPS** message broker and persist state in **Microsoft SQL Server**.

---

## Tech Stack

| Component | Technology |
|---|---|
| Language | Scala 2.13.18 (JVM 21 toolchain) |
| Build | Gradle 8.14 (`scala` + `application` plugins) |
| Messaging | 60EAST AMPS (`amps-client 5.3.5`) over `tcp://localhost:9007/amps/json` |
| Serialization | Jackson (`jackson-databind` + `jackson-module-scala`) |
| Database | Microsoft SQL Server via JDBC (`mssql-jdbc 13.6.3`) |
| DB Access | ScalikeJDBC (query DSL, connection pooling) |

---

## Project Structure

```
TradeProcessingSystem/
├── app/
│   ├── build.gradle                        # Dependencies & Java 21 toolchain config
│   └── src/
│       ├── main/scala/
│       │   ├── Main.scala                  # Client app: auth, menu, trade publishing (entry point)
│       │   ├── Model/
│       │   │   ├── DataModel/
│       │   │   │   └── Trade.scala         # Case classes: Customer, Account, Trade
│       │   │   ├── TradeExecutor/
│       │   │   │   └── Executor.scala      # Service 2: consumes trade.orders, inserts valid trades
│       │   │   └── Validator/
│       │   │       └── TradeValidator.scala# Service 3: business-rule validation engine
│       │   ├── SimpleLogics/
│       │   │   └── TradeLib.scala          # DB layer: connection, auth, credit/debit, trade CRUD
│       │   ├── TradeGenerator/				
│       │   │   └── GenTrades.scala			# Random batch trade generator (incl. invalid trades)
│       │   ├──CsvTradeProcessor            # Extracts trades from csv file                   
│       └── test/scala/
│           └── AppSuite.scala              # Test suite
├── gradle/
│   ├── libs.versions.toml                  # Version catalog (Scala, JUnit, ScalaTest...)
│   └── wrapper/
├── settings.gradle
├── gradle.properties
├── gradlew / gradlew.bat
└── README.md
```

---

## Architecture Overview

The system runs as **three independent JVM processes** that talk to each other through AMPS topics:

```
┌──────────────┐  publish     ┌───────────────┐  publish      ┌──────────────────┐
│    Main      │ trade.orders │   Executor    │ trade.validator│  TradeValidator  │
│  (Client)    │─────────────▶│  (Service)    │───────────────▶│   (Validator)    │
│              │              │               │◀───────────────│                  │
│  - Login/    │              │  - Deserialize│ trade.validTrade│  - Field rules  │
│    Register  │              │    & forward  │    Resonse      │  - Duplicate    │
│  - Fund acct │              │  - Insert DB  │               │    tradeId check│
│  - Create    │◀─────────────│  - Publish    │               │                 │
│    trades    │ trade.       │    result     │               │                 │
│              │ processResult│               │               │                 │
└──────┬───────┘              └──────┬────────┘               └────────┬────────┘
       │                             │                                 │
       │        JDBC (ScalikeJDBC)   │                                 │
       ▼                             ▼                                 ▼
┌──────────────────────────────────────────────────────────────────────────────┐
│                       MS SQL Server: TradeProcessingSystem                   │
│            Customers  ·  Accounts  ·  Trades  ·  CurrentUser                 │
└──────────────────────────────────────────────────────────────────────────────┘
```

### AMPS Topics

| Topic | Publisher | Subscriber | Payload |
|---|---|---|---|
| `trade.orders` | Main | Executor | Trade JSON |
| `trade.validator` | Executor | TradeValidator | Trade JSON |
| `trade.validTradeResonse` | TradeValidator | Executor | `VALID` / `INVALID` |
| `trade.processResult` | Executor | Main | `SUCCESS` / `FAILED` / `DUPLICATE` / `REJECTED` |

---

## DATABASE CReation code (run in ssms to create tables if you want to really feel the project)


create database TradeProcessingSystem
use TradeProcessingSystem

create table Accounts (
	accountId varchar(15) primary key,
	customerId varchar(20) not null,
	balance decimal(20,4) default 0,
	isActive Bit default 0,
	createdAt DATETIME2 default getdate(),
       foreign key (customerId) references Customers(customerId));
       );

	
create table Customers (
	customerId varchar(20) primary key,
	name varchar(50) not null,
	email varchar(50) unique,
	createdAt datetime2 default getdate(),
	);
	
	
create table Trades (
	tradeId varchar(20) primary key,
	accountId varchar(15) not null,
	symbol varchar(10),
	tradeType varchar(10),
	quantity int,
	price decimal(20,4),
	charges decimal(18,3),
	currency varchar(10),
	status varchar(10),
	foreign key (accountId) references Accounts(accountId)
       );
       
create table CurrentUser (
       name varchar(50), email varchar(50)
       );

## Database Schema

| Table | Columns |
|---|---|
| **Customers** | `customerId`, `name`, `email`, `createdAt` |
| **Accounts** | `accountId`, `customerId`, `balance`, `isActive`, `createdAt` |
| **Trades** | `tradeId`, `accountId`, `symbol`, `tradeType`, `quantity`, `price`, `charges`, `currency`, `status` |
| **CurrentUser** | `name`, `email` (session tracker for the logged-in user) |

On registration, every customer automatically receives a default bank account with a balance of `0.00`.

---

## Workflow

### 1. Authentication Flow
1. `Main` starts → connects to SQL Server (`dbConnect()`) and logs on to AMPS as client `"OrderManager"`.
2. User chooses **Login** or **Register**:
   - **Register** → `registerCustomer()` inserts into `Customers`, then `createDefaultAccount()` opens an `Accounts` row with balance `0.00`.
   - **Login** → `login()` matches name + email against `Customers`; on success `storeCurrentUser()` writes the session row to `CurrentUser` (all later queries resolve the active user via this table).
3. Failed login redirects to registration automatically.

### 2. Fund Management
- **Credit** — `credit(amount)` updates `Accounts.balance`.
- **Withdraw** — `debit(amount)` checks the balance first and rejects with `Insufficient Funds!` if the amount exceeds it.

### 3. Trading Menu
- **Option 3 — Single Trade**: interactive trade entry through the full distributed pipeline.
- **Option 4 — Batch Process**: `GenTrades.generateTrades()` produces N randomized trades — *deliberately including invalid ones* (negative quantity/price) — and pushes them through the same pipeline to exercise validation.

---

## How a Trade Is Processed (Step by Step)

```
User → Main → [trade.orders] → Executor → [trade.validator] → Validator
                    ▲                          │
                    │                          ▼
             [trade.processResult] ◀──── DB INSERT / decision
```

**Step 1 — Trade capture (Main)**
`takeTradeData()` collects symbol, BUY/SELL, quantity, price, and currency. A **2% charge** is computed on `quantity × price`.

**Step 2 — Local funds pre-check (Main)**
If `quantity × price + charges > account balance`, the trade is rejected up-front with an `Insufficient Funds` message and never leaves the client.

**Step 3 — Publish to the broker (Main)**
The `Trade` case class is serialized to JSON with Jackson and published to topic **`trade.orders`**. Meanwhile, Main subscribes to **`trade.processResult`** and blocks waiting for the outcome.

**Step 4 — Executor picks up the order (Executor)**
`Executor` (running as a separate process, AMPS client `"validate"`) iterates over `trade.orders`, deserializes the JSON back into a `Trade` object.

**Step 5 — Request validation (Executor → Validator)**
Executor publishes the trade to topic **`trade.validator`** and subscribes to **`trade.validTradeResonse`**, waiting for the verdict.

**Step 6 — Business-rule validation (TradeValidator)**
`TradeValidator` (third process, AMPS client `"validateEngine"`) checks every rule:
- `tradeId` and `symbol` are non-empty
- `quantity > 0` and `price > 0`
- `tradeType` is exactly `BUY` or `SELL`
- `status == "NEW"`
- `checkTradeId()` confirms the `tradeId` does not already exist in the `Trades` table

It publishes **`VALID`** or **`INVALID`** back on `trade.validTradeResonse`.

**Step 7 — Executor acts on the verdict**
- **VALID** → `insertValidTrade()` writes the trade into the `Trades` table:
  - insert succeeds → publish **`SUCCESS`**
  - insert fails → publish **`FAILED`**
- **INVALID** → the trade is not inserted, and a reason code is published:
  - unknown `tradeId` → **`DUPLICATE`**
  - otherwise → **`REJECTED`**

**Step 8 — Client finalizes (Main)**
Main deserializes the result from `trade.processResult` and prints it. **Only on `SUCCESS`** does it debit the buyer's account for `quantity × price + charges` — money moves only when the trade is truly booked.

**Step 9 — Cleanup**
The subscription is closed in a `finally` block. On exit, the AMPS client closes and the DB connection pool is shut down.

### Batch mode
Same pipeline, but N trades are published in a loop with one shared subscription; the client consumes N responses and reports `Total Trades` vs `Valid Inserted Trades`.

---

## Getting Started

### Prerequisites
- **JDK 21**
- **MS SQL Server** running on `localhost:1433` with database `TradeProcessingSystem` and tables `Customers`, `Accounts`, `Trades`, `CurrentUser` (credentials configured in `SimpleLogics/TradeLib.scala`: user `trade`)
- **AMPS broker** running locally at `tcp://localhost:9007` with a JSON-encoded stream

### Run the three processes

```bash
# Terminal 1 — validation engine
gradlew run -PmainClass=Model.Validator.TradeValidator

# Terminal 2 — executor service
gradlew run -PmainClass=Model.TradeExecutor.Executor

# Terminal 3 — client app
gradlew run -PmainClass=Main
```

(Alternatively launch the classes directly from your IDE, or set `application.mainClass` in `app/build.gradle`.)

### Build & Test

```bash
gradlew build     # compile + test
gradlew test      # run ScalaTest suite
```

---

## Design Notes

- **Separation of concerns**: each process owns one responsibility — user interaction, persistence, rule enforcement — and scales/fails independently.
- **Request/response over a pub-sub broker**: subscriptions are opened *before* publishing, and results are awaited synchronously (`next()`), giving RPC-like semantics on top of AMPS topics.
- **Money safety**: the account is debited only after the trade row is committed, so a rejected/failed trade never moves funds.
- **Trade generator as a fuzzer**: intentionally emits negative quantities/prices so the Validator's rejection path is exercised in batch runs.
