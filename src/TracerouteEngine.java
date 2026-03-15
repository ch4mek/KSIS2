import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.List;

/**
 * Core traceroute engine that performs the actual route tracing.
 * 
 * This implementation uses ICMP Echo-based traceroute (like Windows tracert):
 * - Sends ICMP Echo Request packets with increasing TTL
 * - Listens for ICMP Echo Reply (Type 0) from destination
 * - Listens for ICMP Time Exceeded (Type 11) from intermediate routers
 * 
 * Multiple strategies are used for cross-platform compatibility:
 * 1. Windows ICMP API via JNA (best for Windows)
 * 2. InetAddress.isReachable() with TTL (limited intermediate hop detection)
 * 3. UDP probes with TTL (fallback)
 */
public class TracerouteEngine {
    
    private static final int ICMP_ECHO_REPLY = 0;
    private static final int ICMP_TIME_EXCEEDED = 11;
    private static final int ICMP_DEST_UNREACHABLE = 3;
    
    private final TracerouteOptions options;
    private volatile boolean interrupted = false;
    
    // Windows ICMP implementation (optional)
    private WindowsIcmp windowsIcmp;
    private boolean useWindowsIcmp = false;
    
    public TracerouteEngine(TracerouteOptions options) {
        this.options = options;
        initWindowsIcmp();
    }
    
    /**
     * Initialize Windows ICMP API if available.
     */
    private void initWindowsIcmp() {
        if (WindowsIcmp.isJnaAvailable()) {
            try {
                windowsIcmp = new WindowsIcmp();
                useWindowsIcmp = windowsIcmp.initialize();
                if (useWindowsIcmp) {
                    System.out.println("[Debug] Windows ICMP API initialized successfully");
                }
            } catch (Exception e) {
                System.out.println("[Debug] Windows ICMP API initialization failed: " + e.getMessage());
                useWindowsIcmp = false;
            }
        }
    }
    
