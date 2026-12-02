# Наскрізний потік виконання `POST /api/v1/matches/submit` (UML Activity Diagram & Saga Orchestration)

**Лабораторна робота №2 — Завдання 1.1**  
**Контекст:** Міжсервісна оркестрація подачі результату матчу, перевірка інваріантів стану ростеру, розрахунок рейтингу та компенсуюча транзакція (Saga) у проєкті **Valorant Tactical Hub**.

---

## 1. Учасники взаємодії (Swim Lanes)

Діаграма активності моделює реальний потік виконання зліва направо через 5 ізольованих доріжок відповідальності (Swim Lanes):

| № | Swim Lane | Порт / Тип | Ключові файли реалізації | Роль у сценарії |
|---|-----------|------------|--------------------------|-----------------|
| 1 | **Frontend SPA (Client)** | `:3000` (Vite SPA) | `frontend/src/main.js` | HATEOAS-клієнт: валідує форму, слідує за `_links.submit_match` через `apiFetch()`, рендерить результат/помилки та виконує `re-GET` ростеру після успіху. |
| 2 | **match-analytics-service** | `:8081` (Micronaut) | `MatchController.java`, `RosterServiceClient.java`, `RankCalculatorClient.java` | Координатор розподіленої саги (Orchestrator): перевіряє `Bearer`-токен, виконує fail-fast перевірку стану ростеру, запитує розрахунок RR, архівує ростер, зберігає матч і у разі збою БД викликає компенсуючий `unarchive`. |
| 3 | **roster-service** | `:8080` (Micronaut) | `JwtAuthenticationFilter.java`, `RosterController.java`, `Roster.java` | Власник агрегату `Roster` (`DRAFT -> LOCKED -> ARCHIVED`) у БД `roster_db` та генератор гіпермедіа-посилань HAL `_links`. |
| 4 | **rank-calculator-service** | `:8082` (Micronaut) | `RankController.java`, `RatingPolicy.java` | Stateless-сервіс чистого домену без власної БД: валідує статистику бою та обчислює `deltaRR` і `tierStatus`. |
| 5 | **analytics_db (PostgreSQL)** | `:5433` / Neon | `V1__create_analytics_schema.sql` | Реляційне сховище історії матчів (`matches`, `match_players`), ізольоване за принципом *Database-per-Service*. |

> **Архітектурна примітка:** У стартовій гілці `main` логіка оркестрації розміщена безпосередньо в `MatchController.submitMatch()` (патерн *Transaction Script*), тоді як після рефакторингу Лабораторної №1 вона виділена у сервіс застосунку `MatchApplicationService` та адаптер `JdbiMatchRepository`. Зовнішній HTTP-контракт, набір guard-умов та послідовність кроків саги в обох варіантах ідентичні.

---

## 2. Візуалізація UML Activity Diagram

![Activity Diagram](01-matches-submit.png)

*(Вихідний файл діаграми збережено у [`docs/01-matches-submit.puml`](01-matches-submit.puml). Для генерації `01-matches-submit.png` можна використати розширення PlantUML у VS Code / IntelliJ IDEA або вебсервер PlantUML).*

---

## 3. Код діаграми активності (PlantUML)

