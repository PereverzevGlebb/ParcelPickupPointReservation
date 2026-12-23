# Tech Lead Design Note: три екземпляри, партнер, друга країна

**Рішення.** Місткістю володіє партнер. Ми записуємо намір забронювати у спільну базу **до** виклику партнера й передаємо йому сталий `bookingId`. Якщо відповідь втрачено, бронювання лишається `PENDING`, доки результат не з'ясовано. Receipt клієнт отримує лише після підтвердження.

**Перевірити першим.** Партнер має гарантувати для `bookingId`: повтор не створює другого бронювання, стан можна запитати, а бронювання — скасувати. Відмова й скасування остаточні, навіть якщо перший запит дійде пізніше. Без цього розв'язувати невизначені бронювання автоматично небезпечно.

## Хто чим володіє

- **Партнер — місткістю.** Лише його відповідь дозволяє або забороняє бронювання, тому overbooking неможливий.
- **Наша база — бронюваннями, receipts і ключами.** Екземпляри не мають власного стану. Замість lock діють обмеження бази: одне активне бронювання (`PENDING`, `CONFIRMED` або `CANCELLING`) на посилку та одне на (`callerId`, `requestKey`).
- **Слоти в пошуку — копія даних партнера**, яку регулярно оновлює worker. Вона може застаріти, тому confirm через неї не відмовляє.

## Два підходи

| | A. Партнер підтверджує кожне бронювання | B. Партнер виділяє нам квоту слотів |
|---|---|---|
| Переваги | Одне джерело істини, не треба ділити місткість | Миттєва відповідь, збій партнера не заважає клієнту |
| Недоліки | Клієнт інколи чекає; потрібне розв'язання `PENDING` | Потрібна домовленість; слоти простоюють; порушення квоти означає скасування обіцяного |

**Обираємо A:** він не потребує домовленості про квоти й не обіцяє непідтвердженого. До B повернемося, якщо `PENDING` стане частим.

## Невизначені бронювання

1. Прочитати посилку, перевірити власника й правила. Потім короткою транзакцією записати `PENDING` і лише після неї викликати партнера.
2. Явна відповідь дає `CONFIRMED` або `REJECTED`. Після timeout чи падіння екземпляра лишається `PENDING`.
3. Worker бере `PENDING`, старші за timeout виклику, і **повторює запит із тим самим `bookingId`**. Відповідь «не знайдено» не є відмовою: перший запит міг ще не дійти. Стан змінюється лише з очікуваного попереднього, тому екземпляри не заважають один одному.
4. Через 15 хвилин (початкове значення) бронювання бачить оператор. Пробувати інший пункт до з'ясування не можна: партнер міг прийняти перше бронювання.

Повтор із тим самим ключем повертає поточний стан, з іншими даними — conflict. Після `REJECTED` ключ вільний, як і зараз. Якщо посилку тим часом доставили, бронювання проходить `CANCELLING` → `CANCELLED`; скасування worker теж повторює. Повідомлення для системи відстеження записується в одній транзакції з `CONFIRMED` і надсилається до успіху.

## Що бачить клієнт

| Стан | Повідомлення |
|---|---|
| `CONFIRMED` | Receipt зі сталим `confirmationId` (це `bookingId`) |
| `PENDING` | «Підтверджуємо, повідомимо результат». Інший пункт поки вибрати не можна; після 15 хвилин — «Підтвердження затримується» |
| `REJECTED` | Причина та найкраща альтернатива, без автоматичного перемикання |
| `CANCELLED` | «Посилку вже доставлено, бронювання скасовано» |

## Друга країна

`EligibilityRules` стає інтерфейсом `EligibilityPolicy` з реалізацією для кожної країни; вибір — за `parcel.country`. Країна без реалізації означає «непридатна». Версія правил зберігається в бронюванні. Rules engine для двох країн не потрібен.

## Запуск і відкат

- **Запуск:** схема й код із вимкненими прапорцями → правила другої країни «в тіні», без бронювань → перша країна: співробітники, 5%, 50%, 100% → друга країна окремим прапорцем.
- **Зупинка:** будь-яке подвійне бронювання, `PENDING` понад 15 хвилин або зростання частки timeout.
- **Відкат:** вимкнути прапорець **нових** бронювань; клієнт бачить «Перенаправлення тимчасово недоступне». Worker, receipts і повтори працюють далі, інакше прийняті партнером бронювання загубляться. Схему бази не відкочуємо.

