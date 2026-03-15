import java.net.InetAddress;
import java.nio.ByteBuffer;

/**
 * Utility class for constructing UDP and ICMP packets.
 * Builds packets with proper headers for traceroute functionality.
 */
public class PacketBuilder {
    
    // ICMP Types
    public static final int ICMP_ECHO_REQUEST = 8;
    public static final int ICMP_ECHO_REPLY = 0;
    public static final int ICMP_TIME_EXCEEDED = 11;
    public static final int ICMP_DEST_UNREACHABLE = 3;
    
    // Protocol numbers
    public static final int PROTOCOL_ICMP = 1;
    public static final int PROTOCOL_UDP = 17;
    
    /**
     * Builds a UDP packet payload for traceroute probe.
     * The payload contains a sequence number and timestamp for identification.
     * 
     * @param sequence The sequence number for this probe
     * @param timestamp The send timestamp in nanoseconds
     * @return Byte array containing the UDP payload
     */
    public static byte[] buildUDPPayload(int sequence, long timestamp) {
        ByteBuffer buffer = ByteBuffer.allocate(12);
        buffer.putInt(sequence);      // Sequence number (4 bytes)
        buffer.putLong(timestamp);    // Timestamp (8 bytes)
        return buffer.array();
    }
    
    /**
     * Builds an ICMP Echo Request packet.
     * Used for ICMP-based traceroute alternative.
     * 
     * @param identifier The ICMP identifier (usually process ID)
     * @param sequence The sequence number
     * @param payload Optional payload data
     * @return Complete ICMP packet bytes
     */
    public static byte[] buildICMPEchoRequest(int identifier, int sequence, byte[] payload) {
        int icmpLength = 8 + (payload != null ? payload.length : 0);
        byte[] packet = new byte[icmpLength];
        
        // ICMP Header
        packet[0] = (byte) ICMP_ECHO_REQUEST;  // Type
        packet[1] = 0;                          // Code
        packet[2] = 0;                          // Checksum (high byte) - calculated later
        packet[3] = 0;                          // Checksum (low byte)
        
        // Identifier (big-endian)
        packet[4] = (byte) ((identifier >> 8) & 0xFF);
        packet[5] = (byte) (identifier & 0xFF);
        
        // Sequence (big-endian)
        packet[6] = (byte) ((sequence >> 8) & 0xFF);
        packet[7] = (byte) (sequence & 0xFF);
        
        // Copy payload if present
        if (payload != null && payload.length > 0) {
            System.arraycopy(payload, 0, packet, 8, payload.length);
        }
        
        // Calculate and set checksum
        short checksum = Checksum.calculate(packet);
        packet[2] = (byte) ((checksum >> 8) & 0xFF);
        packet[3] = (byte) (checksum & 0xFF);
        
        return packet;
    }
    
    /**
     * Creates a simple probe payload with padding.
     * Standard traceroute uses ~60 byte packets.
     * 
     * @param sequence Sequence number
     * @param timestamp Send timestamp
     * @param totalSize Desired total payload size
     * @return Padded payload bytes
     */
    public static byte[] buildProbePayload(int sequence, long timestamp, int totalSize) {
        byte[] basePayload = buildUDPPayload(sequence, timestamp);
        
        if (totalSize <= basePayload.length) {
            return basePayload;
        }
        
        byte[] paddedPayload = new byte[totalSize];
        System.arraycopy(basePayload, 0, paddedPayload, 0, basePayload.length);
        
        // Fill rest with pattern (standard traceroute pattern)
        for (int i = basePayload.length; i < totalSize; i++) {
            paddedPayload[i] = (byte) (i & 0xFF);
        }
        
        return paddedPayload;
    }
    
    /**
     * Extracts the sequence number from a UDP payload.
     * 
     * @param payload The UDP payload bytes
     * @return The sequence number, or -1 if payload is too short
     */
    public static int extractSequence(byte[] payload) {
        if (payload == null || payload.length < 4) {
            return -1;
        }
        return ((payload[0] & 0xFF) << 24) | 
               ((payload[1] & 0xFF) << 16) | 
               ((payload[2] & 0xFF) << 8) | 
               (payload[3] & 0xFF);
    }
    
    /**
     * Extracts the timestamp from a UDP payload.
     * 
     * @param payload The UDP payload bytes (at least 12 bytes)
     * @return The timestamp in nanoseconds, or -1 if payload is too short
     */
    public static long extractTimestamp(byte[] payload) {
        if (payload == null || payload.length < 12) {
            return -1;
        }
        return ((long) (payload[4] & 0xFF) << 56) |
               ((long) (payload[5] & 0xFF) << 48) |
               ((long) (payload[6] & 0xFF) << 40) |
               ((long) (payload[7] & 0xFF) << 32) |
               ((long) (payload[8] & 0xFF) << 24) |
               ((long) (payload[9] & 0xFF) << 16) |
               ((long) (payload[10] & 0xFF) << 8) |
               ((long) (payload[11] & 0xFF));
    }
}
