# Parcel Redirection Feature

Клієнт завтра їде з міста, а його посилка вже в дорозі. Застосунок показує, у які пункти видачі її можна перенаправити, бронює слот і пропонує інший пункт, якщо хтось встиг раніше.

Це CLI на Kotlin/JVM. Дані завантажуються з [`parcels.json`](src/main/resources/parcels.json), а стан живе в пам'яті одного запуску. Оригінальне завдання: [`task/original-task.md`](task/original-task.md).

## Що потрібно

- **JDK 17 або новіша** в `JAVA_HOME` чи `PATH`: вона запускає Gradle. Сам Gradle встановлювати не треба, його завантажить Wrapper.
- **Доступ до мережі під час першого запуску:** для Gradle, бібліотек і, якщо потрібно, JDK 17.

Код компілюється й виконується на JDK 17. Якщо Gradle запущено на новішій версії, а JDK 17 на комп'ютері немає, Gradle завантажить її сам.

## Команди

Виконуються в корені проєкту.

### Windows (PowerShell)

| Дія | Команда |
|---|---|
| Приклад із завдання | `.\gradlew.bat -q run` |
| Власні запити | `.\gradlew.bat -q --console=plain run --args="interactive"` |
| Усі тести | `.\gradlew.bat test` |
| Лише race tests | `.\gradlew.bat test --rerun-tasks --tests "*RedirectionServiceRaceTest"` |
| Збірка разом із тестами | `.\gradlew.bat build` |

Race tests тричі поспіль, із зупинкою на першій невдачі:

```powershell
1..3 | ForEach-Object {
  .\gradlew.bat test --rerun-tasks --tests "*RedirectionServiceRaceTest"
  if ($LASTEXITCODE -ne 0) { throw "Race tests failed on run $_" }
}
```

### Linux і macOS

| Дія | Команда |
|---|---|
| Приклад із завдання | `./gradlew -q run` |
| Власні запити | `./gradlew -q --console=plain run --args="interactive"` |
| Усі тести | `./gradlew test` |
| Лише race tests | `./gradlew test --rerun-tasks --tests "*RedirectionServiceRaceTest"` |
| Збірка разом із тестами | `./gradlew build` |

Race tests тричі поспіль, із зупинкою на першій невдачі:

```bash
(
  for i in 1 2 3; do
    ./gradlew test --rerun-tasks --tests "*RedirectionServiceRaceTest" ||
      { echo "Race tests failed on run $i" >&2; exit 1; }
  done
)
```

Якщо код не змінювався, Gradle не запускає тести повторно й показує `UP-TO-DATE`. Щоб виконати їх знову, додайте `--rerun-tasks`.

## Приклад

Вивід `run`; `confirmationId` щоразу інший:

```text
# U1 looks for pickup points for P1
> find U1 P1
{"options":[{"pointId":"A","meters":800},{"pointId":"B","meters":800}]}

# U2 takes the last slot of A for P2
> confirm U2 P2 A k1
{"confirmationId":"1ab5f604-4fc5-44d8-b245-554daf9e0779","parcelId":"P2","pointId":"A"}

# U1 tries A and gets B as a suggestion
> confirm U1 P1 A k1
{"error":{"code":"POINT_FULL","message":"Pickup point is full. An alternative is available.","alternative":{"pointId":"B","meters":800}}}

# U1 confirms B
> confirm U1 P1 B k1
{"confirmationId":"da8b86d7-4f11-45dd-873f-bdf3a72fb106","parcelId":"P1","pointId":"B"}

# U1 retries after a simulated lost response and gets the same receipt
> confirm U1 P1 B k1
{"confirmationId":"da8b86d7-4f11-45dd-873f-bdf3a72fb106","parcelId":"P1","pointId":"B"}

# B has one slot left
> slots
A=0 B=1 C=1 D=1 E=0
```

## Команди режиму `interactive`

| Команда | Дія |
|---|---|
| `find <callerId> <parcelId>` | Показати доступні пункти, від найближчого |
| `confirm <callerId> <parcelId> <pointId> <requestKey>` | Перенаправити посилку |
| `slots` | Показати вільні слоти; команда для демонстрації |
| `exit` | Завершити сесію |

Аргумент, який містить пробіли або порожній, береться в лапки: `confirm U1 P1 A "request 123"`. Усередині лапок `\"` означає лапку, а `\\` — backslash.

Помилка має вигляд `{"error":{"code":"…","message":"…"}}`:

| `code` | Причина |
|---|---|
| `PARCEL_NOT_FOUND` | Посилка невідома або чужа; відповіді однакові |
| `INVALID_REQUEST_KEY` | Request key порожній або лише з пробілів |
| `REQUEST_KEY_CONFLICT` | Ключ успішного запиту використано з іншими даними |
| `PARCEL_ALREADY_REDIRECTED` | Посилку вже перенаправлено |
| `PARCEL_NOT_ELIGIBLE` | Посилка не в статусі `IN_TRANSIT` |
| `POINT_NOT_FOUND` | Невідомий пункт |
| `POINT_NOT_ELIGIBLE` | Інша країна або замалий ліміт ваги |
| `POINT_FULL` | Немає слотів; поле `alternative` містить найкращий інший пункт або `null` |

