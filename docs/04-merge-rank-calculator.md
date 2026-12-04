# ADR 004 – Укрупнення меж сервісів: об'єднання `rank-calculator-service` із `match-analytics-service`

**Статус:** Proposed  
**Дата:** 2026-12-04  
**Автор:** Третяк Олександр Сергійович  
**Область:** архітектура мікросервісів, межі Bounded Contexts, Google Cloud Run (`match-analytics-service`, `rank-calculator-service`)

---

## 1. Статус

**Proposed** (пропозиція за результатами аналізу хмарного розгортання Лабораторної роботи № 2).

---

## 2. Контекст

Поточна архітектура проєкту **Valorant Tactical Hub** у Google Cloud Run (`europe-west3`, режим масштабування до нуля `min-instances=0`, `max-instances=3`, пам'ять `512Mi`) та Neon PostgreSQL (`eu-central-1`) складається з трьох окремих Micronaut-мікросервісів:
- `roster-service` (порт `8080`, власна БД `roster_db`);
- `match-analytics-service` (порт `8081`, власна БД `analytics_db`);
- `rank-calculator-service` (порт `8082`, stateless-сервіс без власної БД).

Під час обробки запиту фіксації матчу `POST /api/v1/matches/submit` сервіс `match-analytics-service` виконує синхронний ланцюжок викликів: перевіряє статус складу в `roster-service`, надсилає HTTP-запит `POST /internal/v1/calculate-rating` до `rank-calculator-service` через `RankCalculatorClient`, архівує ростер і записує результат у `analytics_db`.

Аналіз реальної роботи цієї топології в хмарі виявив три вузькі місця:
1. **Невиправданий мережевий стрибок для тривіальної арифметики:** вся бізнес-логіка `RatingPolicy` у `rank-calculator-service` зводиться до ~15 рядків чистої арифметики в пам'яті (`O(1)` без I/O та БД), тоді як серіалізація JSON, TLS-з'єднання між контейнерами Cloud Run та мережевий RTT додають на порядки більшу затримку, ніж саме обчислення.
2. **Каскадний холодний старт (Cold Start) третього контейнера:** клієнтська функція `prewarmCloudServices()` у `frontend/src/main.js` під час відкриття SPA прогріває лише `roster-service` та `match-analytics-service`. Оскільки `rank-calculator-service` є внутрішнім і не має публічного URL у конфігурації фронтенду, при `min-instances=0` його контейнер залишається «холодним» аж до моменту натискання кнопки «Submit Game Result», додаючи 3-6 секунд старту JVM до часу відповіді `POST /api/v1/matches/submit`.
3. **Накладні витрати на відмовостійкість:** для компенсації холодного старту й транзієнтних мережевих збоїв на `RankCalculatorClient` довелося налаштовувати `@Retryable(attempts = "3", delay = "1s", multiplier = "2.0")` та збільшений `read-timeout: 25s`.

---

## 3. Архітектурний аналіз за чотирма критеріями

### 3.1. DDD Bounded Contexts та темп змін (Volatility)
- **Єдина предметна мова (Ubiquitous Language):** поняття `roundMargin`, `kills`, `deaths`, `assists`, `combatScore`, `isAfk`, `deltaRR` та `tierStatus` є невід'ємною частиною контексту **Match History & Performance**. Результат обчислення (`deltaRR`, `tierStatus`) ніде не існує самостійно і зберігається виключно в таблиці `match_players` бази `analytics_db`.
- **Синхронний темп змін:** `rank-calculator-service` має єдиного споживача (`match-analytics-service`). Будь-яка зміна набору післяматчевих метрик (наприклад, додавання кількості встановлених Spike або headshot-відсотка) вимагає одночасної зміни DTO в обох сервісах та їх узгодженого деплою, що є ознакою антипатерну *Distributed Monolith* (висока структурна зв'язність між окремими процесами).

### 3.2. Модель масштабованості Scale Cube (осі X, Y, Z)
- **Вісь Y (функціональна декомпозиція):** виділення `rank-calculator-service` в окремий сервіс не дає виграшу в ресурсах, оскільки розрахунок `RatingPolicy` споживає мікросекунди CPU і не має специфічних апаратних вимог (GPU, великого обсягу RAM під граф матчмейкінгу чи ML-модель). Водночас функціональний поділ по осі Y між `roster-service` (передматчевий драфт і авторизація) та `match-analytics-service` (післяматчева аналітика й рейтинг) залишається чітким і обґрунтованим.
- **Вісь X (горизонтальне клонування):** після вбудовування `RatingPolicy` сервіс `match-analytics-service` залишається stateless на рівні обчислювальних вузлів і так само горизонтально масштабується засобами Cloud Run (`0..3` інстансів) пропорційно потоку поданих матчів.
- **Вісь Z (розподіл даних):** залишається без змін, оскільки `rank-calculator-service` не мав власного сховища, а принцип *Database-per-Service* між `roster_db` і `analytics_db` зберігається повністю.

### 3.3. Мережеві витрати, відмовостійкість та холодний старт (Cold Start)
- Кількість синхронних міжсервісних HTTP-викликів під час `POST /api/v1/matches/submit` скорочується з 3 до 2 (залишаються лише виклики до `roster-service`: `GET /rosters/{id}` та `POST /rosters/{id}/archive`).
- Повністю усувається каскадний холодний старт непрогрітого третього контейнера `rank-calculator-service`: обидва активні сервіси (`roster-service` і `match-analytics-service`) завчасно пробуджуються викликом `prewarmCloudServices()` при завантаженні SPA.
- Зникає цілий клас мережевих відмов (таймаути серіалізації, помилки DNS/TLS між сервісами, каскадні ретраї `@Retryable` на розрахунку рейтингу), оскільки виклик перетворюється на детермінований виклик Java-методу всередині однієї JVM.

### 3.4. Когнітивне навантаження та операційна складність
- Кількість бекенд-модулів Gradle та Docker-образів Jib в Artifact Registry (`cnu-repo`) зменшується з 3 до 2, що економить ~33% обсягу сховища образів (критично для ліміту 0.5 ГБ Google Cloud Free Tier) та прискорює CI/CD (`make build-docker`, GitHub Actions).
- Сценарій `make deploy-cloud` у `Makefile` спрощується з 4 етапів до 3; зникає потреба передавати змінні оточення `RANK_CALCULATOR_URL` та `RANK_SERVICE_URL`.

---

## 4. Рішення

Об'єднати `rank-calculator-service` із `match-analytics-service`, перевівши архітектуру бекенду на двосервісну топологію (`roster-service` + `match-analytics-service`) зі збереженням модульної ізоляції всередині коду:

1. **Внутрішня модульна межа (Domain Service):** перенести інтерфейс `RatingPolicy`, його конфігуровану `@Singleton`-реалізацію (`jakarta.inject`) та перевірку доменних обмежень статистики (зокрема інваріант `deaths <= 24` і межі `roundMargin 1..13`) в окремий ізольований пакет `ua.cdu.edu.fotius.fspm.valorant.analytics.domain.rating` усередині `match-analytics-service`. Пакет не повинен мати жодних залежностей від `Jdbi`, контролерів чи класів інфраструктури.
2. **Інтеграція на рівні Application Layer:** замінити інжекцію зовнішнього HTTP-клієнта `RankCalculatorClient` у `MatchApplicationService` (або `MatchController`) на пряму інжекцію доменного біна `RatingPolicy` через `@Inject`. Видалити інтерфейс `RankCalculatorClient`.
3. **Незмінність зовнішніх контрактів та БД:**
   - Публічний REST-контракт `POST /api/v1/matches/submit` та `GET /api/v1/matches/history/{playerId}` для `Frontend SPA` залишається 100% незмінним.
   - Структура таблиць `matches` та `match_players` у базі даних `analytics_db` не змінюється.
   - Внутрішній ендпоінт `POST /internal/v1/calculate-rating` та окремий субмодуль `rank-calculator-service` вилучаються з конфігурації `settings.gradle.kts`, `Makefile` та `open-api/openapi.yaml`.
4. **Збереження можливості зворотного виділення (Reversibility):** завдяки інжекції через вузький інтерфейс порту `RatingPolicy`, якщо в майбутньому алгоритм перетвориться на ресурсоємний сервіс (наприклад, розрахунок MMR за історією тисяч ігор або ML-модель виявлення смурфів) чи з'являться нові споживачі (турнірний сервіс), достатньо реалізувати новий адаптер `HttpRatingPolicyAdapter implements RatingPolicy` без жодної зміни коду `MatchApplicationService`.

---

## 5. Наслідки (Trade-offs)

### Переваги (+)
- **(+) Зниження латентності та усунення каскадного Cold Start:** час виконання `POST /api/v1/matches/submit` після простою зменшується на 3-6 секунд завдяки ліквідації холодного старту непрогрітого третього контейнера та зайвого мережевого RTT.
- **(+) Підвищення надійності саги:** менше мережевих вузлів у синхронному ланцюжку означає нижчу ймовірність збою між перевіркою ростеру та його архівацією.
- **(+) Зменшення інфраструктурних витрат і часу CI/CD:** на один контейнер менше в Cloud Run, на ~100-120 МБ менше образів у Artifact Registry (`cnu-repo`) і швидше виконання `make build-docker` та `make deploy-cloud`.
- **(+) Збереження чистоти коду:** перехід від мережевого кордону до модульного кордону (*Modular Monolith boundary* через `jakarta.inject` та окремий пакет `domain.rating`) усуває дублювання DTO без змішування бізнес-логіки зі шаром JDBI чи REST.

### Компроміси та мінуси (-)
- **(-) Втрата незалежного деплою правил рейтингу:** зміна коефіцієнтів або формули `RatingPolicy` у коді тепер потребує перезбірки та передеплою всього образу `match-analytics-service` (частково компенсується виносом числових ваг у змінні оточення / `application.yml`).
- **(-) Відсутність ізоляції ресурсів по осі Y:** у разі різкого ускладнення алгоритму обчислення рейтингу пікове навантаження на CPU безпосередньо конкуруватиме за ресурси контейнера (`512Mi` / vCPU) з обробкою HTTP-запитів історії матчів `GET /api/v1/matches/history/{playerId}`.
- **(-) Неможливість перевикористання іншими мовами/сервісами «з коробки»:** інший мікросервіс не зможе викликати розрахунок рейтингу по HTTP без повторного відкриття ендпоінта або виділення спільного сервісу.

---

## Пов'язані документи
- [`docs/01-matches-submit.md`](01-matches-submit.md) – UML Activity Diagram поточного потоку `POST /api/v1/matches/submit`
- [`docs/01-frontend-architecture.md`](01-frontend-architecture.md) – ADR 001: Frontend Architecture (`prewarmCloudServices()`)
- [`docs/02-cloud-architecture.md`](02-cloud-architecture.md) – ADR 002: Cloud Deployment Architecture (Cloud Run + Neon + Firebase)
