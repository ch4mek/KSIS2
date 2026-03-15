import java.net.SocketException;
import java.util.List;

/**
 * Main entry point for the Traceroute utility.
 * Parses command-line arguments and executes the traceroute operation.
 * 
 * Usage: java TracerouteMain [OPTIONS] <destination>
 * 
 * Options:
 *   -n             Disable DNS resolution (show IP addresses only)
 *   -m <max>       Maximum number of hops (default: 30)
 *   -q <num>       Number of probes per hop (default: 3)
 *   -w <ms>        Wait timeout for each probe in ms (default: 3000)
 *   -p <port>      Starting UDP port (default: 33434)
 *   -h, --help     Display help message
 */
public class TracerouteMain {
    
    /**
     * Main entry point.
     * 
     * @param args Command-line arguments
     */
    public static void main(String[] args) {
        // Handle Ctrl+C gracefully
        Thread shutdownHook = new Thread(() -> {
            System.out.println("\nТрассировка прервана.");
        });
        Runtime.getRuntime().addShutdownHook(shutdownHook);
        
        try {
            // Parse command-line arguments
            TracerouteOptions options = TracerouteOptions.parse(args);
            
            // Create and run the traceroute engine
            TracerouteEngine engine = new TracerouteEngine(options);
            
            // Update shutdown hook to also interrupt engine
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
            Thread enhancedShutdownHook = new Thread(() -> {
                engine.interrupt();
                System.out.println("\nТрассировка прервана.");
            });
            Runtime.getRuntime().addShutdownHook(enhancedShutdownHook);
            
            // Execute traceroute
            List<List<HopResult>> results = engine.trace();
            
            // Print completion message
            if (!engine.isInterrupted()) {
                System.out.println("\nТрассировка завершена.");
            }
            
        } catch (IllegalArgumentException e) {
            String message = e.getMessage();
            
            if ("HELP".equals(message)) {
                TracerouteOptions.printUsage();
                System.exit(0);
            } else if ("No arguments provided".equals(message) || 
                       "No target specified".equals(message)) {
                System.err.println("Error: " + message);
                System.err.println();
                TracerouteOptions.printUsage();
                System.exit(1);
            } else {
                System.err.println("Error: " + message);
                System.exit(1);
            }
            
        } catch (SocketException e) {
            System.err.println("Network error: " + e.getMessage());
            System.err.println("Note: This utility may require administrator privileges " +
                             "for raw socket access on some systems.");
            System.exit(2);
            
        } catch (SecurityException e) {
            System.err.println("Security error: " + e.getMessage());
            System.err.println("Note: This utility may require administrator privileges.");
            System.exit(3);
            
        } catch (Exception e) {
            System.err.println("Unexpected error: " + e.getMessage());
            e.printStackTrace();
            System.exit(4);
        }
    }
}
