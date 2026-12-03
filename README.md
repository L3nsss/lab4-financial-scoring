# Лабораторна робота 4 — Фінансовий скоринг позичальників

Проєкт до дисципліни «Технології розробки на платформі Java». Один сценарій фінансового скорингу реалізовано трьома способами: `ThreadPoolExecutor`, `CompletableFuture` та віртуальні потоки Java 25. До проєкту входять модульні тести, демонстрація та навантажувальний бенчмарк.

## Варіант

Номер залікової книжки **N = 4115** взято з попередніх лабораторних робіт.

```text
V = N mod 3 = 4115 mod 3 = 2
```

Варіант 2 — фінансовий скоринг позичальників. Усі Java-класи розташовані в пакеті `ua.kpi.comsys.vthreads`.

## Середовище та запуск

- JDK **25** або новіший, компіляція з `--release 25`, без preview API.
- Gradle Wrapper **9.7.0** включено в проєкт; дистрибутив перевіряється за SHA-256.
- JUnit **5.13.4** та JaCoCo **0.8.14** визначено в `gradle/libs.versions.toml`.
- Під час першого запуску потрібен інтернет для завантаження залежностей.

Відкрийте термінал у каталозі цього проєкту.

Windows PowerShell:

```powershell
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain clean build
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain demo
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain run --args="--warmup 1000 --requests 10000 --pool-size 128 --output results/benchmark.csv"
```

Linux або macOS:

```sh
chmod +x gradlew
./gradlew clean build
./gradlew demo
./gradlew run --args="--warmup 1000 --requests 10000 --pool-size 128 --output results/benchmark.csv"
```

Команда `benchmark` запускає той самий повний тест із типовими параметрами. Для короткої перевірки запуску використовуйте `run --args="--warmup 10 --requests 30 --pool-size 16 --output build/smoke.csv"`. Короткий запуск не замінює вимірювання на 10 000 запитах. Довідка: `run --args="--help"`.

Після `build` створюється самодостатній JAR без сторонніх залежностей під час виконання:

```powershell
java -Xms256m -Xmx1g -jar build/libs/lab4-financial-scoring-1.0.0.jar --output results/benchmark.csv
```

## Дані та правила скорингу

Публічний контракт сервісу:

```java
public interface FinancialScoringEngine extends AutoCloseable {
    ScoringVerdict evaluateRequest(CreditRequest request);
    void close();
}
```

Моделі відповідають завданню:

```java
public record CreditRequest(String taxId, BigDecimal requestedAmount, int termMonths) { }
public record RiskScore(String agencyName, int score, boolean isBlacklisted) { }
public record ScoringVerdict(String traceId, CreditRequest request,
        int finalScore, boolean approved, long processingTimeMs) { }
```

У реальному коді `CreditRequest` перевіряє поля в компактному конструкторі. `taxId` має містити рівно 10 ASCII-цифр; сума має бути в межах **[1000.00; 1000000.00] UAH**, строк — **[1; 120]** місяців. Межі включні, порівняння сум не залежить від масштабу `BigDecimal`. `null` та некоректні значення спричиняють `IllegalArgumentException` до запуску I/O.

Кожний сервіс паралельно опитує три бюро: `Bureau CreditHistory`, `BankInternalScoring`, `BlacklistRegistry`. Моки імітують блокуючий I/O через `Thread.sleep` тривалістю **300–700 мс** і повертають бал **300–850**. Псевдовипадкові затримки й відповіді відтворюються за ІПН та назвою бюро: різні реалізації отримують однаковий набір роботи. Для демонстрації кожне бюро має 5% псевдовипадкову ймовірність ознаки чорного списку; цей параметр є вибором симуляції.

Фінальний бал обчислюється цілочисельним діленням `(score1 + score2 + score3) / 3`. Будь-яка ознака чорного списку обнуляє бал і відхиляє заявку. За відсутності цієї ознаки заявка схвалюється, якщо бал **не менший за 650**. Вердикт зберігає початковий запит, час обробки та ідентифікатор `TRACE-FIN-` + UUID.

## Три реалізації

| Клас | Виконання I/O | Збирання результату |
|---|---|---|
| `ThreadPoolFinancialScoringEngine` | Три задачі в обмеженому за числом працівників `ThreadPoolExecutor` | Очікування `Future` та агрегація |
| `CompletableFutureFinancialScoringEngine` | `supplyAsync` у власному обмеженому пулі | `allOf` і продовження обчислення; доступний `evaluateAsync` |
| `VirtualThreadFinancialScoringEngine` | Окремий віртуальний потік на кожен виклик бюро | Очікування результатів без зайнятого платформного потоку на кожне блокування |

