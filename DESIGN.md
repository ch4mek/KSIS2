# Traceroute Utility Design Document

## Overview

This document describes the design for implementing a traceroute utility in Java using raw socket programming. The implementation will discover and display the network path from the source host to a destination host.

---

## 1. Protocol Selection: ICMP vs UDP

### Chosen Approach: UDP-based Traceroute with ICMP Response Handling

**Justification:**

1. **Windows Compatibility**: On Windows, raw ICMP sockets require administrator privileges and special handling. UDP-based traceroute is more portable and works without elevated privileges in most cases.

2. **Java Limitations**: Java's standard library does not support raw socket creation (including ICMP raw sockets). Using UDP allows us to use Java's built-in `DatagramSocket` class.

3. **Standard Implementation**: The traditional Unix/Linux `traceroute` uses UDP, while Windows `tracert` uses ICMP. Our UDP approach aligns with the Unix standard.

4. **Firewall Traversal**: UDP-based traceroute often traverses firewalls more easily than ICMP probes.

### Protocol Flow

```
┌─────────────────────────────────────────────────────────────────┐
│                    UDP Traceroute Protocol                      │
├─────────────────────────────────────────────────────────────────┤
│  Source → Router1 → Router2 → ... → Destination                 │
│    │        │         │              │                         │
│    │        │         │              │                         │
│    ▼        ▼         ▼              ▼                         │
│  UDP pkt  ICMP      ICMP            ICMP Echo                   │
│  TTL=1    TTL Exp   TTL Exp         Reply                       │
│           (Type 11) (Type 11)       (Type 0)                   │
└─────────────────────────────────────────────────────────────────┘
```

---

## 2. Class Structure and Responsibilities

### Package: `com.ksis.traceroute`

```mermaid
classDiagram
    class TracerouteMain {
        +main(String[] args)
        -parseArgs(String[] args): TracerouteOptions
    }
    
    class TracerouteOptions {
        -target: String
        -maxHops: int
        -probesPerHop: int
        -timeout: long
        -dnsResolution: boolean
        -port: int
    }
    
    class TracerouteEngine {
        -socket: DatagramSocket
        -options: TracerouteOptions
        +trace(): List~HopResult~
        -sendProbe(int ttl, int sequence): void
        -receiveResponse(): HopResult
    }
    
    class PacketBuilder {
        +buildUDPPacket(int ttl, int sequence, int port): byte[]
        +buildICPMPacket(int type, int code, byte[] originalData): byte[]
    }
    
    class PacketParser {
        +parseICMPResponse(byte[] data): IcmpHeader
        +parseIPHeader(byte[] data): IpHeader
    }
    
    class Checksum {
        +calculate(byte[] data): short
    }
    
    class HopResult {
        -hopNumber: int
        -address: InetAddress
        -hostname: String
        -rtt: long
        -probeNumber: int
    }
    
    TracerouteMain --> TracerouteOptions
    TracerouteMain --> TracerouteEngine
    TracerouteEngine --> TracerouteOptions
    TracerouteEngine --> PacketBuilder
    TracerouteEngine --> PacketParser
    TracerouteEngine --> Checksum
    TracerouteEngine --> HopResult
```

### Class Responsibilities

| Class | Responsibility |
|-------|----------------|
| `TracerouteMain` | Entry point, argument parsing, output formatting |
| `TracerouteOptions` | Configuration container for CLI arguments |
| `TracerouteEngine` | Core traceroute logic, socket management, timing |
| `PacketBuilder` | Construct UDP and ICMP packets with proper headers |
| `PacketParser` | Parse received IP and ICMP packets |
| `Checksum` | Calculate Internet checksum (RFC 1071) |
| `HopResult` | Data holder for hop information |

---

## 3. Packet Structure Diagrams

### 3.1 IP Header Structure (20 bytes)

```
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|Ver| IHL |    DSCP   |ECN|         Total Length              |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|        Identification             |Flags|   Fragment Offset |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|  Time to Live   |    Protocol     |      Header Checksum    |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|                    Source IP Address                         |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|                  Destination IP Address                      |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|                    Options (if any)                          |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
```

- **Version (4 bits)**: IPv4 = 4
- **IHL (4 bits)**: Internet Header Length in 32-bit words (min = 5)
- **TTL (8 bits)**: Time To Live - decremented by each router
- **Protocol (8 bits)**: 17 = UDP, 1 = ICMP

### 3.2 UDP Header Structure (8 bytes)

```
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|     Source Port              |       Destination Port        |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|           Length             |        Checksum               |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
```

- **Source Port**: Fixed (e.g., random high port)
- **Destination Port**: Starts at 33434, increments per probe

### 3.3 ICMP Header Structure (8 bytes minimum)

```
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|     Type      |     Code      |        Checksum             |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
|                      Unused / Rest of Header                |
+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
```

**Relevant ICMP Types:**