    /**
     * Performs the traceroute operation.
     * 
     * @return List of HopResults for all completed hops
     * @throws SocketException if socket creation fails
     */
    public List<List<HopResult>> trace() throws SocketException {
        List<List<HopResult>> results = new ArrayList<>();
        InetAddress target = options.getTargetAddress();
        int maxHops = options.getMaxHops();
        int probesPerHop = options.getProbesPerHop();
        
        // Print Windows tracert-style header
        System.out.printf("Трассировка маршрута к %s [%s]%n",
                options.getTarget(), target.getHostAddress());
        System.out.printf("с максимальным числом прыжков %d:%n%n", maxHops);
        
        boolean reachedDestination = false;
        
        for (int ttl = 1; ttl <= maxHops && !reachedDestination && !interrupted; ttl++) {
            List<HopResult> hopResults = new ArrayList<>();
            InetAddress hopAddress = null;
            String hopHostname = null;
            
            for (int probe = 1; probe <= probesPerHop && !interrupted; probe++) {
                HopResult result;
                
                if (useWindowsIcmp) {
                    result = sendWindowsIcmpProbe(ttl, probe, target);
                } else {
                    result = sendJavaIcmpProbe(ttl, probe, target);
                }
                
                hopResults.add(result);
                
                if (!result.isTimeout() && hopAddress == null) {
                    hopAddress = result.getAddress();
                    if (options.isDnsResolution()) {
                        hopHostname = resolveHostname(hopAddress);
                    }
                }
                
                if (result.isDestination()) {
                    reachedDestination = true;
                }
            }
            
            results.add(hopResults);
            printHopResult(ttl, hopResults, hopAddress, hopHostname);
            
            // Small delay between hops to avoid flooding
            if (!reachedDestination && ttl < maxHops) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        
        // Cleanup
        if (windowsIcmp != null) {
            windowsIcmp.close();
        }
        
        return results;
    }
    
    /**
     * Sends a probe using Windows ICMP API.
     * This provides full tracert-like functionality including intermediate hop detection.
     */
    private HopResult sendWindowsIcmpProbe(int ttl, int probeNumber, InetAddress target) {
        long startTime = System.nanoTime();
        
        try {
            WindowsIcmp.IcmpResult result = windowsIcmp.sendEcho(
                target, ttl, (int) options.getTimeoutMs(), null);
            
            long rttNanos = System.nanoTime() - startTime;
            
            if (result.success && result.responder != null) {
                boolean isDestination = result.isDestination();
                return new HopResult(ttl, probeNumber, result.responder, null,
                                    result.rttMillis * 1_000_000L, // Convert ms to nanos
                                    isDestination, result.getIcmpType(), 0);
            } else if (result.isTimeout()) {
                return HopResult.timeout(ttl, probeNumber);
            }
            
        } catch (Exception e) {
            // Fall through to timeout
        }
        
        return HopResult.timeout(ttl, probeNumber);
    }
    
    /**
     * Sends a probe using Java's built-in ICMP support.
     * Uses InetAddress.isReachable() with TTL for destination detection.
     * For intermediate hops, tries UDP probes.
     */
    private HopResult sendJavaIcmpProbe(int ttl, int probeNumber, InetAddress target) {
        long startTime = System.nanoTime();
        
        // Strategy 1: Use InetAddress.isReachable with TTL
        // This sends ICMP Echo with the specified TTL
        // Note: On Windows, this may not report intermediate hops correctly
        try {
            // isReachable with TTL sends ICMP Echo Request
            // If TTL expires, we should get a Time Exceeded from the router
            // However, Java doesn't expose which router responded
            boolean reachable = target.isReachable(null, ttl, (int) options.getTimeoutMs());
            
            if (reachable) {
                long rttNanos = System.nanoTime() - startTime;
                // If reachable at this TTL, we've reached the destination
                return new HopResult(ttl, probeNumber, target, null, rttNanos, 
                                    true, ICMP_ECHO_REPLY, 0);
            }
            
            // Strategy 2: Try UDP probe to detect intermediate hop
            // Some systems will send ICMP Time Exceeded back
            HopResult udpResult = sendUdpProbeWithTtl(ttl, probeNumber, target, startTime);
            if (!udpResult.isTimeout()) {
                return udpResult;
            }
            
            // Strategy 3: Try to detect if we're at the destination using different method
            // Ping with TTL=255 to see if destination is reachable at all
            if (ttl >= options.getMaxHops() - 5) {
                // Near the end, try a direct ping
                boolean directReachable = target.isReachable((int) options.getTimeoutMs());
                if (directReachable) {
                    long rttNanos = System.nanoTime() - startTime;
                    return new HopResult(ttl, probeNumber, target, null, rttNanos, 
                                        true, ICMP_ECHO_REPLY, 0);
                }
            }
            
        } catch (IOException e) {
            // Fall through to timeout
        }
        
        return HopResult.timeout(ttl, probeNumber);
    }
    
    /**
     * Sends a UDP probe with the specified TTL.
     * This is a fallback method for intermediate hop detection.
     */
    private HopResult sendUdpProbeWithTtl(int ttl, int probeNumber, InetAddress target, long startTime) {
        MulticastSocket socket = null;
        try {
            socket = new MulticastSocket();
            socket.setSoTimeout((int) Math.min(options.getTimeoutMs(), 2000));
            socket.setTimeToLive(ttl);
            
            // Use a high port that's likely to be closed
            int port = options.getStartingPort() + ((ttl - 1) * options.getProbesPerHop()) + (probeNumber - 1);
            int sequence = (ttl << 8) | probeNumber;
            byte[] payload = PacketBuilder.buildProbePayload(sequence, startTime, 32);
            DatagramPacket packet = new DatagramPacket(payload, payload.length, target, port);
            socket.send(packet);
            
            // Try to receive response
            byte[] receiveBuffer = new byte[512];
            DatagramPacket responsePacket = new DatagramPacket(receiveBuffer, receiveBuffer.length);
            socket.receive(responsePacket);
            
            if (responsePacket.getAddress() != null) {
                InetAddress responder = responsePacket.getAddress();
                long rttNanos = System.nanoTime() - startTime;
                boolean isDestination = responder.equals(target);
                return new HopResult(ttl, probeNumber, responder, null, rttNanos,
                                    isDestination, 0, 0);
            }
            
        } catch (PortUnreachableException e) {
            // Port unreachable means we reached the destination
            long rttNanos = System.nanoTime() - startTime;
            return new HopResult(ttl, probeNumber, target, null, rttNanos,
                                true, ICMP_DEST_UNREACHABLE, 3);
        } catch (SocketTimeoutException e) {
            // Timeout - expected for intermediate hops
        } catch (IOException e) {
            // Other IO error
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
        
        return HopResult.timeout(ttl, probeNumber);
    }
    
    /**
     * Performs reverse DNS lookup for an address.
     * 
     * @param address The address to resolve
     * @return The hostname, or the IP address string if resolution fails
     */
    private String resolveHostname(InetAddress address) {
        try {
            return address.getCanonicalHostName();
        } catch (Exception e) {
            return address.getHostAddress();
        }
    }
    
    /**
     * Prints the result for a single hop in Windows tracert format.
     *
     * @param hopNumber The hop number (TTL)
     * @param results List of probe results for this hop
     * @param hopAddress The responding address (may be null if all timeouts)
     * @param hopHostname The resolved hostname (may be null)
     */
    private void printHopResult(int hopNumber, List<HopResult> results,
                                InetAddress hopAddress, String hopHostname) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%3d", hopNumber));
        
        if (hopAddress == null) {
            // All probes timed out - Windows tracert format
            for (int i = 0; i < results.size(); i++) {
                sb.append(String.format("%8s", "*"));
            }
            sb.append("     Превышен интервал ожидания для запроса.");
        } else {
            // Print RTT for each probe in Windows tracert format
            for (HopResult result : results) {
                if (result.isTimeout()) {
                    sb.append(String.format("%8s", "*"));
                } else {
                    long rttMillis = result.getRtt() / 1_000_000; // Convert nanos to millis
                    sb.append(String.format("%5d ms", rttMillis));
                }
            }
            
            // Print address info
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
    
    /**
     * Signals the engine to stop tracing.
     */
    public void interrupt() {
        this.interrupted = true;
        if (windowsIcmp != null) {
            windowsIcmp.close();
        }
    }
    
    /**
     * Checks if the engine has been interrupted.
     */
    public boolean isInterrupted() {
        return interrupted;
    }
}