```plantuml
@startuml
title UML Activity Diagram — Потік виконання POST /api/v1/matches/submit (Saga Orchestration)

skinparam shadowing false
skinparam activityFontSize 12
skinparam swimlaneTitleFontSize 13
skinparam ArrowFontSize 11

|Frontend SPA (Client)|
|match-analytics-service|
|roster-service|
|rank-calculator-service|
|analytics_db (PostgreSQL)|

|Frontend SPA (Client)|
start
:Користувач заповнює форму матчу\nта натискає "Submit Game Result";

if (Активний currentRoster, числові поля валідні\nта присутнє HATEOAS-посилання submit_match?) then ([Ні: помилка валідації у браузері])
  :Відобразити червону картку помилки\n"Match Submission Failed";
  stop
else ([Так])
  :Надіслати запит через apiFetch (timeout 30s)\nPOST /api/v1/matches/submit\n(Header: Authorization: Bearer <token>, JSON payload);
endif

|match-analytics-service|
:Прийняти POST /api/v1/matches/submit\n(@ExecuteOn BLOCKING);

if (Заголовок Authorization присутній\nі має префікс "Bearer "?) then ([Ні -> 401 Unauthorized])
  :Відхилити запит:\nHTTP 401 Unauthorized\n("Missing or invalid Bearer token");
  |Frontend SPA (Client)|
  :Отримати 401 (!res.ok) -> показати червону\nкартку "Match Submission Failed";
  stop
else ([Так: токен присутній])
  |match-analytics-service|
  :Fail-fast перевірка стану ростеру:\nGET /api/v1/rosters/{id}\n(RosterServiceClient, @Retryable 3x);
endif

|roster-service|
:JwtAuthenticationFilter перевіряє Bearer токен,\nRosterController читає ростер з roster_db\nта повертає відповідь (200 OK або 401 / 404);

|match-analytics-service|
if (Отримано 200 OK зі статусом ARCHIVED?) then ([status == ARCHIVED -> 409 Conflict])
  :Відхилити повторну подачу матчу:\nHTTP 409 Conflict\n("Match already submitted for roster");
  |Frontend SPA (Client)|
  :Отримати 409 (res.status === 409) -> показати\nжовту картку "Match Already Submitted";
  stop
else ([Не ARCHIVED])
  |match-analytics-service|
  :Перевірити готовність складу до гри\n(очікується status == LOCKED);
endif

if (Відповідь успішна і status == LOCKED?) then ([Ні: status == DRAFT або помилка 404/401/мережі -> 400])
  :Відхилити запит:\nHTTP 400 Bad Request\n("Roster must be LOCKED..." / "Roster not found");
  |Frontend SPA (Client)|
  :Отримати 400 (!res.ok) -> показати червону\nкартку "Match Submission Failed";
  stop
else ([status == LOCKED -> продовження])
  |match-analytics-service|
  :Згенерувати matchId (UUID) та викликати\nPOST /internal/v1/calculate-rating\n(RankCalculatorClient, @Retryable 3x);
endif

|rank-calculator-service|
:Перевірити вхідні метрики матчу\n(@Valid, roundMargin 1..13, deaths <= 24);

if (Статистика матчу валідна?) then ([Ні -> 400 Bad Request])
  :Повернути HTTP 400 Bad Request\n(IMPOSSIBLE_MATCH_STATS / Validation Error);
  |match-analytics-service|
  :Прокинути помилку розрахунку клієнту;
  |Frontend SPA (Client)|
  :Отримати помилку (!res.ok) -> показати\nчервону картку "Match Submission Failed";
  stop
else ([Так -> 200 OK])
  |rank-calculator-service|
  :Обчислити дельту рейтингу через RatingPolicy\nта повернути HTTP 200 OK (deltaRR, tierStatus);
endif

|match-analytics-service|
:Заархівувати ростер ДО відкриття транзакції БД:\nPOST /api/v1/rosters/{id}/archive;

|roster-service|
:Виконати Roster.archive():\nперевести LOCKED -> ARCHIVED у roster_db\n(204 No Content або 409 якщо вже ARCHIVED);

|match-analytics-service|
if (Архівація ростеру успішна [204 No Content]?) then ([Ні: 409 вже ARCHIVED або збій -> 409 / 400])
  :Повернути HTTP 409 Conflict або 400 Bad Request\n(запис у analytics_db не виконувався);
  |Frontend SPA (Client)|
  :Відобразити картку попередження (409)\nабо картку помилки (400);
  stop
else ([Так: ростер у стані ARCHIVED])
  |match-analytics-service|
  :Відкрити локальну транзакцію JDBI\n(jdbi.useTransaction);
endif

|analytics_db (PostgreSQL)|
:Виконати SQL-вставки в межах транзакції:\n1) INSERT INTO matches\n2) INSERT INTO match_players;

if (Транзакція збереження в БД успішна?) then ([Помилка збереження в БД -> компенсація])
  :ROLLBACK транзакції у analytics_db;
  |match-analytics-service|
  :Перехопити виняток і запустити компенсуючу дію Saga:\nPOST /api/v1/rosters/{id}/unarchive;
  |roster-service|
  :Виконати Roster.unarchive():\nповернути стан ARCHIVED -> DRAFT у roster_db\nта відповісти HTTP 204 No Content;
  |match-analytics-service|
  :Повернути HTTP 500 Internal Server Error\n("Failed to persist match");
  |Frontend SPA (Client)|
  :Отримати 500 (!res.ok) -> показати червону\nкартку "Match Submission Failed";
  stop
else ([Успіх -> COMMIT])
  |analytics_db (PostgreSQL)|
  :COMMIT транзакції у analytics_db;
  |match-analytics-service|
  :Повернути HTTP 200 OK\nMatchSubmissionResponse(matchId, deltaRR, tierStatus);
  |Frontend SPA (Client)|
  :Перевірити відповідь через isValidMatchResult(data)\nта показати зелену картку результату\n(deltaRR RR, tierStatus);
  :Ініціювати re-GET ростеру (loadRoster):\nGET /api/v1/rosters/{id};
  |roster-service|
  :Повернути HTTP 200 OK\n(status = ARCHIVED, оновлені HAL _links:\nself, unarchive);
  |Frontend SPA (Client)|
  :Оновити UI (renderRosterUI):\nбейдж ARCHIVED PHASE та кнопка UNARCHIVE ROSTER;
  stop
endif

@enduml
```