## Перший реліз

| # | Задача | Команда | Після |
|---|---|---|---|
| 1 | Контракт партнера, клієнт та імітація, що «губить» відповіді | Інтеграції | — |
| 2 | Схема бази, confirm у транзакції, worker, екран оператора | Backend | 1 |
| 3 | `EligibilityPolicy` і правила другої країни | Backend, продукт | — |
| 4 | Стани й тексти для клієнта | Frontend, продукт | 2 |
| 5 | Прапорці, метрики, alerts, інструкція відкату | Платформа | 2 |
| 6 | Перевірка: гонки трьох екземплярів, timeout після прийняття, падіння, відкат | QA | 1–5 |

---

## Додаток. Діаграми C1–C4 (чернетки)

### C1. Контекст

```mermaid
flowchart LR
    customer(["Клієнт"])
    operator(["Оператор підтримки"])
    system["Система перенаправлення посилок"]
    partner["Система партнера<br/>володіє місткістю пунктів"]
    tracking["Система відстеження посилок<br/>власник, країна, вага, статус"]

    customer -->|"шукає пункт, підтверджує"| system
    operator -->|"розбирає затримані бронювання"| system
    system -->|"бронює, скасовує, читає статус і вільні слоти"| partner
    system -->|"читає посилки, повідомляє про перенаправлення"| tracking
```

### C2. Контейнери

```mermaid
flowchart TB
    customer(["Клієнт"])
    operator(["Оператор підтримки"])

    subgraph system["Система перенаправлення"]
        app["Клієнтський застосунок"]
        lb["Load balancer"]
        s1["Redirection Service 1<br/>API та worker"]
        s2["Redirection Service 2<br/>API та worker"]
        s3["Redirection Service 3<br/>API та worker"]
        db[("Спільна база даних<br/>бронювання, ключі, повідомлення, копія слотів")]
    end

    partner["API партнера"]
    tracking["Система відстеження"]

    customer --> app --> lb
    operator --> lb
    lb --> s1 & s2 & s3
    s1 & s2 & s3 --> db
    s1 & s2 & s3 -->|"bookingId, timeout"| partner
    s1 & s2 & s3 --> tracking
```

### C3. Компоненти Redirection Service

```mermaid
flowchart TB
    api["API<br/>find, confirm, стан бронювання"]
    worker["BookingWorker<br/>PENDING, CANCELLING, повідомлення, копія слотів"]
    service["BookingService<br/>порядок перевірок, зміна станів"]
    policies["EligibilityPolicies<br/>вибір правил за країною"]
    repository["BookingRepository<br/>бронювання, повідомлення, копія слотів"]
    partnerClient["PartnerClient<br/>book, status, cancel, availability"]
    parcelClient["ParcelClient"]
    db[("База даних")]
    partner["API партнера"]
    tracking["Система відстеження"]

    api --> service
    worker --> service
    service --> policies
    service --> repository --> db
    service --> partnerClient --> partner
    service --> parcelClient --> tracking
```

### C4. Код: бронювання та правила

```mermaid
classDiagram
    class BookingService {
        +confirm(callerId, parcelId, pointId, requestKey) Booking
        +resolve(bookingId) Booking
    }
    class Booking {
        +bookingId
        +callerId
        +requestKey
        +parcelId
        +pointId
        +policyVersion
        +status
    }
    class BookingStatus {
        <<enumeration>>
        PENDING
        CONFIRMED
        REJECTED
        CANCELLING
        CANCELLED
    }
    class EligibilityPolicy {
        <<interface>>
        +version
        +isEligible(parcel) Boolean
        +isCompatible(parcel, point) Boolean
    }
    class PolandPolicy
    class SecondCountryPolicy
    class PartnerClient {
        <<interface>>
        +book(bookingId, pointId) PartnerResult
        +status(bookingId) PartnerResult
        +cancel(bookingId) PartnerResult
        +availability(country) PointSlots
    }
    class PartnerResult {
        <<enumeration>>
        ACCEPTED
        FULL
        CANCELLED
        NOT_FOUND
        UNKNOWN
    }

    BookingService --> Booking
    BookingService --> EligibilityPolicy
    BookingService --> PartnerClient
    Booking --> BookingStatus
    PartnerClient --> PartnerResult
    EligibilityPolicy <|.. PolandPolicy
    EligibilityPolicy <|.. SecondCountryPolicy
```