Синхронний `evaluateRequest` у всіх реалізаціях чекає на результат. `evaluateAsync` дозволяє викликачеві CompletableFuture-версії отримати результат асинхронно; самі мокові I/O-виклики залишаються блокуючими. Обмежений пул тут означає обмеження числа платформних працівників, а не довжини черги задач.

Зовнішні помилки не перетворюються на позитивне кредитне рішення: сервіс кидає `ScoringException`, скасовує споріднені задачі та зберігає ознаку переривання потоку. Реалізації закриваються через `try-with-resources`.

## Методика бенчмарку

Для кожного підходу виконуються **1000 запитів прогріву**, а потім **10 000 вимірюваних запитів**. Один запит створює три I/O-задачі, тобто вимірювана фаза містить **30 000 викликів бюро**. Кількість платформних працівників типово дорівнює 128; можна задати приклад із методички через `--pool-size 10`, але повний запуск тоді триватиме значно довше.

Генератор навантаження використовує однаковий окремий virtual-thread-per-request executor для всіх трьох реалізацій: він лише викликає синхронний API та очікує. Тип реалізації визначає потоки, що виконують самі виклики бюро. Це дозволяє подати 10 000 одночасних запитів без створення 10 000 платформних потоків клієнта.

Вимірюються:

- загальний час вимірюваної фази та throughput = завершені запити / секунди;
- p50, p95 та p99 від подання запиту до отримання вердикту, включно з очікуванням у чергах;
- `ThreadMXBean.getPeakThreadCount()` після скидання піку перед кожною вимірюваною фазою;
- зміна загальної кількості створених платформних потоків;
- використана heap-пам'ять до та після фази і максимум вибірок із періодом 10 мс;
- кількість успішних та помилкових запитів і контрольна сума бізнес-результатів.

Пам'ять обчислюється за формулою `(Runtime.totalMemory() - Runtime.freeMemory()) / (1024.0 * 1024.0)`. Це використана heap-пам'ять JVM у MiB, а не RSS процесу чи пам'ять стеків ОС. Вибірковий максимум може пропустити короткі піки.

`ThreadMXBean` рахує **платформні** потоки JVM, включно з потоками інфраструктури та carrier-потоками, і не рахує віртуальні потоки. Тому метрика не є числом лише працівників сервісу. Всі реалізації запускаються в одній JVM; збережені carrier-потоки, JIT, GC та порядок запуску можуть впливати на порівняння. Це навчальний навантажувальний експеримент, а не JMH-мікробенчмарк чи прогноз продуктивності реального банківського API.

Бенчмарк перевіряє точну відповідність рішень для кожного запиту між трьома підходами, без урахування випадкових `traceId` та часу. За помилок запитів або розбіжностей програма завершується з помилкою.

## Результати та перевірки

Фактичні результати повного запуску та їх аналіз наведено в `results/RESULTS.md`. Машинні вимірювання збережено в `results/benchmark.csv`, повний консольний вивід — у `results/benchmark-console.txt`.

Звіти після тестів:

- `build/reports/tests/test/index.html` — JUnit;
- `build/reports/jacoco/test/html/index.html` — JaCoCo;
- `build/test-results/test/` — XML-результати.

Тести використовують керовані реалізації бюро, перевіряють граничні значення, правило чорного списку, поріг схвалення, паралельність, тип потоків, збої та завершення ресурсів.

Перевірено 30 листопада 2026 року на Oracle JDK 25.0.1: **77 тестів, 0 невдалих, 0 помилок, 0 пропусків**. Команди `build` та `demo` завершилися успішно. У демонстрації всі три реалізації повернули однаковий бал 404 і відхилили ту саму заявку.

## Структура

```text
lab4-financial-scoring/
├── build.gradle
├── settings.gradle
├── gradlew
├── gradle/
│   ├── libs.versions.toml
│   └── wrapper/
├── src/main/java/ua/kpi/comsys/vthreads/
├── src/test/java/ua/kpi/comsys/vthreads/
└── results/
    ├── RESULTS.md
    ├── benchmark.csv
    └── benchmark-console.txt
```

## Документація Java

- [Virtual threads — Java 25](https://docs.oracle.com/en/java/javase/25/core/virtual-threads.html).
- [Executors.newVirtualThreadPerTaskExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Executors.html#newVirtualThreadPerTaskExecutor()).
- [ThreadMXBean — облік платформних потоків](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html).
- [CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html).

Для здачі за умовою потрібне посилання на відкритий GitHub-репозиторій із вмістом цього каталогу та його додавання в Classroom.