| Type | Name | Description |
|------|------|-------------|
| 0 | Echo Reply | Destination reached |
| 3 | Destination Unreachable | Host/network unreachable |
| 8 | Echo Request | Our probe packet |
| 11 | Time Exceeded | TTL expired (intermediate hop) |

---

## 4. Algorithm Flow

### 4.1 Main Traceroute Algorithm

```mermaid
flowchart TD
    A[Start: Parse CLI Arguments] --> B{Valid Target?}
    B -->|No| C[Display Usage Error]
    B -->|Yes| D[Resolve Hostname to IP]
    D --> E[Initialize Socket with ICMP Listener]
    E --> F[ttl = 1]
    F --> G{Send Probes for TTL}
    G --> H[For probe = 1 to probesPerHop]
    H --> I[Build UDP Packet with TTL]
    I --> J[Record Start Time]
    J --> K[Send UDP Packet]
    K --> L{Await Response?}
    L -->|Yes| M[Calculate RTT]
    L -->|Timeout| N[Mark as *]
    M --> O{ICMP Type?}
    N --> P[Increment probe]
    O -->|Type 11| Q[Extract Router IP]
    O -->|Type 0| R[Reached Destination]
    O -->|Other| S[Handle Error]
    Q --> T[Display Hop Info]
    R --> U[Display Destination Info]
    S --> V[Continue to next hop]
    T --> W{probe < probesPerHop?}
    U --> X[End Traceroute]
    V --> W
    W -->|Yes| H
    W -->|No| Y{ttl < maxHops?}
    Y -->|Yes| Z[Increment TTL]
    Z --> G
    Y -->|No| X
```

### 4.2 Probe Sending Detail

```
1. Create UDP packet with:
   - TTL = current hop number
   - Source port = random (49152-65535)
   - Destination port = BASE_PORT + sequence
   - Sequence number in payload
   - Timestamp in payload

2. Set socket timeout (e.g., 3000ms)

3. Send packet to destination IP

4. Wait for response:
   - ICMP Time Exceeded (Type 11) → intermediate hop
   - ICMP Echo Reply (Type 0) → destination reached
   - ICMP Destination Unreachable (Type 3) → destination reached
   - Timeout → no response (*)
```

### 4.3 Response Handling

```
1. Receive ICMP packet on raw socket

2. Parse outer IP header to get ICMP payload

3. Parse ICMP header:
   - Extract type and code
   - For Type 11: extract original IP header from ICMP payload
   - From original IP header, extract source address

4. Calculate RTT = current_time - send_time

5. If DNS enabled, perform reverse DNS lookup
```

---

## 5. Checksum Calculation Approach

### Internet Checksum Algorithm (RFC 1071)

```java
/**
 * Calculates the Internet checksum as defined in RFC 1071.
 * 
 * Algorithm:
 * 1. Sum all 16-bit words in the data
 * 2. Add any carry bits back into the sum
 * 3. Take one's complement of the result
 */
public static short calculate(byte[] data) {
    long sum = 0;
    
    // Sum all 16-bit words
    for (int i = 0; i < data.length - 1; i += 2) {
        short word = (short) ((data[i] & 0xFF) | ((data[i + 1] & 0xFF) << 8));
        sum += word & 0xFFFF;  // Treat as unsigned
    }
    
    // Handle odd-length case
    if ((data.length & 1) != 0) {
        sum += (data[data.length - 1] & 0xFF) << 8;
    }
    
    // Add carry bits
    while ((sum >> 16) != 0) {
        sum = (sum & 0xFFFF) + (sum >> 16);
    }
    
    // One's complement
    return (short) (~sum & 0xFFFF);
}
```

### Checksum Calculation Points

| Packet Type | Checksum Field | Included Data |
|-------------|----------------|---------------|
| IP Header | Header Checksum | Entire IP header |
| UDP Header | Checksum | UDP header + data + pseudo-header |
| ICMP Header | Checksum | ICMP header + data |

### Pseudo-header for UDP/ICMP (used in checksum calculation)

```
┌─────────────────────────────────────────┐
│ Source IP Address (4 bytes)             │
├─────────────────────────────────────────┤
│ Destination IP Address (4 bytes)       │
├─────────────────────────────────────────┤
│ Zero (1 byte) | Protocol (1 byte)       │
├─────────────────────────────────────────┤
│ UDP/ICMP Length (2 bytes)               │
├─────────────────────────────────────────┤
│ UDP/ICMP Header and Data                │
└─────────────────────────────────────────┘
```

---

## 6. Command-Line Interface Design

### Usage

```bash
java TracerouteMain [OPTIONS] <destination>

Options:
  -n             Disable DNS resolution (show IP addresses only)
  -m <max>       Maximum number of hops (default: 30)
  -q <num>       Number of probes per hop (default: 3)
  -w <ms>        Wait timeout for each probe (default: 3000)
  -p <port>      Starting UDP port (default: 33434)
  -h, --help     Display this help message

Arguments:
  <destination>  Target host or IP address (required)
```