---

## 4. Опис REST-викликів та Guard Conditions

### 4.1. Міжсервісні та клієнтські REST-виклики

1. **`POST /api/v1/matches/submit`** (`Frontend SPA` → `match-analytics-service`):
   - Виконується не за захардкодженим шляхом, а через HATEOAS-посилання `currentRoster._links.submit_match` (`resolveHalUrl()` + `apiFetch()` із таймаутом `30s` для стійкості до cold-start у Cloud Run).
2. **`GET /api/v1/rosters/{id}`** (`match-analytics-service` → `roster-service`):
   - Синхронна fail-fast перевірка поточного статусу складу перед будь-якими обчисленнями чи змінами стану. Клієнт захищений анотацією `@Retryable(attempts = "3", delay = "1s", multiplier = "2.0")`.
3. **`POST /internal/v1/calculate-rating`** (`match-analytics-service` → `rank-calculator-service`):
   - Внутрішній виклик stateless-сервісу для розрахунку `deltaRR` та `tierStatus` за статистикою бою (`@Retryable`).
4. **`POST /api/v1/rosters/{id}/archive`** (`match-analytics-service` → `roster-service`):
   - Переводить агрегат `Roster` у статус `ARCHIVED` (`204 No Content`). Навмисно виконується **до** відкриття транзакції в `analytics_db`: якщо архівація не вдалася, матч у БД взагалі не записується.
5. **`POST /api/v1/rosters/{id}/unarchive`** (`match-analytics-service` → `roster-service`):
   - Компенсуюча транзакція (*Saga Compensation*), яка викликається лише у блоці `catch` при збої збереження в `analytics_db`. Метод `Roster.unarchive()` повертає ростер зі стану `ARCHIVED` у `DRAFT`, знімаючи блокування для повторної спроби.
6. **Повторний `GET /api/v1/rosters/{id}` (`re-GET`)** (`Frontend SPA` → `roster-service`):
   - Після отримання `200 OK` фронтенд викликає `loadRoster()`, щоб отримати актуальний стан `ARCHIVED` і новий набір HAL `_links` (де `submit_match` та `unlock` прибрані сервером, а для капітана додано `unarchive`).

### 4.2. Таблиця Guard Conditions (Умов переходу та відхилення)

| Етап перевірки | Guard Condition | Поведінка системи та HTTP-статус | Реакція Frontend SPA (точка завершення) |
|----------------|-----------------|----------------------------------|-----------------------------------------|
| Клієнтська перевірка форми (`main.js`) | Немає `currentRoster`, `NaN` у полях статистики або відсутній `_links.submit_match` | Запит на бекенд не відправляється (`throw new Error(...)`) | Червона картка `Match Submission Failed` → `stop` |
| Автентифікація (`MatchController`) | Відсутній заголовок `Authorization` або немає префікса `"Bearer "` | `HTTP 401 Unauthorized` (`Missing or invalid Bearer token`) | Червона картка `Match Submission Failed` → `stop` |
| Статус ростеру (`verifyRoster`) | `roster.status() == "ARCHIVED"` (або `409` під час конкурентної архівації) | `HTTP 409 Conflict` (`Match already submitted for roster ...`) | Окрема гілка `res.status === 409`: жовта картка `Match Already Submitted` → `stop` |
| Статус ростеру (`verifyRoster`) | `roster.status() == "DRAFT"`, ростер не знайдено (`404`), токен відхилений `JwtAuthenticationFilter` (`401`) або помилка мережі | `HTTP 400 Bad Request` (`Roster must be LOCKED...` / `Roster not found...`) | Червона картка `Match Submission Failed` → `stop` |
| Статус ростеру (`verifyRoster`) | `roster.status() == "LOCKED"` | Дозвіл на продовження оркестрації (розрахунок RR + архівація) | Очікування завершення `apiFetch` |
| Валідація статистики (`RankController`) | Порушення `@Min`/`@Max` або бізнес-інваріанту `deaths > 24` | `HTTP 400 Bad Request` (`IMPOSSIBLE_MATCH_STATS`) | Червона картка `Match Submission Failed` → `stop` |
| Збереження в `analytics_db` | Виняток JDBI / PostgreSQL під час `INSERT INTO matches` або `match_players` | `ROLLBACK` локальної БД → виклик `POST /api/v1/rosters/{id}/unarchive` → `HTTP 500 Internal Server Error` | Червона картка `Match Submission Failed` → `stop` |
| Успішне завершення | `COMMIT` у `analytics_db` | `HTTP 200 OK` із `MatchSubmissionResponse(matchId, deltaRR, tierStatus)` | Перевірка `isValidMatchResult(data)` → зелена картка результату → `re-GET` `loadRoster()` → оновлення UI до `ARCHIVED PHASE` → `stop` |
