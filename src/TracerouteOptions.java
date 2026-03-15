import java.net.InetAddress;

/**
 * Configuration container for traceroute options.
 * Parses and validates command-line arguments.
 */
public class TracerouteOptions {
    
    // Default values
    public static final int DEFAULT_MAX_HOPS = 30;
    public static final int DEFAULT_PROBES_PER_HOP = 3;
    public static final long DEFAULT_TIMEOUT_MS = 3000;
    public static final int DEFAULT_PORT = 33434;
    
    // Configuration fields
    private final String target;
    private final InetAddress targetAddress;
    private final int maxHops;
    private final int probesPerHop;
    private final long timeoutMs;
    private final boolean dnsResolution;
    private final int startingPort;
    
    /**
     * Private constructor - use parse() to create instances.
     */
    private TracerouteOptions(String target, InetAddress targetAddress,
                              int maxHops, int probesPerHop, long timeoutMs,
                              boolean dnsResolution, int startingPort) {
        this.target = target;
        this.targetAddress = targetAddress;
        this.maxHops = maxHops;
        this.probesPerHop = probesPerHop;
        this.timeoutMs = timeoutMs;
        this.dnsResolution = dnsResolution;
        this.startingPort = startingPort;
    }
    
    /**
     * Parses command-line arguments and creates a TracerouteOptions instance.
     * 
     * @param args Command-line arguments
     * @return Parsed options
     * @throws IllegalArgumentException if arguments are invalid
     */
    public static TracerouteOptions parse(String[] args) {
        if (args == null || args.length == 0) {
            throw new IllegalArgumentException("No arguments provided");
        }
        
        String target = null;
        int maxHops = DEFAULT_MAX_HOPS;
        int probesPerHop = DEFAULT_PROBES_PER_HOP;
        long timeoutMs = DEFAULT_TIMEOUT_MS;
        boolean dnsResolution = false;
        int startingPort = DEFAULT_PORT;
        
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            
            if (arg.startsWith("-")) {
                switch (arg) {
                    case "-n":
                        dnsResolution = true;
                        break;
                    case "-m":
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("-m requires a value");
                        }
                        maxHops = parseInt(args[++i], "max hops", 1, 255);
                        break;
                    case "-q":
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("-q requires a value");
                        }
                        probesPerHop = parseInt(args[++i], "probes per hop", 1, 10);
                        break;
                    case "-w":
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("-w requires a value");
                        }
                        timeoutMs = parseLong(args[++i], "timeout", 100, 60000);
                        break;
                    case "-p":
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("-p requires a value");
                        }
                        startingPort = parseInt(args[++i], "port", 1024, 65535);
                        break;
                    case "-h":
                    case "--help":
                        throw new IllegalArgumentException("HELP");
                    default:
                        throw new IllegalArgumentException("Unknown option: " + arg);
                }
            } else {
                if (target == null) {
                    target = arg;
                } else {
                    throw new IllegalArgumentException("Multiple targets specified");
                }
            }
        }
        
        if (target == null) {
            throw new IllegalArgumentException("No target specified");
        }
        
        // Resolve target to IP address
        InetAddress targetAddress;
        try {
            targetAddress = InetAddress.getByName(target);
        } catch (java.net.UnknownHostException e) {
            throw new IllegalArgumentException("Cannot resolve host: " + target);
        }
        
        return new TracerouteOptions(target, targetAddress, maxHops, probesPerHop,
                                     timeoutMs, dnsResolution, startingPort);
    }
    
    /**
     * Parses an integer argument with validation.
     */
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
    
    /**
     * Parses a long argument with validation.
     */
    private static long parseLong(String value, String name, long min, long max) {
        try {
            long result = Long.parseLong(value);
            if (result < min || result > max) {
                throw new IllegalArgumentException(
                    name + " must be between " + min + " and " + max);
            }
            return result;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid " + name + ": " + value);
        }
    }
    
    /**
     * Prints usage information to stdout.
     */
    public static void printUsage() {
        System.out.println("Использование: mytracert [ОПЦИИ] <назначение>");
        System.out.println();
        System.out.println("Опции:");
        System.out.println("  -n             Включить разрешение DNS (показывать имена хостов)");
        System.out.println("  -m <макс>      Максимальное число прыжков (по умолчанию: " + DEFAULT_MAX_HOPS + ")");
        System.out.println("  -q <число>     Число проб на прыжок (по умолчанию: " + DEFAULT_PROBES_PER_HOP + ")");
        System.out.println("  -w <мс>        Таймаут ожидания в миллисекундах (по умолчанию: " + DEFAULT_TIMEOUT_MS + ")");
        System.out.println("  -p <порт>      Начальный UDP-порт (по умолчанию: " + DEFAULT_PORT + ")");
        System.out.println("  -h, --help     Показать эту справку");
        System.out.println();
        System.out.println("Аргументы:");
        System.out.println("  <назначение>   Целевой хост или IP-адрес (обязательно)");
        System.out.println();
        System.out.println("Примеры:");
        System.out.println("  mytracert google.com");
        System.out.println("  mytracert -n 8.8.8.8");
        System.out.println("  mytracert -m 20 -q 5 example.com");
    }
    
    // Getters
    
    public String getTarget() {
        return target;
    }
    
    public InetAddress getTargetAddress() {
        return targetAddress;
    }
    
    public int getMaxHops() {
        return maxHops;
    }
    
    public int getProbesPerHop() {
        return probesPerHop;
    }
    
    public long getTimeoutMs() {
        return timeoutMs;
    }
    
    public boolean isDnsResolution() {
        return dnsResolution;
    }
    
    public int getStartingPort() {
        return startingPort;
    }
    
    @Override
    public String toString() {
        return String.format("TracerouteOptions{target='%s', maxHops=%d, probesPerHop=%d, " +
                           "timeoutMs=%d, dnsResolution=%b, startingPort=%d}",
                target, maxHops, probesPerHop, timeoutMs, dnsResolution, startingPort);
    }
}
