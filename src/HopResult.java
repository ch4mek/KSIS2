import java.net.InetAddress;

/**
 * Data holder for a single traceroute hop result.
 * Contains information about one probe response including
 * hop number, address, hostname, and round-trip time.
 */
public class HopResult {
    
    /** The hop number (TTL value used) */
    private final int hopNumber;
    
    /** The probe number within this hop (1-based) */
    private final int probeNumber;
    
    /** The IP address of the responding hop, or null if timeout */
    private final InetAddress address;
    
    /** The hostname (reverse DNS), or null if not resolved */
    private final String hostname;
    
    /** Round-trip time in nanoseconds, or -1 if timeout */
    private final long rtt;
    
    /** Whether this hop represents the final destination */
    private final boolean isDestination;
    
    /** ICMP type received (for debugging) */
    private final int icmpType;
    
    /** ICMP code received (for debugging) */
    private final int icmpCode;
    
    /**
     * Creates a successful hop result.
     * 
     * @param hopNumber The hop number (TTL)
     * @param probeNumber The probe number within the hop
     * @param address The responding IP address
     * @param hostname The resolved hostname (can be null)
     * @param rtt Round-trip time in milliseconds
     * @param isDestination Whether this is the destination
     * @param icmpType ICMP type received
     * @param icmpCode ICMP code received
     */
    public HopResult(int hopNumber, int probeNumber, InetAddress address, 
                     String hostname, long rtt, boolean isDestination,
                     int icmpType, int icmpCode) {
        this.hopNumber = hopNumber;
        this.probeNumber = probeNumber;
        this.address = address;
        this.hostname = hostname;
        this.rtt = rtt;
        this.isDestination = isDestination;
        this.icmpType = icmpType;
        this.icmpCode = icmpCode;
    }
    
    /**
     * Creates a timeout hop result.
     * 
     * @param hopNumber The hop number (TTL)
     * @param probeNumber The probe number within the hop
     * @return A HopResult representing a timeout
     */
    public static HopResult timeout(int hopNumber, int probeNumber) {
        return new HopResult(hopNumber, probeNumber, null, null, -1, false, -1, -1);
    }
    
    // Getters
    
    public int getHopNumber() {
        return hopNumber;
    }
    
    public int getProbeNumber() {
        return probeNumber;
    }
    
    public InetAddress getAddress() {
        return address;
    }
    
    public String getHostname() {
        return hostname;
    }
    
    public long getRtt() {
        return rtt;
    }
    
    public boolean isDestination() {
        return isDestination;
    }
    
    public int getIcmpType() {
        return icmpType;
    }
    
    public int getIcmpCode() {
        return icmpCode;
    }
    
    /**
     * @return true if this probe timed out
     */
    public boolean isTimeout() {
        return rtt < 0;
    }
    
    /**
     * Formats the RTT as a string for display.
     * 
     * @return RTT in milliseconds with 3 decimal places, or "*" for timeout
     */
    public String formatRtt() {
        if (isTimeout()) {
            return "*";
        }
        return String.format("%.3f ms", rtt / 1_000_000.0);
    }
    
    /**
     * Formats the address for display.
     * 
     * @param resolveDns Whether to show hostname if available
     * @return Formatted address string
     */
    public String formatAddress(boolean resolveDns) {
        if (isTimeout()) {
            return "Request timed out";
        }
        
        String ip = address.getHostAddress();
        
        if (resolveDns && hostname != null && !hostname.equals(ip)) {
            return hostname + " (" + ip + ")";
        }
        
        return ip;
    }
    
    @Override
    public String toString() {
        return String.format("HopResult{hop=%d, probe=%d, address=%s, rtt=%s, dest=%b}",
                hopNumber, probeNumber, 
                address != null ? address.getHostAddress() : "null",
                formatRtt(), isDestination);
    }
}
