# Как работает MyTraceroute — Подробное объяснение кода

Этот документ подробно объясняет, как работает каждый компонент программы трассировки маршрута.

---

## Содержание

1. [Общий принцип работы traceroute](#1-общий-принцип-работы-traceroute)
2. [Архитектура программы](#2-архитектура-программы)
3. [Файл TracerouteMain.java — Точка входа](#3-файл-traceroutemainjava--точка-входа)
4. [Файл TracerouteOptions.java — Парсинг аргументов](#4-файл-tracerouteoptionsjava--парсинг-аргументов)
5. [Файл TracerouteEngine.java — Основной движок](#5-файл-tracerouteenginejava--основной-движок)
6. [Файл WindowsIcmp.java — Работа с Windows ICMP API](#6-файл-windowsicmpjava--работа-с-windows-icmp-api)
7. [Файл PacketBuilder.java — Создание пакетов](#7-файл-packetbuilderjava--создание-пакетов)
8. [Файл PacketParser.java — Парсинг ответов](#8-файl-packetparserjava--парсинг-ответов)
9. [Файл Checksum.java — Расчёт контрольной суммы](#9-файл-checksumjava--расчёт-контрольной-суммы)
10. [Файл HopResult.java — Хранение результатов](#10-файл-hopresultjava--хранение-результатов)
11. [Полный поток выполнения](#11-полный-поток-выполнения)

---

## 1. Общий принцип работы traceroute

### Что такое TTL (Time To Live)?

TTL — это поле в заголовке IP-пакета, которое определяет максимальное количество маршрутизаторов, через которые может пройти пакет. Каждый маршрутизатор уменьшает TTL на 1.

```
Отправляем пакет с TTL=1 → Маршрутизатор1 (TTL становится 0) → Отбрасывает и отправляет ICMP Time Exceeded
Отправляем пакет с TTL=2 → Маршрутизатор1 (TTL=1) → Маршрутизатор2 (TTL=0) → Отбрасывает и отправляет ICMP Time Exceeded
Отправляем пакет с TTL=3 → Маршрутизатор1 → Маршрутизатор2 → Маршрутизатор3 → ...
```

### Как работает traceroute:

```
┌─────────┐      TTL=1       ┌────────────┐
│  Ваш ПК │ ──────────────► │Маршрутиз. 1│ ──► TTL=0, отправляет ICMP Time Exceeded
└─────────┘                  └────────────┘

┌─────────┐      TTL=2       ┌────────────┐      TTL=1       ┌────────────┐
│  Ваш ПК │ ──────────────► │Маршрутиз. 1│ ──────────────► │Маршрутиз. 2│ ──► TTL=0
└─────────┘                  └────────────┘                  └────────────┘

...и так далее до достижения цели
```

### Типы ICMP-сообщений:

| Тип | Название | Значение |
|-----|----------|----------|
| 0 | Echo Reply | Пришёл от конечного адресата |
| 8 | Echo Request | Наш запрос |
| 3 | Destination Unreachable | Цель недостижима |
| 11 | Time Exceeded | TTL истёк (ответ от промежуточного маршрутизатора) |

---

## 2. Архитектура программы

```
┌─────────────────────────────────────────────────────────────────────┐
│                         TracerouteMain                              │
│                     (main() — точка входа)                          │
│                     Обрабатывает Ctrl+C, запускает движок           │
└───────────────────────────────┬─────────────────────────────────────┘
                                │
                                ▼
┌─────────────────────────────────────────────────────────────────────┐
│                       TracerouteOptions                             │
│              (парсинг аргументов командной строки)                  │
│   -n, -m, -q, -w, -h → настройка параметров                        │
└───────────────────────────────┬─────────────────────────────────────┘
                                │
                                ▼
┌─────────────────────────────────────────────────────────────────────┐
│                       TracerouteEngine                              │
│                    (основная логика traceroute)                     │
│   Цикл по TTL от 1 до maxHops → отправка проб → сбор результатов   │
└───────────┬─────────────────────────────────────┬───────────────────┘
            │                                     │
            ▼                                     ▼
┌───────────────────────┐             ┌───────────────────────────────┐
│     WindowsIcmp       │             │       PacketBuilder           │
│  (JNA → iphlpapi.dll) │             │   (создание ICMP пакетов)     │
│  IcmpCreateFile()     │             │   buildICMPEchoRequest()      │
│  IcmpSendEcho()       │             │   buildUDPPayload()           │
│  IcmpCloseHandle()    │             └───────────────────────────────┘
└───────────────────────┘
            │
            ▼
┌───────────────────────┐             ┌───────────────────────────────┐
│     PacketParser      │             │         Checksum              │
│  (парсинг ответов)    │             │   (RFC 1071 контрольная сумма)│
│  parseIpHeader()      │             │   calculate()                 │
│  parseIcmpHeader()    │             │   verify()                    │
└───────────────────────┘             └───────────────────────────────┘
            │
            ▼
┌───────────────────────┐
│      HopResult        │
│  (хранение результата │
│   одного прыжка)      │
│  hopNumber, address,  │
│  rtt, isDestination   │
└───────────────────────┘
```

---

## 3. Файл TracerouteMain.java — Точка входа

**Расположение:** [`src/TracerouteMain.java`](src/TracerouteMain.java)

### Назначение:
Это главный класс программы. Он:
1. Обрабатывает нажатие Ctrl+C
2. Парсит аргументы командной строки
3. Создаёт и запускает движок трассировки
4. Выводит сообщение о завершении

### Разбор кода:

```java
public static void main(String[] args) {
    // 1. Создаём "обработчик завершения" для Ctrl+C
    Thread shutdownHook = new Thread(() -> {
        System.out.println("\nТрассировка прервана.");
    });
    Runtime.getRuntime().addShutdownHook(shutdownHook);
```

**Что происходит:**
- `Runtime.getRuntime().addShutdownHook()` регистрирует поток, который выполнится при завершении программы
- Когда пользователь нажимает Ctrl+C, JVM запускает этот поток
- Выводится сообщение "Трассировка прервана."

```java
    try {
        // 2. Парсим аргументы командной строки
        TracerouteOptions options = TracerouteOptions.parse(args);
        
        // 3. Создаём движок трассировки
        TracerouteEngine engine = new TracerouteEngine(options);
```

**Что происходит:**
- `TracerouteOptions.parse(args)` разбирает аргументы типа `-n`, `-m 30`, `google.com`
- Создаётся `TracerouteEngine` с этими настройками

```java
        // 4. Обновляем shutdown hook, чтобы он мог остановить движок
        Runtime.getRuntime().removeShutdownHook(shutdownHook);
        Thread enhancedShutdownHook = new Thread(() -> {
            engine.interrupt();  // Останавливаем движок
            System.out.println("\nТрассировка прервана.");
        });
        Runtime.getRuntime().addShutdownHook(enhancedShutdownHook);
        
        // 5. Запускаем трассировку!
        List<List<HopResult>> results = engine.trace();
        
        // 6. Выводим сообщение о завершении
        if (!engine.isInterrupted()) {
            System.out.println("\nТрассировка завершена.");
        }
```

### Обработка ошибок:

```java
} catch (IllegalArgumentException e) {
    // Ошибка в аргументах
    if ("HELP".equals(message)) {
        TracerouteOptions.printUsage();  // Выводим справку
        System.exit(0);
    } else {
        System.err.println("Error: " + message);
        System.exit(1);
    }
} catch (SocketException e) {
    // Ошибка сети
    System.err.println("Network error: " + e.getMessage());
    System.exit(2);
}
```

---

## 4. Файл TracerouteOptions.java — Парсинг аргументов

**Расположение:** [`src/TracerouteOptions.java`](src/TracerouteOptions.java)

### Назначение:
Хранит все настройки трассировки и парсит аргументы командной строки.

### Поля класса (настройки по умолчанию):

```java
public static final int DEFAULT_MAX_HOPS = 30;        // Максимум 30 прыжков
public static final int DEFAULT_PROBES_PER_HOP = 3;   // 3 пробы на прыжок
public static final long DEFAULT_TIMEOUT_MS = 3000;   // Таймаут 3 секунды
public static final int DEFAULT_PORT = 33434;         // Стартовый UDP порт

private final String target;              // "google.com"
private final InetAddress targetAddress;  // 142.250.130.139
private final int maxHops;                // Максимум прыжков
private final int probesPerHop;           // Проб на прыжок
private final long timeoutMs;             // Таймаут в мс
private final boolean dnsResolution;      // Разрешать DNS?
private final int startingPort;           // Стартовый порт
```

### Метод parse() — разбор аргументов:

```java
public static TracerouteOptions parse(String[] args) {
    // Значения по умолчанию
    String target = null;
    int maxHops = DEFAULT_MAX_HOPS;
    int probesPerHop = DEFAULT_PROBES_PER_HOP;
    long timeoutMs = DEFAULT_TIMEOUT_MS;
    boolean dnsResolution = true;
    
    // Перебираем все аргументы
    for (int i = 0; i < args.length; i++) {
        String arg = args[i];
        
        if (arg.startsWith("-")) {
            switch (arg) {
                case "-n":
                    dnsResolution = false;  // Отключить DNS
                    break;
                case "-m":
                    // Следующий аргумент — число прыжков
                    maxHops = parseInt(args[++i], "max hops", 1, 255);
                    break;
                case "-q":
                    probesPerHop = parseInt(args[++i], "probes per hop", 1, 10);
                    break;
                case "-w":
                    timeoutMs = parseLong(args[++i], "timeout", 100, 60000);
                    break;
                case "-h":
                case "--help":
                    throw new IllegalArgumentException("HELP");
                // ...
            }
        } else {
            // Это не опция — значит, это цель (hostname или IP)
            target = arg;
        }
    }
```

### Валидация чисел:

```java
private static int parseInt(String value, String name, int min, int max) {
    try {
        int result = Integer.parseInt(value);
        if (result < min || result > max) {
            throw new IllegalArgumentException(
                name + " must be between " + min + " and " + max);
        }
        return result;
    } catch (NumberFormatException e) {
        throw new IllegalArgumentException("Invalid " + name + ": " + value);
    }
}
```

**Пример:** `-m 100` → проверяет, что 100 находится в диапазоне [1, 255]

### Разрешение DNS:

```java
// Превращаем "google.com" в IP-адрес
InetAddress targetAddress;
try {
    targetAddress = InetAddress.getByName(target);
} catch (java.net.UnknownHostException e) {
    throw new IllegalArgumentException("Cannot resolve host: " + target);
}
```

---

## 5. Файл TracerouteEngine.java — Основной движок

**Расположение:** [`src/TracerouteEngine.java`](src/TracerouteEngine.java)

### Назначение:
Это "сердце" программы. Выполняет основной цикл трассировки.

### Ключевые поля:

```java
private static final int ICMP_ECHO_REPLY = 0;      // Пришли к цели
private static final int ICMP_TIME_EXCEEDED = 11;  // TTL истёк

private final TracerouteOptions options;   // Настройки
private volatile boolean interrupted = false;  // Флаг прерывания

private WindowsIcmp windowsIcmp;   // Windows ICMP API
private boolean useWindowsIcmp = false;  // Использовать ли его
```

### Инициализация Windows ICMP:

```java
private void initWindowsIcmp() {
    if (WindowsIcmp.isJnaAvailable()) {
        try {
            windowsIcmp = new WindowsIcmp();
            useWindowsIcmp = windowsIcmp.initialize();
            if (useWindowsIcmp) {
                System.out.println("[Debug] Windows ICMP API initialized successfully");
            }
        } catch (Exception e) {
            useWindowsIcmp = false;
        }
    }
}
```

**Что происходит:**
- Проверяем, доступна ли библиотека JNA
- Если да — инициализируем Windows ICMP API
- Это позволяет использовать нативные Windows функции для ICMP

### Главный метод trace():

```java
public List<List<HopResult>> trace() throws SocketException {
    List<List<HopResult>> results = new ArrayList<>();
    InetAddress target = options.getTargetAddress();
    int maxHops = options.getMaxHops();
    int probesPerHop = options.getProbesPerHop();
    
    // Выводим заголовок в стиле Windows tracert
    System.out.printf("Трассировка маршрута к %s [%s]%n",
            options.getTarget(), target.getHostAddress());
    System.out.printf("с максимальным числом прыжков %d:%n%n", maxHops);
    
    boolean reachedDestination = false;
    
    // ГЛАВНЫЙ ЦИКЛ: перебираем TTL от 1 до maxHops
    for (int ttl = 1; ttl <= maxHops && !reachedDestination && !interrupted; ttl++) {
        List<HopResult> hopResults = new ArrayList<>();
        InetAddress hopAddress = null;
        String hopHostname = null;
        
        // Отправляем несколько проб для каждого TTL
        for (int probe = 1; probe <= probesPerHop && !interrupted; probe++) {
            HopResult result;
            
            if (useWindowsIcmp) {
                result = sendWindowsIcmpProbe(ttl, probe, target);
            } else {
                result = sendJavaIcmpProbe(ttl, probe, target);
            }
            
            hopResults.add(result);
            
            // Запоминаем адрес первого ответившего
            if (!result.isTimeout() && hopAddress == null) {
                hopAddress = result.getAddress();
                if (options.isDnsResolution()) {
                    hopHostname = resolveHostname(hopAddress);
                }
            }
            
            // Если достигли цели — выходим
            if (result.isDestination()) {
                reachedDestination = true;
            }
        }
        
        results.add(hopResults);
        printHopResult(ttl, hopResults, hopAddress, hopHostname);
        
        // Небольшая пауза между прыжками
        if (!reachedDestination && ttl < maxHops) {
            Thread.sleep(100);
        }
    }
    
    return results;
}
```

### Отправка пробы через Windows ICMP API:

```java
private HopResult sendWindowsIcmpProbe(int ttl, int probeNumber, InetAddress target) {
    long startTime = System.nanoTime();  // Засекаем время
    
    try {
        // Отправляем ICMP Echo с заданным TTL
        WindowsIcmp.IcmpResult result = windowsIcmp.sendEcho(
            target, ttl, (int) options.getTimeoutMs(), null);
        
        if (result.success && result.responder != null) {
            boolean isDestination = result.isDestination();
            return new HopResult(ttl, probeNumber, result.responder, null,
                                result.rttMillis * 1_000_000L,
                                isDestination, result.getIcmpType(), 0);
        } else if (result.isTimeout()) {
            return HopResult.timeout(ttl, probeNumber);
        }
    } catch (Exception e) {
        // Игнорируем — вернём timeout
    }
    
    return HopResult.timeout(ttl, probeNumber);
}
```

### Вывод результата в формате Windows tracert:

```java
private void printHopResult(int hopNumber, List<HopResult> results,
                            InetAddress hopAddress, String hopHostname) {
    StringBuilder sb = new StringBuilder();
    sb.append(String.format("%3d", hopNumber));  // Номер прыжка
    
    if (hopAddress == null) {
        // Все пробы завершились таймаутом
        for (int i = 0; i < results.size(); i++) {
            sb.append(String.format("%8s", "*"));
        }
        sb.append("     Превышен интервал ожидания для запроса.");
    } else {
        // Выводим RTT для каждой пробы
        for (HopResult result : results) {
            if (result.isTimeout()) {
                sb.append(String.format("%8s", "*"));
            } else {
                long rttMillis = result.getRtt() / 1_000_000;
                sb.append(String.format("%5d ms", rttMillis));
            }
        }
        
        // Выводим адрес
        String ip = hopAddress.getHostAddress();
        sb.append("  ");
        if (options.isDnsResolution() && hopHostname != null && !hopHostname.equals(ip)) {
            sb.append(hopHostname).append(" [").append(ip).append("]");
        } else {
            sb.append(ip);
        }
    }
    
    System.out.println(sb);
}
```

**Пример вывода:**
```
  1    8 ms    5 ms    7 ms  192.168.4.43
  2       *       *       *     Превышен интервал ожидания для запроса.
  3   35 ms   42 ms   32 ms  router.provider.net [10.11.32.94]
```

---

## 6. Файл WindowsIcmp.java — Работа с Windows ICMP API

**Расположение:** [`src/WindowsIcmp.java`](src/WindowsIcmp.java)

### Назначение:
Связывает Java с нативными Windows функциями через JNA (Java Native Access).

### JNA-интерфейс для Windows DLL:

```java
public interface Iphlpapi extends Library {
    // Открывает дескриптор для ICMP-операций
    Pointer IcmpCreateFile();
    
    // Закрывает дескриптор
    boolean IcmpCloseHandle(Pointer handle);
    
    // Отправляет ICMP Echo Request
    int IcmpSendEcho(
        Pointer handle,           // Дескриптор от IcmpCreateFile
        int destinationAddress,   // IP-адрес цели
        byte[] requestData,       // Данные для отправки
        short requestSize,        // Размер данных
        IP_OPTION_INFORMATION requestOptions,  // Опции (включая TTL!)
        Pointer replyBuffer,      // Буфер для ответа
        int replySize,            // Размер буфера
        int timeoutMs,            // Таймаут
        Pointer replyOverlapped   // NULL
    );
}
```

### Структура для IP-опций (включая TTL):

```java
@Structure.FieldOrder({"ttl", "tos", "flags", "optionsSize", "optionsData"})
public static class IP_OPTION_INFORMATION extends Structure {
    public byte ttl;        // Time To Live — ЭТО КЛЮЧЕВОЙ ПАРАМЕТР!
    public byte tos;        // Type of Service
    public byte flags;      // Флаги IP
    public byte optionsSize;
    public Pointer optionsData;
    
    public IP_OPTION_INFORMATION(int ttl) {
        this.ttl = (byte) ttl;  // Устанавливаем TTL
        this.tos = 0;
        this.flags = 0;
        this.optionsSize = 0;
        this.optionsData = null;
    }
}
```

### Структура ответа ICMP:

```java
@Structure.FieldOrder({"address", "status", "roundTripTime", 
                       "dataSize", "reserved", "dataPointer", 
                       "ttl", "tos", "flags", "optionsSize", "optionsData"})
public static class ICMP_ECHO_REPLY extends Structure {
    public int address;         // IP ответившего (в network byte order)
    public int status;          // Код статуса (IP_SUCCESS, IP_TTL_EXPIRED_TRANSIT, ...)
    public int roundTripTime;   // RTT в миллисекундах
    public short dataSize;
    public short reserved;
    public Pointer dataPointer;
    public byte ttl;
    public byte tos;
    public byte flags;
    public byte optionsSize;
    public Pointer optionsData;
}
```

### Коды статусов:

```java
public static final int IP_SUCCESS = 0;              // Успех — достигли цели
public static final int IP_REQ_TIMED_OUT = 11010;    // Таймаут
public static final int IP_TTL_EXPIRED_TRANSIT = 11013;  // TTL истёк — ответ от маршрутизатора
```

### Инициализация:

```java
public boolean initialize() {
    try {
        // Загружаем Windows библиотеку iphlpapi.dll
        iphlpapi = Native.load("iphlpapi", Iphlpapi.class);
        
        // Создаём дескриптор для ICMP-операций
        icmpHandle = iphlpapi.IcmpCreateFile();
        
        if (icmpHandle == null || icmpHandle.equals(Pointer.NULL)) {
            return false;
        }
        
        initialized = true;
        return true;
    } catch (UnsatisfiedLinkError e) {
        return false;
    }
}
```

### Отправка ICMP Echo:

```java
public IcmpResult sendEcho(InetAddress destination, int ttl, int timeoutMs, byte[] data) {
    // Подготавливаем данные
    byte[] requestData = data != null ? data : new byte[32];
    
    // Конвертируем IP-адрес в network byte order (little-endian для Windows)
    byte[] addrBytes = destination.getAddress();
    int destAddr = ((addrBytes[0] & 0xFF)) |
                  ((addrBytes[1] & 0xFF) << 8) |
                  ((addrBytes[2] & 0xFF) << 16) |
                  ((addrBytes[3] & 0xFF) << 24);
    
    // Создаём опции с TTL
    IP_OPTION_INFORMATION options = new IP_OPTION_INFORMATION(ttl);
    
    // Готовим буфер для ответа
    int replySize = 256 + requestData.length;
    Memory replyBuffer = new Memory(replySize);
    
    // ОТПРАВЛЯЕМ ICMP ECHO!
    int replyCount = iphlpapi.IcmpSendEcho(
        icmpHandle,
        destAddr,
        requestData,
        (short) requestData.length,
        options,     // TTL передаётся здесь!
        replyBuffer,
        replySize,
        timeoutMs,
        null
    );
    
    if (replyCount > 0) {
        // Парсим ответ
        ICMP_ECHO_REPLY reply = new ICMP_ECHO_REPLY(replyBuffer);
        reply.read();
        
        // Извлекаем IP ответившего
        int responderAddr = reply.address;
        byte[] responderBytes = new byte[4];
        responderBytes[0] = (byte) (responderAddr & 0xFF);
        responderBytes[1] = (byte) ((responderAddr >> 8) & 0xFF);
        responderBytes[2] = (byte) ((responderAddr >> 16) & 0xFF);
        responderBytes[3] = (byte) ((responderAddr >> 24) & 0xFF);
        
        InetAddress responder = InetAddress.getByAddress(responderBytes);
        
        return new IcmpResult(
            true,
            responder,
            reply.status,
            reply.roundTripTime,
            reply.ttl & 0xFF,
            null
        );
    }
    
    // Таймаут
    return new IcmpResult(false, null, IP_REQ_TIMED_OUT, timeoutMs, ttl, null);
}
```

---

## 7. Файл PacketBuilder.java — Создание пакетов

**Расположение:** [`src/PacketBuilder.java`](src/PacketBuilder.java)

### Назначение:
Создаёт ICMP и UDP пакеты для отправки.

### Создание ICMP Echo Request:

```java
public static byte[] buildICMPEchoRequest(int identifier, int sequence, byte[] payload) {
    int icmpLength = 8 + (payload != null ? payload.length : 0);
    byte[] packet = new byte[icmpLength];
    
    // ICMP Header (8 байт)
    packet[0] = (byte) ICMP_ECHO_REQUEST;  // Type = 8
    packet[1] = 0;                          // Code = 0
    packet[2] = 0;                          // Checksum high (вычисляется позже)
    packet[3] = 0;                          // Checksum low
    
    // Identifier (2 байта, big-endian)
    packet[4] = (byte) ((identifier >> 8) & 0xFF);
    packet[5] = (byte) (identifier & 0xFF);
    
    // Sequence (2 байта, big-endian)
    packet[6] = (byte) ((sequence >> 8) & 0xFF);
    packet[7] = (byte) (sequence & 0xFF);
    
    // Добавляем payload
    if (payload != null && payload.length > 0) {
        System.arraycopy(payload, 0, packet, 8, payload.length);
    }
    
    // Вычисляем контрольную сумму
    short checksum = Checksum.calculate(packet);
    packet[2] = (byte) ((checksum >> 8) & 0xFF);
    packet[3] = (byte) (checksum & 0xFF);
    
    return packet;
}
```

### Структура ICMP Echo Request:

```
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|     Type (8)  |     Code (0)  |          Checksum             |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|           Identifier          |        Sequence Number        |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|                             Payload...                        |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
```

### Создание UDP payload:

```java
public static byte[] buildUDPPayload(int sequence, long timestamp) {
    ByteBuffer buffer = ByteBuffer.allocate(12);
    buffer.putInt(sequence);      // Sequence (4 байта)
    buffer.putLong(timestamp);    // Timestamp (8 байт)
    return buffer.array();
}
```

---

## 8. Файл PacketParser.java — Парсинг ответов

**Расположение:** [`src/PacketParser.java`](src/PacketParser.java)

### Назначение:
Разбирает полученные IP и ICMP пакеты.

### Структура IP-заголовка:

```
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|Version|  IHL  |    TOS       |          Total Length          |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|         Identification        |Flags|     Fragment Offset     |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|  TTL  | Protocol|         Header Checksum                     |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|                       Source Address                          |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|                    Destination Address                        |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
```

### Парсинг IP-заголовка:

```java
public static IpHeader parseIpHeader(byte[] data) {
    // Версия и длина заголовка (первый байт)
    int versionIhl = data[0] & 0xFF;
    int version = (versionIhl >> 4) & 0x0F;    // Старшие 4 бита
    int headerLength = (versionIhl & 0x0F) * 4; // Младшие 4 бита * 4
    
    if (version != 4) {
        return null;  // Поддерживаем только IPv4
    }
    
    // Общая длина пакета (байты 2-3)
    int totalLength = ((data[2] & 0xFF) << 8) | (data[3] & 0xFF);
    
    // TTL (байт 8)
    int ttl = data[8] & 0xFF;
    
    // Протокол (байт 9) — 1=ICMP, 17=UDP
    int protocol = data[9] & 0xFF;
    
    // Source IP (байты 12-15)
    byte[] srcAddr = new byte[4];
    System.arraycopy(data, 12, srcAddr, 0, 4);
    InetAddress sourceAddress = InetAddress.getByAddress(srcAddr);
    
    // Destination IP (байты 16-19)
    byte[] dstAddr = new byte[4];
    System.arraycopy(data, 16, dstAddr, 0, 4);
    InetAddress destAddress = InetAddress.getByAddress(dstAddr);
    
    return new IpHeader(version, headerLength, totalLength, ttl, 
                       protocol, sourceAddress, destAddress);
}
```

### Парсинг ICMP-заголовка:

```java
public static IcmpHeader parseIcmpHeader(byte[] data, int offset) {
    // Type (байт 0 после IP-заголовка)
    int type = data[offset + 0] & 0xFF;
    
    // Code (байт 1)
    int code = data[offset + 1] & 0xFF;
    
    // Checksum (байты 2-3)
    int checksum = ((data[offset + 2] & 0xFF) << 8) | 
                   (data[offset + 3] & 0xFF);
    
    // Payload (остальные байты)
    int payloadLen = data.length - offset - 8;
    byte[] payload = new byte[payloadLen];
    System.arraycopy(data, offset + 8, payload, 0, payloadLen);
    
    // Для Time Exceeded и Destination Unreachable — парсим оригинальный IP
    IpHeader originalIpHeader = null;
    if ((type == ICMP_TIME_EXCEEDED || type == ICMP_DEST_UNREACHABLE) && 
        payload.length >= 20) {
        originalIpHeader = parseIpHeader(payload);
    }
    
    return new IcmpHeader(type, code, checksum, payload, originalIpHeader);
}
```

---

## 9. Файл Checksum.java — Расчёт контрольной суммы

**Расположение:** [`src/Checksum.java`](src/Checksum.java)

### Назначение:
Вычисляет Internet Checksum по алгоритму RFC 1071.

### Алгоритм RFC 1071:

1. Сложить все 16-битные слова
2. Добавить перенос (carry) к сумме
3. Взять обратный код (one's complement)

### Реализация:

```java
public static short calculate(byte[] data) {
    long sum = 0;
    
    // 1. Складываем все 16-битные слова (big-endian)
    for (int i = 0; i < data.length - 1; i += 2) {
        int word = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
        sum += word;
    }
    
    // 2. Если нечётная длина — добавляем последний байт с нулём
    if ((data.length & 1) != 0) {
        sum += (data[data.length - 1] & 0xFF) << 8;
    }
    
    // 3. Сворачиваем 32-битную сумму в 16 бит (добавляем переносы)
    while ((sum >> 16) != 0) {
        sum = (sum & 0xFFFF) + (sum >> 16);
    }
    
    // 4. Берём обратный код
    return (short) (~sum & 0xFFFF);
}
```

### Проверка контрольной суммы:

```java
public static boolean verify(byte[] data) {
    // Если контрольная сумма правильная, результат будет 0
    return calculate(data) == 0;
}
```

**Почему это работает:** При вычислении checksum поле checksum устанавливается в 0. Затем checksum включается в пакет. При проверке сумма всех слов (включая checksum) должна быть 0xFFFF, обратный код которого — 0.

---

## 10. Файл HopResult.java — Хранение результатов

**Расположение:** [`src/HopResult.java`](src/HopResult.java)

### Назначение:
Хранит результат одной пробы (одного запроса).

### Поля:

```java
public class HopResult {
    private final int hopNumber;      // Номер прыжка (TTL)
    private final int probeNumber;    // Номер пробы (1, 2, 3...)
    private final InetAddress address; // IP ответившего (null если таймаут)
    private final String hostname;     // Разрешённое имя хоста
    private final long rtt;            // Round-trip time в наносекундах
    private final boolean isDestination; // Это конечная цель?
    private final int icmpType;        // Тип ICMP-ответа
    private final int icmpCode;        // Код ICMP-ответа
}
```

### Создание результата таймаута:

```java
public static HopResult timeout(int hopNumber, int probeNumber) {
    return new HopResult(hopNumber, probeNumber, null, null, -1, false, -1, -1);
}
```

### Проверка на таймаут:

```java
public boolean isTimeout() {
    return address == null;
}
```

### Форматирование RTT:

```java
public String formatRtt() {
    if (isTimeout()) {
        return "*";
    }
    return String.format("%.3f ms", rtt / 1_000_000.0);
}
```

---

## 11. Полный поток выполнения

### Диаграмма последовательности:

```
Пользователь                TracerouteMain           TracerouteEngine              WindowsIcmp
    │                            │                          │                            │
    │  .\mytracert google.com    │                          │                            │
    │ ─────────────────────────► │                          │                            │
    │                            │                          │                            │
    │                            │  parse(args)             │                            │
    │                            │ ───────────────────────► │                            │
    │                            │                          │                            │
    │                            │                    initWindowsIcmp()                  │
    │                            │                          │ ─────────────────────────► │
    │                            │                          │                            │
    │                            │                          │    IcmpCreateFile()        │
    │                            │                          │ ◄───────────────────────── │
    │                            │                          │                            │
    │                            │  trace()                 │                            │
    │                            │ ───────────────────────► │                            │
    │                            │                          │                            │
    │                            │                          │  ┌─────────────────────┐   │
    │                            │                          │  │ for ttl = 1 to 30:  │   │
    │                            │                          │  │   for probe = 1 to 3:│   │
    │                            │                          │  │                      │   │
    │                            │                          │  │     sendEcho(ttl)    │   │
    │                            │                          │  │ ─────────────────► │   │
    │                            │                          │  │                    │   │
    │                            │                          │  │   IcmpSendEcho()   │   │
    │                            │                          │  │ ──────────────────►│   │
    │                            │                          │  │                    │   │
    │                            │                          │  │   ICMP Reply       │   │
    │                            │                          │  │ ◄──────────────────│   │
    │                            │                          │  │                    │   │
    │                            │                          │  │   HopResult        │   │
    │                            │                          │  │ ◄───────────────── │   │
    │                            │                          │  │                      │   │
    │  "  1    8 ms   5 ms..."   │                          │  └─────────────────────┘   │
    │ ◄───────────────────────── │ ◄─────────────────────── │                            │
    │                            │                          │                            │
    │  "Трассировка завершена"   │                          │                            │
    │ ◄───────────────────────── │                          │                            │
    │                            │                          │                            │
```

### Пошаговое выполнение:

1. **Запуск:** Пользователь вводит `.\mytracert google.com`

2. **Парсинг аргументов:** `TracerouteOptions.parse()` разбирает:
   - Цель: "google.com"
   - Разрешает DNS → 142.250.130.139
   - Устанавливает значения по умолчанию

3. **Инициализация:** `TracerouteEngine` инициализирует Windows ICMP API

4. **Главный цикл:**
   ```
   for ttl = 1 to 30:
       for probe = 1 to 3:
           Отправить ICMP Echo с TTL
           Засечь время ответа
           Определить тип ответа (Echo Reply или Time Exceeded)
       
       Вывести строку результата
       
       Если достигли цели — выйти
   ```

5. **Каждая проба:**
   - Создаётся ICMP Echo Request
   - Устанавливается TTL
   - Отправляется через `IcmpSendEcho()`
   - Измеряется RTT
   - Определяется, кто ответил (маршрутизатор или цель)

6. **Вывод:** Форматируется в стиле Windows tracert

7. **Завершение:** Закрывается ICMP handle, выводится сообщение

---

## Ключевые моменты

### Почему используется Windows ICMP API?

Java не предоставляет прямого доступа к манипуляции TTL. Метод `InetAddress.isReachable()` не позволяет:
1. Установить произвольный TTL
2. Узнать, кто именно ответил (промежуточный маршрутизатор)
3. Различить типы ICMP-ответов

Windows ICMP API (`iphlpapi.dll`) предоставляет полный контроль:
- `IcmpSendEcho()` принимает структуру `IP_OPTION_INFORMATION` с полем `ttl`
- Возвращает полную информацию об ответе, включая IP ответившего

### Почему 3 пробы на прыжок?

Это стандарт traceroute. Позволяет:
1. Увидеть вариативность задержек
2. Обнаружить нестабильные маршруты
3. Увеличить шанс получить ответ от маршрутизатора

### Что означает `*` в выводе?

Маршрутизатор не ответил за время таймаута. Причины:
1. Маршрутизатор не отправляет ICMP Time Exceeded
2. Пакет потерян
3. ICMP заблокирован файрволом
4. Маршрутизатор перегружен

---

## Заключение

Эта программа демонстрирует:
1. **Сетевое программирование** — работа с ICMP протоколом
2. **JNI/JNA** — вызов нативных функций Windows из Java
3. **Парсинг бинарных данных** — разбор IP и ICMP заголовков
4. **Алгоритмы** — расчёт контрольной суммы RFC 1071
5. **CLI** — обработка аргументов командной строки