Порядок перевірок і повний контракт описано в [специфікації](docs/specification.md).

## Скидання стану

Запустіть застосунок ще раз: кожен запуск заново читає `parcels.json`, а сам файл не змінюється. У коді те саме робить новий екземпляр `RedirectionService(ParcelDataLoader.load())`.

## Гарантія concurrency та її межі

У межах одного екземпляра `RedirectionService` одночасні виклики не можуть забронювати більше слотів, ніж є, або перенаправити посилку двічі. `find` і `confirm` виконуються під одним lock (`synchronized`), тому кожен виклик бачить лише завершені зміни.

Гарантія **не** поширюється на такі випадки:

- **Кілька процесів або екземплярів.** Кожен має власний стан, тож разом вони можуть перевищити реальну місткість.
- **Перезапуск.** Receipts і request keys зникають, тому повтор старого запиту стане новим запитом.
- **Технічний збій посеред запису.** Успішний `confirm` робить три записи в пам'ять без rollback. Якщо між ними станеться, наприклад, `OutOfMemoryError`, частина змін залишиться до перезапуску. Звичайні відмови стан не змінюють.

### Чи справді тести виявляють race conditions

Тести могли б проходити просто завдяки вдалому збігу в часі. Щоб це перевірити, ми тимчасово прибирали `synchronized` і запускали [race tests](src/test/kotlin/org/example/parcelredirection/application/RedirectionServiceRaceTest.kt) тричі:

| Де прибрано lock | Результат |
|---|---|
| `confirm` | Усі 6 тестів, які існували на той момент, упали в кожному з 3 запусків; ще один незалежний запуск у копії проєкту дав той самий результат |
| `findOptions` | Доданий для цього випадку сьомий тест упав у кожному з 3 запусків |

Отже, тести помічають відсутність lock. Формальним доведенням коректності вони не є.

## Architecture Note

- **Trade-off:** один lock на всі операції. Запити виконуються по черзі, зате бронювання, пропозиція іншого пункту й повтори залишаються узгодженими завдяки одному простому механізму без deadlock. Це прийнятно, доки даних мало, а під lock немає мережевих викликів.
- **Перше покращення перед production:** перенести стан і атомарність у спільну транзакційну базу даних. Це усуне всі три обмеження, наведені вище.

Докладніше: [`docs/architecture.md`](docs/architecture.md), розділ 10.

## Де змінити правило

Правила статусу, країни, ваги, вільного слота й сортування визначено лише в [`EligibilityRules.kt`](src/main/kotlin/org/example/parcelredirection/domain/EligibilityRules.kt). Ними користуються пошук, підтвердження та вибір альтернативи, тому логіку бронювання змінювати не потрібно. Тести правил — в [`EligibilityRulesTest.kt`](src/test/kotlin/org/example/parcelredirection/domain/EligibilityRulesTest.kt).

Якщо правилу потрібне нове поле, додайте його також у `Model.kt` і `ParcelDataLoader.kt`.

## Структура

```text
src/main/kotlin/org/example/parcelredirection/
├── domain/          моделі та правила придатності
├── application/     RedirectionService: стан, lock, find і confirm
├── infrastructure/  завантаження parcels.json, JSON-відповіді
└── cli/             розбір команд, режими demo та interactive
```

| Документ | Зміст |
|---|---|
| [`docs/requirements.md`](docs/requirements.md) | Вимоги та критерії приймання |
| [`docs/specification.md`](docs/specification.md) | Поведінка, контракти, приклади |
| [`docs/architecture.md`](docs/architecture.md) | Архітектура та компроміси |
| [`docs/implementation-plan.md`](docs/implementation-plan.md) | Кроки реалізації |
| [`docs/ai-usage.md`](docs/ai-usage.md) | Як використовувався AI-асистент |
| [`docs/review.md`](docs/review.md) | Підсумкове review |
| [`docs/design-note.md`](docs/design-note.md) | Tech Lead design note |

## Відомі обмеження

Усі кроки плану реалізації виконано. Залишаються такі обмеження:

- Гарантія concurrency діє лише в межах, описаних вище.
- Команди перевірено на Windows (PowerShell і Git Bash). На Linux і macOS їх не запускали.
- В `interactive` символи поза ASCII можуть спотворитися в консолі Windows. На дані із завдання це не впливає.
- Якщо числове поле в `parcels.json` має неправильний тип, повідомлення показує хибне значення, але не назву поля.
- Відхилення файлу з некоректним UTF-8 реалізовано, але автоматизованого тесту для нього немає.
