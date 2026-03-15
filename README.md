# MyTraceroute

Утилита трассировки маршрута на Java — аналог системного `tracert`.

## Быстрый старт

```cmd
.\mytracert google.com
```

**Вывод:**
```
Трассировка маршрута к google.com [142.250.130.139]
с максимальным числом прыжков 30:

  1    8 ms    5 ms    7 ms  192.168.4.43
  2       *       *       *     Превышен интервал ожидания для запроса.
  3   35 ms   42 ms   32 ms  10.11.32.94
  ...
 19   50 ms   43 ms   43 ms  142.250.130.139

Трассировка завершена.
```

---

## Как запустить

### Способ 1: Через скрипт (рекомендуется)

```cmd
mytracert [опции] <назначение>
```

### Способ 2: Вручную через Java

```cmd
cd src
java -cp ".;../lib/jna-5.13.0.jar;../lib/jna-platform-5.13.0.jar" TracerouteMain [опции] <назначение>
```

---

## Параметры

| Опция | Описание | По умолчанию |
|-------|----------|--------------|
| `-n` | Включить DNS-разрешение (показывать имена хостов) | Выключено |
| `-m <число>` | Максимальное число прыжков | 30 |
| `-q <число>` | Число проб на каждый прыжок | 3 |
| `-w <мс>` | Таймаут ожидания ответа | 3000 мс |
| `-h` | Показать справку | — |

---

## Примеры использования

```cmd
# Базовая трассировка до сайта
mytracert google.com

# Трассировка до IP-адреса
mytracert 8.8.8.8

# С DNS-разрешением (показывать имена хостов)
mytracert -n google.com

# Быстрая трассировка: максимум 10 прыжков, по 1 пробе
mytracert -m 10 -q 1 google.com

# Короткий таймаут (2 секунды)
mytracert -w 2000 google.com
```

---

## Принцип работы

### Как работает traceroute

Утилита определяет маршрут пакетов от вашего компьютера до цели, используя поле TTL (Time-To-Live) в IP-заголовке.

**Алгоритм:**

1. **TTL=1** — пакет отправляется с TTL=1. Первый маршрутизатор уменьшает TTL до 0, отбрасывает пакет и отправляет обратно ICMP Time Exceeded. Так мы узнаём адрес первого маршрутизатора.

2. **TTL=2** — пакет проходит первый маршрутизатор (TTL становится 1), доходит до второго, где TTL становится 0. Второй маршрутизатор отправляет Time Exceeded.

3. **TTL=3, 4, 5...** — процесс повторяется, пока пакет не достигнет цели.

4. **Цель достигнута** — целевой хост отвечает ICMP Echo Reply вместо Time Exceeded.

```
Ваш ПК ──[TTL=1]──> Роутер 1 ──> TTL=0, ICMP Time Exceeded
Ваш ПК ──[TTL=2]──> Роутер 1 ──> Роутер 2 ──> TTL=0, ICMP Time Exceeded
Ваш ПК ──[TTL=3]──> Роутер 1 ──> Роутер 2 ──> Роутер 3 ──> TTL=0, ICMP Time Exceeded
...
Ваш ПК ──[TTL=N]──> ... ──> Цель ──> ICMP Echo Reply
```

### Типы ICMP-сообщений

| Тип | Название | Что означает |
|-----|----------|--------------|
| 8 | Echo Request | Наш запрос |
| 0 | Echo Reply | Ответ от цели |
| 11 | Time Exceeded | TTL истёк (ответ от промежуточного маршрутизатора) |

---

## Архитектура программы

Программа состоит из 8 классов:

```
┌─────────────────────────────────────────────────────────────┐
│                      TracerouteMain                         │
│              (точка входа, обработка Ctrl+C)                │
└─────────────────────────────┬───────────────────────────────┘
                              │
┌─────────────────────────────▼───────────────────────────────┐
│                    TracerouteOptions                        │
│        (парсинг аргументов, разрешение DNS)                 │
└─────────────────────────────┬───────────────────────────────┘
                              │
┌─────────────────────────────▼───────────────────────────────┐
│                    TracerouteEngine                         │
│   (основной цикл: TTL от 1 до max, отправка проб)          │
└──────────┬──────────────────────────────────┬───────────────┘
           │                                  │
┌──────────▼──────────┐            ┌──────────▼──────────┐
│    WindowsIcmp      │            │   PacketBuilder     │
│ (JNA → iphlpapi.dll)│            │ (создание пакетов)  │
│ IcmpCreateFile()    │            │ ICMP Echo Request   │
│ IcmpSendEcho()      │            └─────────────────────┘
│ IcmpCloseHandle()   │
└─────────────────────┘
           │
┌──────────▼──────────┐            ┌──────────────────────┐
│   PacketParser      │            │      Checksum        │
│ (разбор ответов)    │            │ (RFC 1071)           │
│ IP/ICMP заголовки   │            │ Контрольная сумма    │
└─────────────────────┘            └──────────────────────┘
           │
┌──────────▼──────────┐
│     HopResult       │
│ (результат пробы)   │
│ адрес, RTT, статус  │
└─────────────────────┘
```