### Example Output

```
$ java TracerouteMain google.com
traceroute to google.com (142.250.185.206), 30 hops max, 60 byte packets
 1  192.168.1.1 (192.168.1.1)  1.234 ms  1.456 ms  1.089 ms
 2  10.0.0.1 (10.0.0.1)        5.678 ms  5.432 ms  5.901 ms
 3  72.14.215.85 (72.14.215.85)  12.345 ms  11.987 ms  12.123 ms
 4  142.250.185.206 (142.250.185.206)  15.678 ms  15.432 ms  15.901 ms

$ java TracerouteMain -n 8.8.8.8
traceroute to 8.8.8.8 (8.8.8.8), 30 hops max, 60 byte packets
 1  192.168.1.1  2.345 ms  2.123 ms  2.456 ms
 2  * * *
 3  8.8.8.8      10.234 ms  10.123 ms  10.345 ms
```

### Parsing Implementation

```java
public class TracerouteOptions {
    private static final int DEFAULT_MAX_HOPS = 30;
    private static final int DEFAULT_PROBES = 3;
    private static final long DEFAULT_TIMEOUT = 3000;
    private static final int DEFAULT_PORT = 33434;
    
    // Parse arguments and return options object
    public static TracerouteOptions parse(String[] args) { }
    
    // Validate required arguments
    private static void validate(TracerouteOptions options) { }
}
```

---

## 7. Error Handling Strategy

### 7.1 Exception Hierarchy

```mermaid
classDiagram
    class TracerouteException {
        <<abstract>>
        +getMessage(): String
    }
    
    class TargetResolutionException {
        +getTarget(): String
    }
    
    class SocketException {
        +getReason(): String
    }
    
    class PacketConstructionException {
        +getPhase(): String
    }
    
    TracerouteException <|-- TargetResolutionException
    TracerouteException <|-- SocketException
    TracerouteException <|-- PacketConstructionException
```

### 7.2 Error Scenarios and Handling

| Scenario | Cause | Handling |
|----------|-------|----------|
| Unknown host | Invalid hostname | Display error, show usage |
| Network unreachable | No network | Display error, exit gracefully |
| Socket creation failed | Port in use / permissions | Try alternate port, display warning |
| Permission denied | Requires admin (raw sockets) | Display error with instructions |
| Timeout | Firewalls / packet loss | Display `*` for that probe |
| ICMP parse error | Malformed packet | Log warning, continue |
| Destination unreachable | Final hop | Display final hop info, exit |

### 7.3 Timeout Handling

```java
// Each probe has a timeout
socket.setSoTimeout(timeout);

// Catch timeout exception
try {
    response = receivePacket();
} catch (SocketTimeoutException e) {
    // Record timeout as "*"
    recordHop(hopNumber, null, null, TIMEOUT);
}
```

### 7.4 Graceful Shutdown

- Handle `SIGINT` (Ctrl+C) to abort gracefully
- Close sockets properly in finally block
- Display partial results if interrupted

---

## 8. Implementation Notes

### 8.1 Java Raw Socket Limitations

Java's standard library does not support true raw sockets. Options:

1. **Use jpcap library** - Provides packet capture and injection
2. **Use JNI/JNA** - Call native ICMP APIs
3. **UDP-only approach** - Send UDP, but need alternative for receiving ICMP

**Recommended**: Use jpcap or similar library for full functionality on Windows.

### 8.2 Windows-Specific Considerations

- Windows `tracert` uses ICMP Echo Request (Type 8)
- Our UDP approach requires:
  - Sending UDP packets with increasing TTL
  - Receiving ICMP Time Exceeded (Type 11) responses
  - Requires administrator privileges for raw socket access

### 8.3 Port Range

- Default: 33434-33534 (100 ports)
- Ports increment for each probe
- Avoid well-known ports (0-1023)

---

## 9. Testing Strategy

### Unit Tests

- Checksum calculation correctness
- Packet building/parsing
- Option parsing

### Integration Tests

- Local loopback test
- Test against known destinations (e.g., 8.8.8.8)
- Timeout scenarios
- DNS resolution toggle

### Expected Results

| Target | Expected Hops |
|--------|---------------|
| localhost | 1 (127.0.0.1) |
| 8.8.8.8 | 8-12 hops |
| google.com | 10-15 hops |

---

## 10. Summary of Design Decisions

| Decision | Rationale |
|----------|-----------|
| UDP-based traceroute | Better Windows compatibility, works without admin |
| ICMP response handling | Standard behavior for hop discovery |
| 3 probes per hop | Industry standard, provides RTT variance |
| Default 30 max hops | Sufficient for most targets |
| DNS resolution default ON | Better readability for users |
| -n flag for IP only | Explicit control over resolution |
| Timeout 3 seconds | Adequate for most network conditions |