### Назначение классов

| Класс | Файл | Назначение |
|-------|------|------------|
| `TracerouteMain` | [`TracerouteMain.java`](src/TracerouteMain.java) | Точка входа, парсинг аргументов, обработка Ctrl+C |
| `TracerouteOptions` | [`TracerouteOptions.java`](src/TracerouteOptions.java) | Хранение настроек, разбор `-n`, `-m`, `-q`, `-w` |
| `TracerouteEngine` | [`TracerouteEngine.java`](src/TracerouteEngine.java) | Основной цикл трассировки, вывод результатов |
| `WindowsIcmp` | [`WindowsIcmp.java`](src/WindowsIcmp.java) | Связь с Windows ICMP API через JNA |
| `PacketBuilder` | [`PacketBuilder.java`](src/PacketBuilder.java) | Формирование ICMP Echo Request пакетов |
| `PacketParser` | [`PacketParser.java`](src/PacketParser.java) | Разбор IP и ICMP заголовков ответов |
| `Checksum` | [`Checksum.java`](src/Checksum.java) | Расчёт Internet Checksum (RFC 1071) |
| `HopResult` | [`HopResult.java`](src/HopResult.java) | Хранение результата одной пробы |

---

## Технические детали

### Windows ICMP API

Программа использует нативные Windows функции через библиотеку JNA:

```java
// Загрузка библиотеки
iphlpapi = Native.load("iphlpapi", Iphlpapi.class);

// Функции API
Pointer IcmpCreateFile();                    // Создать дескриптор
int IcmpSendEcho(handle, addr, data, ...);   // Отправить Echo Request
boolean IcmpCloseHandle(handle);             // Закрыть дескриптор
```

### Контрольная сумма

Рассчитывается по алгоритму RFC 1071:

1. Сложить все 16-битные слова
2. Добавить переносы к сумме
3. Взять обратный код (one's complement)

```java
long sum = 0;
for (int i = 0; i < data.length - 1; i += 2) {
    int word = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
    sum += word;
}
while ((sum >> 16) != 0) {
    sum = (sum & 0xFFFF) + (sum >> 16);
}
return (short) (~sum & 0xFFFF);
```

---

## Структура проекта

```
KSIS2/
├── mytracert.bat              # Скрипт для запуска
├── README.md                  # Этот файл
├── HOW_IT_WORKS.md            # Подробное описание работы
├── DESIGN.md                  # Технический дизайн
├── lib/
│   ├── jna-5.13.0.jar         # Библиотека JNA
│   └── jna-platform-5.13.0.jar
└── src/
    ├── TracerouteMain.java    # Точка входа
    ├── TracerouteEngine.java  # Основная логика
    ├── TracerouteOptions.java # Параметры командной строки
    ├── WindowsIcmp.java       # Windows ICMP API
    ├── PacketBuilder.java     # Создание пакетов
    ├── PacketParser.java      # Парсинг ответов
    ├── Checksum.java          # Контрольная сумма
    └── HopResult.java         # Результат пробы
```

---

## Требования

- **Java 9+** (используется `getHostString()`)
- **Windows** (используется Windows ICMP API)
- **Библиотеки JNA** (уже в папке `lib/`)

---

## Анализ в Wireshark

Для отладки и проверки можно использовать Wireshark:

1. Запустите Wireshark, выберите сетевой интерфейс
2. Установите фильтр: `icmp`
3. Запустите `mytracert google.com`
4. Наблюдайте:
   - ICMP Echo Request с увеличивающимся TTL
   - ICMP Time Exceeded от маршрутизаторов
   - ICMP Echo Reply от цели

Wireshark покажет `Checksum: 0xXXXX [correct]` — это подтверждает корректность расчёта контрольной суммы.

---

## Сравнение с системным tracert

```cmd
# Ваша программа
mytracert google.com

# Системная утилита
tracert google.com
```

Результаты должны быть идентичны: те же маршрутизаторы, те же IP-адреса, похожие времена отклика.
